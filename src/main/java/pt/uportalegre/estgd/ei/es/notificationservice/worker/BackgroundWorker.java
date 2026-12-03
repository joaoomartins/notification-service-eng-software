
package pt.uportalegre.estgd.ei.es.notificationservice.worker;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import pt.uportalegre.estgd.ei.es.notificationservice.service.BounceFeedbackService;
import pt.uportalegre.estgd.ei.es.notificationservice.service.DeliveryProcessor;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

@Component
@ConditionalOnProperty(
        name = "notifications.worker.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class BackgroundWorker {

    private static final Logger logger =
            LoggerFactory.getLogger(BackgroundWorker.class);

    private final DeliveryProcessor deliveryProcessor;
    private final ThreadPoolTaskExecutor executor;
    private final int threads;

    private final AtomicInteger activeProcessors =
            new AtomicInteger();

    private volatile boolean running = true;

    private BounceFeedbackService bounceFeedbackService;

    @Value("${notifications.bounce.check-interval-ms:60000}")
    private long baseCheckIntervalMs;

    @Value("${notifications.bounce.max-check-interval-ms:300000}")
    private long maxCheckIntervalMs;

    private Instant nextBounceCheckAt = Instant.EPOCH;

    private int consecutiveBounceFailures = 0;

    public BackgroundWorker(
            DeliveryProcessor deliveryProcessor,
            @Value("${notifications.worker.threads:4}")
            int threads) {

        if (threads < 1) {
            throw new IllegalArgumentException(
                    "notifications.worker.threads must be at least 1."
            );
        }

        this.deliveryProcessor = deliveryProcessor;
        this.threads = threads;

        this.executor = new ThreadPoolTaskExecutor();
        this.executor.setThreadNamePrefix(
                "notification-worker-"
        );
        this.executor.setCorePoolSize(threads);
        this.executor.setMaxPoolSize(threads);
        this.executor.setQueueCapacity(threads);
        this.executor.setWaitForTasksToCompleteOnShutdown(true);
        this.executor.setAwaitTerminationSeconds(30);
        this.executor.initialize();
    }

    @Autowired(required = false)
    public void setBounceFeedbackService(
            BounceFeedbackService bounceFeedbackService) {

        this.bounceFeedbackService =
                bounceFeedbackService;
    }

    /**
     * Existing notification processing.
     */
    @Scheduled(
            fixedDelayString =
                    "${notifications.worker.polling-interval-ms:10000}"
    )
    public void processPendingDeliveries() {

        if (!running) {
            return;
        }

        recoverStuckDeliveries();
        startIdleProcessors();
    }

    /**
     * Checks delivery feedback at a normal interval.
     *
     * When Gmail verification fails, the interval
     * doubles until the configured maximum.
     *
     * This does not retry SMTP deliveries.
     */
    @Scheduled(
            fixedDelayString =
                    "${notifications.bounce.check-interval-ms:60000}"
    )
    public synchronized void checkDeliveryFeedback() {

        if (!running || bounceFeedbackService == null) {
            return;
        }

        Instant now = Instant.now();

        if (now.isBefore(nextBounceCheckAt)) {
            return;
        }

        try {

            bounceFeedbackService.checkBounces();

            // Successful scan: reset exponential backoff.
            consecutiveBounceFailures = 0;

            nextBounceCheckAt =
                    Instant.now().plusMillis(
                            baseCheckIntervalMs
                    );

            logger.debug(
                    "Gmail IMAP check completed. " +
                            "Next interval: {} ms.",
                    baseCheckIntervalMs
            );

        } catch (Exception exception) {

            consecutiveBounceFailures++;

            long delay = calculateBackoffDelay();

            nextBounceCheckAt =
                    Instant.now().plusMillis(delay);

            logger.error(
                    "Gmail IMAP check failed. " +
                            "Consecutive failures={}, " +
                            "next attempt in {} seconds.",
                    consecutiveBounceFailures,
                    delay / 1000,
                    exception
            );
        }
    }

    /**
     * Exponential backoff:
     *
     * 1st failure: 2 * base
     * 2nd failure: 4 * base
     * 3rd failure: 8 * base, capped
     */
    private long calculateBackoffDelay() {

        long base = Math.max(1000L, baseCheckIntervalMs);

        long maximum = Math.max(
                base,
                maxCheckIntervalMs
        );

        long delay = base;

        for (int i = 0;
             i < consecutiveBounceFailures;
             i++) {

            if (delay >= maximum / 2) {
                return maximum;
            }

            delay *= 2;
        }

        return Math.min(delay, maximum);
    }

    @PreDestroy
    public void shutdown() {

        running = false;
        executor.shutdown();
    }

    private void recoverStuckDeliveries() {

        try {

            int recovered =
                    deliveryProcessor.recoverStuckDeliveries();

            if (recovered > 0) {
                logger.warn(
                        "{} stuck deliveries were recovered.",
                        recovered
                );
            }

        } catch (Exception exception) {
            logger.error(
                    "Could not recover stuck deliveries",
                    exception
            );
        }
    }

    private void startIdleProcessors() {

        int current = activeProcessors.get();

        while (current < threads) {

            if (activeProcessors.compareAndSet(
                    current,
                    current + 1
            )) {

                try {
                    executor.execute(this::drainQueue);

                } catch (TaskRejectedException exception) {

                    activeProcessors.decrementAndGet();
                    return;
                }
            }

            current = activeProcessors.get();
        }
    }

    private void drainQueue() {

        String processorId =
                deliveryProcessor.currentProcessorId();

        try {

            boolean processed = true;

            while (running && processed) {

                processed =
                        deliveryProcessor.processNext(
                                processorId
                        );
            }

        } catch (Exception exception) {

            logger.error(
                    "Processor {} stopped",
                    processorId,
                    exception
            );

        } finally {

            activeProcessors.decrementAndGet();
        }
    }
}
