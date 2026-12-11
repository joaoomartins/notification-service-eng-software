
package pt.uportalegre.estgd.ei.es.notificationservice;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;

import pt.uportalegre.estgd.ei.es.notificationservice.model.NotificationDelivery;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.*;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.*;
import pt.uportalegre.estgd.ei.es.notificationservice.sender.NotificationSender;
import pt.uportalegre.estgd.ei.es.notificationservice.service.DeliveryProcessor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PriorityQueueTest {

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

        deliveryProcessor = new DeliveryProcessor(
                deliveryRepository,
                attemptRepository,
                List.of(emailSender),
                transactionManager,
                10, 60, 300, 30, 300
        );
    }

    @Test
    void claimNext_ShouldRespectPriorityOrder() {
        NotificationDelivery low =
                database.add(NotificationPriority.LOW);

        NotificationDelivery normal =
                database.add(NotificationPriority.NORMAL);

        NotificationDelivery high =
                database.add(NotificationPriority.HIGH);

        assertEquals(
                Optional.of(high.getId()),
                deliveryProcessor.claimNext("p1")
        );

        assertEquals(
                Optional.of(normal.getId()),
                deliveryProcessor.claimNext("p1")
        );

        assertEquals(
                Optional.of(low.getId()),
                deliveryProcessor.claimNext("p1")
        );

        assertEquals(
                Optional.empty(),
                deliveryProcessor.claimNext("p1")
        );
    }

    @Test
    void claimNext_ShouldSetProcessingAndCountAttempt() {
        NotificationDelivery delivery =
                database.add(NotificationPriority.NORMAL);

        assertEquals(
                Optional.of(delivery.getId()),
                deliveryProcessor.claimNext("p1")
        );

        assertEquals(
                NotificationStatus.PROCESSING,
                delivery.getStatus()
        );

        assertEquals("p1", delivery.getProcessorId());
        assertNotNull(delivery.getStartedAt());
        assertEquals(1, delivery.getAttemptCount());
    }

    @Test
    void claimNext_SamePriority_ShouldSelectOldest() {
        NotificationDelivery first =
                database.add(NotificationPriority.NORMAL);

        NotificationDelivery second =
                database.add(NotificationPriority.NORMAL);

        NotificationDelivery oldest = database.add(
                NotificationPriority.NORMAL,
                LocalDateTime.now().minusSeconds(100)
        );

        assertEquals(
                Optional.of(oldest.getId()),
                deliveryProcessor.claimNext("p1")
        );

        assertEquals(
                Optional.of(first.getId()),
                deliveryProcessor.claimNext("p1")
        );

        assertEquals(
                Optional.of(second.getId()),
                deliveryProcessor.claimNext("p1")
        );
    }

    @Test
    void claimNext_AgedLow_ShouldPrecedeHigh() {
        NotificationDelivery high =
                database.add(NotificationPriority.HIGH);

        NotificationDelivery agedLow = database.add(
                NotificationPriority.LOW,
                LocalDateTime.now().minusSeconds(600)
        );

        assertEquals(
                Optional.of(agedLow.getId()),
                deliveryProcessor.claimNext("p1")
        );

        assertEquals(
                Optional.of(high.getId()),
                deliveryProcessor.claimNext("p1")
        );
    }

    @Test
    void claimNext_SeveralAged_ShouldOrderByCreationDate() {
        NotificationDelivery normal = database.add(
                NotificationPriority.NORMAL,
                LocalDateTime.now().minusSeconds(400)
        );

        NotificationDelivery high = database.add(
                NotificationPriority.HIGH,
                LocalDateTime.now().minusSeconds(500)
        );

        NotificationDelivery low = database.add(
                NotificationPriority.LOW,
                LocalDateTime.now().minusSeconds(900)
        );

        assertEquals(
                Optional.of(low.getId()),
                deliveryProcessor.claimNext("p1")
        );

        assertEquals(
                Optional.of(high.getId()),
                deliveryProcessor.claimNext("p1")
        );

        assertEquals(
                Optional.of(normal.getId()),
                deliveryProcessor.claimNext("p1")
        );
    }

    @Test
    void claimNext_DuringBackoff_ShouldNotBeClaimed() {
        NotificationDelivery delivery =
                database.add(NotificationPriority.HIGH);

        delivery.setNextAttemptAt(
                LocalDateTime.now().plusSeconds(30)
        );

        assertEquals(
                Optional.empty(),
                deliveryProcessor.claimNext("p1")
        );

        assertEquals(
                NotificationStatus.PENDING,
                delivery.getStatus()
        );

        assertEquals(0, delivery.getAttemptCount());
    }

    @Test
    void claimNext_AgedButInBackoff_ShouldRemainIneligible() {
        NotificationDelivery aged = database.add(
                NotificationPriority.LOW,
                LocalDateTime.now().minusSeconds(600)
        );

        aged.setNextAttemptAt(
                LocalDateTime.now().plusSeconds(30)
        );

        NotificationDelivery high =
                database.add(NotificationPriority.HIGH);

        assertEquals(
                Optional.of(high.getId()),
                deliveryProcessor.claimNext("p1")
        );

        assertEquals(
                Optional.empty(),
                deliveryProcessor.claimNext("p1")
        );
    }

    @Test
    void claimNext_AfterBackoff_ShouldBecomeEligible() {
        NotificationDelivery delivery =
                database.add(NotificationPriority.HIGH);

        delivery.setNextAttemptAt(
                LocalDateTime.now().minusSeconds(1)
        );

        assertEquals(
                Optional.of(delivery.getId()),
                deliveryProcessor.claimNext("p1")
        );

        assertNull(delivery.getNextAttemptAt());
    }

    @Test
    void claimNext_ShouldIgnoreUnavailableDeliveries() {
        NotificationDelivery sent =
                database.add(NotificationPriority.HIGH);
        sent.setStatus(NotificationStatus.SENT);

        NotificationDelivery failed =
                database.add(NotificationPriority.HIGH);
        failed.setStatus(NotificationStatus.FAILED);

        NotificationDelivery processing =
                database.add(NotificationPriority.HIGH);

        database.markProcessing(
                processing,
                "other/worker-1",
                LocalDateTime.now()
        );

        NotificationDelivery exhausted =
                database.addSingleAttempt(NotificationPriority.HIGH);
        exhausted.incrementAttemptCount();

        assertEquals(
                Optional.empty(),
                deliveryProcessor.claimNext("p1")
        );
    }

    @Test
    void claimNext_AlreadyClaimed_ShouldTryNextCandidate() {
        NotificationDelivery taken =
                database.add(NotificationPriority.HIGH);

        NotificationDelivery free =
                database.add(NotificationPriority.HIGH);

        database.markProcessing(
                taken,
                "other/worker-1",
                LocalDateTime.now()
        );

        doReturn(List.of(taken.getId(), free.getId()))
                .when(deliveryRepository)
                .findNextIdsByPriority(
                        eq(NotificationStatus.PENDING),
                        eq(NotificationPriority.HIGH),
                        any(Pageable.class)
                );

        assertEquals(
                Optional.of(free.getId()),
                deliveryProcessor.claimNext("p1")
        );

        assertEquals("p1", free.getProcessorId());
        assertEquals(
                "other/worker-1",
                taken.getProcessorId()
        );
    }

    @Test
    void claimNext_EmptyQueue_ShouldSearchAgingThenPriorities() {
        assertEquals(
                Optional.empty(),
                deliveryProcessor.claimNext("p1")
        );

        InOrder order = inOrder(deliveryRepository);

        order.verify(deliveryRepository).findAgedIds(
                eq(NotificationStatus.PENDING),
                any(LocalDateTime.class),
                any(Pageable.class)
        );

        for (NotificationPriority priority :
                List.of(
                        NotificationPriority.HIGH,
                        NotificationPriority.NORMAL,
                        NotificationPriority.LOW)) {

            order.verify(deliveryRepository)
                    .findNextIdsByPriority(
                            eq(NotificationStatus.PENDING),
                            eq(priority),
                            any(Pageable.class)
                    );
        }
    }

    @Test
    void claimNext_ShouldUseConfiguredCandidateWindow() {
        deliveryProcessor.claimNext("p1");

        verify(deliveryRepository).findAgedIds(
                eq(NotificationStatus.PENDING),
                any(LocalDateTime.class),
                argThat(pageable ->
                        pageable.getPageSize() == 10
                                && pageable.getPageNumber() == 0)
        );
    }
}
