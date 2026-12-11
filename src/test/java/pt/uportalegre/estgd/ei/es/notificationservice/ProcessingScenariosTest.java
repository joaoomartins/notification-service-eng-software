
package pt.uportalegre.estgd.ei.es.notificationservice;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

import pt.uportalegre.estgd.ei.es.notificationservice.model.*;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.*;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.*;
import pt.uportalegre.estgd.ei.es.notificationservice.sender.NotificationSender;
import pt.uportalegre.estgd.ei.es.notificationservice.service.DeliveryProcessor;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProcessingScenariosTest {

    @Mock
    private NotificationDeliveryRepository deliveryRepository;

    @Mock
    private DeliveryAttemptRepository attemptRepository;

    @Mock
    private PlatformTransactionManager transactionManager;

    @Mock
    private NotificationSender emailSender;

    private FakeDeliveryDatabase database;
    private DeliveryProcessor deliveryProcessor;

    @BeforeEach
    void setUp() {
        database = new FakeDeliveryDatabase(
                deliveryRepository, attemptRepository
        );

        deliveryProcessor = newProcessor();
    }

    @Test
    void claim_TwoProcessors_ShouldOnlyAllowOne() {
        NotificationDelivery delivery =
                database.add(NotificationPriority.NORMAL);

        assertTrue(
                deliveryProcessor.claim(delivery.getId(), "p1")
        );

        assertFalse(
                deliveryProcessor.claim(delivery.getId(), "p2")
        );

        assertEquals(
                NotificationStatus.PROCESSING,
                delivery.getStatus()
        );

        assertEquals("p1", delivery.getProcessorId());
        assertEquals(1, delivery.getAttemptCount());
    }

    @Test
    void claim_ConcurrentProcessors_ShouldOnlyHaveOneWinner()
            throws Exception {

        NotificationDelivery delivery =
                database.add(NotificationPriority.HIGH);

        AtomicInteger winners = new AtomicInteger();

        runConcurrently(8, index -> {
            boolean claimed = deliveryProcessor.claim(
                    delivery.getId(),
                    "p" + index
            );

            if (claimed) {
                winners.incrementAndGet();
            }
        });

        assertEquals(1, winners.get());
        assertEquals(1, delivery.getAttemptCount());
    }

    @Test
    void processNext_ConcurrentWorkers_ShouldSendEachOnlyOnce()
            throws Exception {

        List<NotificationDelivery> deliveries =
                new ArrayList<>();

        for (int i = 0; i < 10; i++) {
            deliveries.add(database.add(NotificationPriority.HIGH));
            deliveries.add(database.add(NotificationPriority.NORMAL));
            deliveries.add(database.add(NotificationPriority.LOW));
        }

        when(emailSender.supports(NotificationType.EMAIL))
                .thenReturn(true);

        AtomicInteger processed = new AtomicInteger();

        runConcurrently(4, index -> {
            String processorId = "worker-" + index;

            while (deliveryProcessor.processNext(processorId)) {
                processed.incrementAndGet();
            }
        });

        assertEquals(30, processed.get());

        verify(emailSender, times(30))
                .send(any(NotificationDelivery.class));

        assertEquals(30, database.attempts().size());

        Set<Long> uniqueIds = database.attempts()
                .stream()
                .map(attempt -> attempt.getDelivery().getId())
                .collect(Collectors.toSet());

        assertEquals(30, uniqueIds.size());

        for (NotificationDelivery delivery : deliveries) {
            assertEquals(
                    NotificationStatus.SENT,
                    delivery.getStatus()
            );

            assertEquals(1, delivery.getAttemptCount());
            assertNull(delivery.getProcessorId());
        }
    }

    @Test
    void currentProcessorId_ShouldIdentifyDifferentThreads()
            throws Exception {

        String mainId =
                deliveryProcessor.currentProcessorId();

        ExecutorService executor =
                Executors.newSingleThreadExecutor(
                        task -> new Thread(task, "worker-x")
                );

        try {
            String otherId = executor.submit(
                    deliveryProcessor::currentProcessorId
            ).get(5, TimeUnit.SECONDS);

            assertNotEquals(mainId, otherId);
            assertTrue(otherId.endsWith("/worker-x"));

            String instance1 = mainId.split("/")[0];
            String instance2 = otherId.split("/")[0];

            assertEquals(instance1, instance2);

        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void processNext_WhenOneFails_ShouldContinueWithOthers() {
        NotificationDelivery failing =
                database.addSingleAttempt(
                        NotificationPriority.HIGH
                );

        NotificationDelivery healthy =
                database.add(NotificationPriority.HIGH);

        when(emailSender.supports(NotificationType.EMAIL))
                .thenReturn(true);

        doThrow(new RuntimeException("SMTP failure"))
                .when(emailSender).send(failing);

        assertTrue(deliveryProcessor.processNext("p1"));
        assertTrue(deliveryProcessor.processNext("p1"));

        assertFalse(deliveryProcessor.processNext("p1"));

        assertEquals(
                NotificationStatus.FAILED,
                failing.getStatus()
        );

        assertEquals(
                NotificationStatus.SENT,
                healthy.getStatus()
        );
    }

    @Test
    void process_WithoutClaim_ShouldNotSend() {
        NotificationDelivery delivery =
                database.add(NotificationPriority.NORMAL);

        assertFalse(
                deliveryProcessor.process(delivery.getId(), "p1")
        );

        assertEquals(
                NotificationStatus.PENDING,
                delivery.getStatus()
        );

        verifyNoInteractions(emailSender);
    }

    @Test
    void process_WhenClaimBelongsToOther_ShouldNotSend() {
        NotificationDelivery delivery =
                database.add(NotificationPriority.NORMAL);

        database.markProcessing(
                delivery,
                "other/worker-1",
                LocalDateTime.now()
        );

        assertFalse(
                deliveryProcessor.process(delivery.getId(), "p1")
        );

        assertEquals(
                "other/worker-1",
                delivery.getProcessorId()
        );

        verifyNoInteractions(emailSender);
    }

    @Test
    void process_WhenClaimChanges_ShouldDiscardResult() {
        NotificationDelivery delivery =
                database.add(NotificationPriority.NORMAL);

        when(emailSender.supports(NotificationType.EMAIL))
                .thenReturn(true);

        doAnswer(invocation -> {
            delivery.setProcessorId("other/worker-1");
            return null;
        }).when(emailSender).send(delivery);

        assertTrue(
                deliveryProcessor.claim(delivery.getId(), "p1")
        );

        assertFalse(
                deliveryProcessor.process(delivery.getId(), "p1")
        );

        assertEquals(
                NotificationStatus.PROCESSING,
                delivery.getStatus()
        );

        assertEquals(
                "other/worker-1",
                delivery.getProcessorId()
        );

        verify(attemptRepository, never())
                .save(any(DeliveryAttempt.class));
    }

    @Test
    void recoverStuck_WhenWorkerDied_ShouldMarkFailed() {
        NotificationDelivery delivery =
                database.add(NotificationPriority.HIGH);

        database.markProcessing(
                delivery,
                "dead-instance/worker-1",
                LocalDateTime.now().minusSeconds(120)
        );

        assertEquals(
                1,
                deliveryProcessor.recoverStuckDeliveries()
        );

        assertEquals(
                NotificationStatus.FAILED,
                delivery.getStatus()
        );

        assertEquals(1, delivery.getAttemptCount());
        assertNull(delivery.getProcessorId());
        assertNull(delivery.getStartedAt());
        assertNull(delivery.getNextAttemptAt());

        assertEquals(1, database.attempts().size());

        DeliveryAttempt attempt =
                database.attempts().get(0);

        assertEquals(
                DeliveryAttemptResult.FAILURE,
                attempt.getResult()
        );

        assertTrue(
                attempt.getErrorMessage()
                        .contains("SMTP result unknown")
        );
    }

    @Test
    void recoverStuck_WhenRecentlyStarted_ShouldKeepProcessing() {
        NotificationDelivery delivery =
                database.add(NotificationPriority.HIGH);

        database.markProcessing(
                delivery,
                "other/worker-1",
                LocalDateTime.now().minusSeconds(10)
        );

        assertEquals(
                0,
                deliveryProcessor.recoverStuckDeliveries()
        );

        assertEquals(
                NotificationStatus.PROCESSING,
                delivery.getStatus()
        );

        verify(attemptRepository, never())
                .save(any(DeliveryAttempt.class));
    }

    @Test
    void recoverStuck_WhenAlreadyRecovered_ShouldNotRecordTwice() {
        NotificationDelivery delivery =
                database.add(NotificationPriority.NORMAL);

        database.markProcessing(
                delivery,
                "dead-instance/worker-1",
                LocalDateTime.now().minusSeconds(120)
        );

        NotificationDelivery staleSnapshot =
                database.snapshot(delivery);

        assertEquals(
                1,
                deliveryProcessor.recoverStuckDeliveries()
        );

        DeliveryProcessor otherProcessor = newProcessor();

        doReturn(List.of(staleSnapshot))
                .when(deliveryRepository)
                .findByStatusAndStartedAtBefore(
                        any(), any()
                );

        assertEquals(
                0,
                otherProcessor.recoverStuckDeliveries()
        );

        assertEquals(1, database.attempts().size());
        assertEquals(
                NotificationStatus.FAILED,
                delivery.getStatus()
        );
    }

    @Test
    void recoverStuck_AfterRestart_ShouldNotResendAutomatically() {
        NotificationDelivery delivery =
                database.add(NotificationPriority.HIGH);

        assertTrue(
                deliveryProcessor.claim(
                        delivery.getId(),
                        deliveryProcessor.currentProcessorId()
                )
        );

        delivery.setStartedAt(
                LocalDateTime.now().minusSeconds(120)
        );

        DeliveryProcessor restarted = newProcessor();

        assertEquals(
                1,
                restarted.recoverStuckDeliveries()
        );

        assertFalse(
                restarted.processNext(
                        restarted.currentProcessorId()
                )
        );

        assertEquals(
                NotificationStatus.FAILED,
                delivery.getStatus()
        );

        assertEquals(1, delivery.getAttemptCount());

        verify(emailSender, never())
                .send(any(NotificationDelivery.class));
    }

    private DeliveryProcessor newProcessor() {
        return new DeliveryProcessor(
                deliveryRepository,
                attemptRepository,
                List.of(emailSender),
                transactionManager,
                10, 60, 300, 30, 300
        );
    }

    private void runConcurrently(
            int threads,
            ConcurrentTask task) throws Exception {

        ExecutorService pool =
                Executors.newFixedThreadPool(threads);

        CountDownLatch ready =
                new CountDownLatch(threads);

        CountDownLatch start =
                new CountDownLatch(1);

        List<Future<?>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threads; i++) {
                final int index = i;

                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    task.run(index);
                    return null;
                }));
            }

            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();

            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }

        } finally {
            pool.shutdownNow();
        }
    }

    @FunctionalInterface
    private interface ConcurrentTask {
        void run(int index) throws Exception;
    }
}