
package pt.uportalegre.estgd.ei.es.notificationservice.service;

import jakarta.mail.MessagingException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.mail.MailSendException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import pt.uportalegre.estgd.ei.es.notificationservice.model.DeliveryAttempt;
import pt.uportalegre.estgd.ei.es.notificationservice.model.NotificationDelivery;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.DeliveryAttemptResult;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationPriority;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationStatus;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationType;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.DeliveryAttemptRepository;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.NotificationDeliveryRepository;
import pt.uportalegre.estgd.ei.es.notificationservice.sender.NotificationSender;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

@Service
public class DeliveryProcessor {

    private static final Logger logger =
            LoggerFactory.getLogger(DeliveryProcessor.class);

    private static final int MAX_CLAIM_ROUNDS = 10;

    private static final List<NotificationPriority> PRIORITIES_BY_WEIGHT =
            Arrays.stream(NotificationPriority.values())
                    .sorted(Comparator.comparingInt(
                            NotificationPriority::getWeight))
                    .toList();

    private final NotificationDeliveryRepository deliveryRepository;
    private final DeliveryAttemptRepository attemptRepository;
    private final List<NotificationSender> senders;
    private final TransactionTemplate transactionTemplate;

    private final int claimWindow;
    private final Duration stuckTimeout;
    private final Duration agingThreshold;
    private final long retryInitialDelaySeconds;
    private final long retryMaxDelaySeconds;

    private final String instanceId =
            UUID.randomUUID().toString().substring(0, 8);

    private final Set<Long> activeDeliveries =
            ConcurrentHashMap.newKeySet();

    @Value("${notifications.bounce.enabled:false}")
    private boolean bounceEnabled;

    private record SendOutcome(
            Exception failure,
            String messageId
    ) {
        boolean successful() {
            return failure == null;
        }
    }

    public DeliveryProcessor(
            NotificationDeliveryRepository deliveryRepository,
            DeliveryAttemptRepository attemptRepository,
            List<NotificationSender> senders,
            PlatformTransactionManager transactionManager,
            @Value("${notifications.worker.claim-window:10}")
            int claimWindow,
            @Value("${notifications.worker.stuck-timeout-seconds:60}")
            long stuckTimeoutSeconds,
            @Value("${notifications.worker.aging-threshold-seconds:300}")
            long agingThresholdSeconds,
            @Value("${notifications.delivery.retry-initial-delay-seconds:30}")
            long retryInitialDelaySeconds,
            @Value("${notifications.delivery.retry-max-delay-seconds:300}")
            long retryMaxDelaySeconds) {

        requireAtLeastOne(claimWindow, "claim-window");
        requireAtLeastOne(stuckTimeoutSeconds, "stuck-timeout-seconds");
        requireAtLeastOne(agingThresholdSeconds, "aging-threshold-seconds");
        requireAtLeastOne(retryInitialDelaySeconds, "retry-initial-delay-seconds");
        requireAtLeastOne(retryMaxDelaySeconds, "retry-max-delay-seconds");

        this.deliveryRepository = deliveryRepository;
        this.attemptRepository = attemptRepository;
        this.senders = senders;

        this.transactionTemplate =
                new TransactionTemplate(transactionManager);

        this.transactionTemplate.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW
        );

        this.claimWindow = claimWindow;
        this.stuckTimeout = Duration.ofSeconds(stuckTimeoutSeconds);
        this.agingThreshold =
                Duration.ofSeconds(agingThresholdSeconds);

        this.retryInitialDelaySeconds = retryInitialDelaySeconds;
        this.retryMaxDelaySeconds = retryMaxDelaySeconds;
    }

    private static void requireAtLeastOne(long value, String property) {
        if (value < 1) {
            throw new IllegalArgumentException(
                    property + " must be at least 1.");
        }
    }

    public String currentProcessorId() {
        return instanceId + "/" +
                Thread.currentThread().getName();
    }

    public boolean claim(Long deliveryId, String processorId) {
        return deliveryRepository.claim(
                deliveryId,
                NotificationStatus.PENDING,
                NotificationStatus.PROCESSING,
                processorId,
                LocalDateTime.now()
        ) == 1;
    }

    public Optional<Long> claimNext(String processorId) {

        Pageable window = PageRequest.of(0, claimWindow);

        LocalDateTime agingTime =
                LocalDateTime.now().minus(agingThreshold);

        Optional<Long> aged = claimFirst(
                processorId,
                () -> deliveryRepository.findAgedIds(
                        NotificationStatus.PENDING,
                        agingTime,
                        window)
        );

        if (aged.isPresent()) {
            return aged;
        }

        for (NotificationPriority priority :
                PRIORITIES_BY_WEIGHT) {

            Optional<Long> claimed = claimFirst(
                    processorId,
                    () -> deliveryRepository.findNextIdsByPriority(
                            NotificationStatus.PENDING,
                            priority,
                            window)
            );

            if (claimed.isPresent()) {
                return claimed;
            }
        }

        return Optional.empty();
    }

    public boolean processNext(String processorId) {

        Optional<Long> claimed = claimNext(processorId);

        if (claimed.isEmpty()) {
            return false;
        }

        process(claimed.get(), processorId);
        return true;
    }

    public boolean process(Long deliveryId, String processorId) {

        if (!activeDeliveries.add(deliveryId)) {
            logger.warn(
                    "Delivery {} is already active locally.",
                    deliveryId);
            return false;
        }

        try {
            NotificationDelivery delivery = findDelivery(deliveryId);

            if (delivery.getStatus() != NotificationStatus.PROCESSING
                    || !processorId.equals(delivery.getProcessorId())) {
                return false;
            }

            int attemptNumber = delivery.getAttemptCount();

            logger.info(
                    "[Delivery {}] Starting attempt {}",
                    deliveryId, attemptNumber);

            SendOutcome outcome = trySend(deliveryId);


            if (outcome.successful()) {

                boolean requiresConfirmation = bounceEnabled && delivery.getType() == NotificationType.EMAIL;

                if (requiresConfirmation &&
                        (outcome.messageId() == null || outcome.messageId().isBlank())) {

                    return recordResult(
                            deliveryId, processorId, attemptNumber,
                            NotificationStatus.FAILED,
                            null, DeliveryAttemptResult.FAILURE,
                            "SMTP accepted, but Message-ID unavailable. "
                                    + "Automatic retry disabled.",
                            null, null);
                }

                NotificationStatus nextStatus = requiresConfirmation
                        ? NotificationStatus.AWAITING_CONFIRMATION: NotificationStatus.SENT;

                return recordResult(
                        deliveryId, processorId, attemptNumber,
                        nextStatus, LocalDateTime.now(),
                        DeliveryAttemptResult.SUCCESS,
                        null, outcome.messageId(), null);
            }


            Exception failure = outcome.failure();

            boolean retryable = isRetryableBeforeAcceptance(
                    failure, outcome.messageId());

            boolean attemptsRemaining =
                    attemptNumber < delivery.getMaxAttempts();

            NotificationStatus nextStatus =
                    retryable && attemptsRemaining
                            ? NotificationStatus.PENDING
                            : NotificationStatus.FAILED;

            LocalDateTime nextAttemptAt = null;

            if (nextStatus == NotificationStatus.PENDING) {

                long delay = calculateRetryDelay(attemptNumber);

                nextAttemptAt =
                        LocalDateTime.now().plusSeconds(delay);

                logger.warn(
                        "[Delivery {}] Attempt {} failed. "
                                + "Retry scheduled in {} seconds.",
                        deliveryId, attemptNumber, delay);
            }

            String errorMessage =
                    failure.getMessage() == null
                            ? failure.getClass().getSimpleName()
                            : failure.getMessage();

            if (!retryable && outcome.messageId() != null) {
                errorMessage =
                        "SMTP outcome uncertain. "
                                + "Automatic retry disabled. " + errorMessage;
            }

            logger.error(
                    "[Delivery {}] Attempt {} failed: {}",
                    deliveryId,
                    attemptNumber,
                    errorMessage,
                    failure);

            return recordResult(
                    deliveryId, processorId, attemptNumber,
                    nextStatus, null,
                    DeliveryAttemptResult.FAILURE,
                    errorMessage,
                    outcome.messageId(),
                    nextAttemptAt);

        } finally {
            activeDeliveries.remove(deliveryId);
        }
    }

    /**
     * Only retry when the failure is known to have
     * happened before the SMTP server accepted a message.
     *
     * A generated Message-ID alone does not mean
     * SMTP accepted the message.
     */
    private boolean isRetryableBeforeAcceptance(
            Exception failure, String messageId) {

        // SMTP connection/DNS failures: no accepted message.
        if (hasConnectionFailure(failure)) {
            return true;
        }

        // Simulation's MailSendException has no Message-ID.
        if (messageId == null && failure instanceof MailSendException) {
            return true;
        }

        // Other failures may be permanent or uncertain.
        return false;
    }

    /**
     * Inspects nested causes, including Jakarta Mail's
     * separate "next exception" and Spring MailSendException.
     *
     * Socket read/write timeouts are deliberately excluded:
     * they can happen after the server accepted the message.
     */
    private boolean hasConnectionFailure(Throwable failure) {

        Deque<Throwable> queue = new ArrayDeque<>();
        Set<Throwable> visited = Collections.newSetFromMap(
                new IdentityHashMap<>());

        queue.add(failure);

        while (!queue.isEmpty()) {

            Throwable current = queue.removeFirst();

            if (!visited.add(current)) {
                continue;
            }

            if (current instanceof UnknownHostException
                    || current instanceof ConnectException
                    || current instanceof NoRouteToHostException) {
                return true;
            }

            if (current.getCause() != null) {
                queue.add(current.getCause());
            }

            if (current instanceof MessagingException mailException) {

                Exception next = mailException.getNextException();

                if (next != null) {
                    queue.add(next);
                }
            }

            if (current instanceof MailSendException mailException) {

                for (Exception nested :
                        mailException.getFailedMessages().values()) {

                    if (nested != null) {
                        queue.add(nested);
                    }
                }
            }
        }

        return false;
    }

    /**
     * Failure after attempt 1 -> 30 seconds.
     * Failure after attempt 2 -> 60 seconds.
     * Further delays double, up to the configured cap.
     */
    private long calculateRetryDelay(int attemptNumber) {

        long delay = Math.min(
                retryInitialDelaySeconds,
                retryMaxDelaySeconds);

        for (int i = 1; i < attemptNumber; i++) {

            if (delay >= retryMaxDelaySeconds / 2) {
                return retryMaxDelaySeconds;
            }

            delay *= 2;
        }

        return Math.min(delay, retryMaxDelaySeconds);
    }

    public int recoverStuckDeliveries() {

        LocalDateTime threshold =
                LocalDateTime.now().minus(stuckTimeout);

        int recovered = 0;

        for (NotificationDelivery stuck :
                deliveryRepository.findByStatusAndStartedAtBefore(
                        NotificationStatus.PROCESSING, threshold)) {

            if (activeDeliveries.contains(stuck.getId())) {
                logger.warn(
                        "Delivery {} exceeded timeout "
                                + "but remains active locally.",
                        stuck.getId());
                continue;
            }

            if (recover(stuck)) {
                recovered++;
            }
        }

        return recovered;
    }

    private boolean recover(NotificationDelivery stuck) {

        String message =
                "Processing timeout. SMTP result unknown. "
                        + "Automatic retry disabled. Processor: "
                        + stuck.getProcessorId();

        return recordResult(
                stuck.getId(),
                stuck.getProcessorId(),
                stuck.getAttemptCount(),
                NotificationStatus.FAILED,
                null,
                DeliveryAttemptResult.FAILURE,
                message,
                stuck.getExternalMessageId(),
                null);
    }

    private Optional<Long> claimFirst(
            String processorId,
            Supplier<List<Long>> candidatesSource) {

        for (int round = 0; round < MAX_CLAIM_ROUNDS; round++) {

            List<Long> candidates = candidatesSource.get();

            if (candidates.isEmpty()) {
                return Optional.empty();
            }

            for (Long candidate : candidates) {

                if (claim(candidate, processorId)) {
                    return Optional.of(candidate);
                }
            }
        }

        return Optional.empty();
    }

    /**
     * SMTP runs outside the DeliveryProcessor JPA transaction.
     */
    private SendOutcome trySend(Long deliveryId) {

        long start = System.nanoTime();
        NotificationDelivery delivery = null;

        try {
            delivery = findDelivery(deliveryId);

            findSender(delivery).send(delivery);

            logger.info(
                    "[Delivery {}] Sender finished in {} ms. Message-ID={}",
                    deliveryId,
                    (System.nanoTime() - start) / 1_000_000,
                    delivery.getExternalMessageId());

            return new SendOutcome(
                    null, delivery.getExternalMessageId());

        } catch (Exception exception) {

            logger.error(
                    "[Delivery {}] Sender failed after {} ms",
                    deliveryId,
                    (System.nanoTime() - start) / 1_000_000,
                    exception);

            return new SendOutcome(
                    exception,
                    delivery == null
                            ? null
                            : delivery.getExternalMessageId());
        }
    }

    /**
     * Persists state, scheduling information,
     * Message-ID and attempt history atomically.
     */
    private boolean recordResult(
            Long deliveryId,
            String processorId,
            int attemptNumber,
            NotificationStatus newStatus,
            LocalDateTime sentAt,
            DeliveryAttemptResult result,
            String errorMessage,
            String messageId,
            LocalDateTime nextAttemptAt) {

        Boolean recorded = transactionTemplate.execute(status -> {

            int updated = deliveryRepository.finish(
                    deliveryId,
                    processorId,
                    NotificationStatus.PROCESSING,
                    newStatus,
                    sentAt);

            if (updated == 0) {
                return false;
            }

            NotificationDelivery current =
                    deliveryRepository.findById(deliveryId)
                            .orElseThrow();

            if (messageId != null && !messageId.isBlank()) {
                current.setExternalMessageId(messageId);
            }

            current.setNextAttemptAt(nextAttemptAt);

            attemptRepository.save(
                    new DeliveryAttempt(
                            deliveryRepository.getReferenceById(deliveryId),
                            attemptNumber,
                            result,
                            errorMessage));

            return true;
        });

        if (!Boolean.TRUE.equals(recorded)) {
            logger.warn(
                    "Delivery {} no longer belongs to {}. "
                            + "Attempt {} result was discarded.",
                    deliveryId, processorId, attemptNumber);
        }

        return Boolean.TRUE.equals(recorded);
    }

    private NotificationDelivery findDelivery(Long deliveryId) {
        return deliveryRepository.findById(deliveryId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Delivery not found: " + deliveryId));
    }

    private NotificationSender findSender(
            NotificationDelivery delivery) {

        for (NotificationSender sender : senders) {

            if (sender.supports(delivery.getType())) {
                return sender;
            }
        }

        throw new IllegalStateException(
                "No sender available for type: "
                        + delivery.getType());
    }
}