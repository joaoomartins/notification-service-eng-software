
package pt.uportalegre.estgd.ei.es.notificationservice;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

import pt.uportalegre.estgd.ei.es.notificationservice.model.*;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.*;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.*;
import pt.uportalegre.estgd.ei.es.notificationservice.sender.NotificationSender;
import pt.uportalegre.estgd.ei.es.notificationservice.service.DeliveryProcessor;
import pt.uportalegre.estgd.ei.es.notificationservice.service.NotificationService;

import java.net.ConnectException;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DeliveryScenariosTest {

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private NotificationDeliveryRepository deliveryRepository;

    @Mock
    private EmailDetailsRepository emailDetailsRepository;

    @Mock
    private DeliveryAttemptRepository attemptRepository;

    @Mock
    private PlatformTransactionManager transactionManager;

    @Mock
    private NotificationSender emailSender;

    private FakeDeliveryDatabase database;
    private DeliveryProcessor deliveryProcessor;
    private NotificationService notificationService;

    @BeforeEach
    void setUp() {
        database = new FakeDeliveryDatabase(
                deliveryRepository, attemptRepository
        );

        deliveryProcessor = new DeliveryProcessor(
                deliveryRepository, attemptRepository, List.of(emailSender), transactionManager,
                10, 60, 300, 30, 300
        );

        notificationService = new NotificationService(
                notificationRepository, deliveryRepository,
                emailDetailsRepository, attemptRepository, 3
        );
    }

    @Test
    void createEmailNotification_WithValidRecipients_ShouldSucceed() {
        List<EmailRecipient> recipients = List.of(
                new EmailRecipient(
                        "aluno@exemplo.pt",
                        EmailRecipientType.TO
                )
        );

        mockCreation();

        Notification notification =
                notificationService.createEmailNotification(
                        "Conteudo",
                        "Assunto",
                        recipients,
                        NotificationPriority.HIGH
                );

        assertNotNull(notification);
        assertEquals("Conteudo", notification.getContent());
        assertEquals(
                NotificationPriority.HIGH,
                notification.getPriority()
        );

        ArgumentCaptor<NotificationDelivery> captor =
                ArgumentCaptor.forClass(NotificationDelivery.class);

        verify(deliveryRepository).save(captor.capture());
        assertEquals(
                NotificationType.EMAIL,
                captor.getValue().getType()
        );

        verify(emailDetailsRepository).save(
                any(EmailDetails.class)
        );
    }

    @Test
    void createEmailNotification_WithoutTo_ShouldFail() {
        List<EmailRecipient> recipients = List.of(
                new EmailRecipient(
                        "aluno@exemplo.pt",
                        EmailRecipientType.CC
                )
        );

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> notificationService.createEmailNotification(
                        "Conteudo",
                        "Assunto",
                        recipients,
                        NotificationPriority.NORMAL
                )
        );

        assertEquals(
                "At least one TO recipient is required.",
                exception.getMessage()
        );

        verifyNoInteractions(
                notificationRepository,
                emailDetailsRepository
        );
    }

    @Test
    void createNotification_DiscordOnly_ShouldCreateOneDelivery() {
        mockCreation();

        Notification notification =
                notificationService.createNotification(
                        "Alerta Discord",
                        NotificationPriority.HIGH,
                        false,
                        true,
                        null,
                        null
                );

        assertNotNull(notification);

        ArgumentCaptor<NotificationDelivery> captor =
                ArgumentCaptor.forClass(NotificationDelivery.class);

        verify(deliveryRepository).save(captor.capture());

        assertEquals(
                NotificationType.DISCORD,
                captor.getValue().getType()
        );

        verifyNoInteractions(emailDetailsRepository);
    }

    @Test
    void createNotification_BothChannels_ShouldCreateTwoDeliveries() {
        mockCreation();

        List<EmailRecipient> recipients = List.of(
                new EmailRecipient(
                        "aluno@exemplo.pt",
                        EmailRecipientType.TO
                )
        );

        Notification notification =
                notificationService.createNotification(
                        "Alerta importante",
                        NotificationPriority.HIGH,
                        true,
                        true,
                        "Assunto",
                        recipients
                );

        ArgumentCaptor<NotificationDelivery> captor =
                ArgumentCaptor.forClass(NotificationDelivery.class);

        verify(deliveryRepository, times(2))
                .save(captor.capture());

        List<NotificationDelivery> deliveries =
                captor.getAllValues();

        assertEquals(
                NotificationType.EMAIL,
                deliveries.get(0).getType()
        );

        assertEquals(
                NotificationType.DISCORD,
                deliveries.get(1).getType()
        );

        assertSame(
                notification,
                deliveries.get(0).getNotification()
        );

        assertSame(
                notification,
                deliveries.get(1).getNotification()
        );

        verify(notificationRepository, times(1))
                .save(any(Notification.class));

        verify(emailDetailsRepository)
                .save(any(EmailDetails.class));
    }

    @Test
    void createNotification_WithoutChannels_ShouldFail() {
        assertThrows(
                IllegalArgumentException.class,
                () -> notificationService.createNotification(
                        "Conteudo",
                        NotificationPriority.NORMAL,
                        false,
                        false,
                        null,
                        null
                )
        );

        verifyNoInteractions(notificationRepository);
    }

    @Test
    void send_WhenSuccessful_ShouldRecordSuccess() {
        NotificationDelivery delivery =
                database.add(NotificationPriority.NORMAL);

        when(emailSender.supports(NotificationType.EMAIL))
                .thenReturn(true);

        assertTrue(send(delivery.getId()));

        assertEquals(
                NotificationStatus.SENT,
                delivery.getStatus()
        );

        assertEquals(1, delivery.getAttemptCount());
        assertNotNull(delivery.getSentAt());
        assertNull(delivery.getProcessorId());

        assertEquals(1, database.attempts().size());

        DeliveryAttempt attempt = database.attempts().get(0);

        assertEquals(
                DeliveryAttemptResult.SUCCESS,
                attempt.getResult()
        );
    }

    @Test
    void send_WhenConnectionFails_ShouldScheduleRetry() {
        NotificationDelivery delivery =
                database.add(NotificationPriority.NORMAL);

        when(emailSender.supports(NotificationType.EMAIL))
                .thenReturn(true);

        doThrow(new RuntimeException(
                new ConnectException("Connection refused")
        )).when(emailSender).send(delivery);

        assertTrue(send(delivery.getId()));

        assertEquals(
                NotificationStatus.PENDING,
                delivery.getStatus()
        );

        assertEquals(1, delivery.getAttemptCount());
        assertNotNull(delivery.getNextAttemptAt());

        assertTrue(
                delivery.getNextAttemptAt().isAfter(
                        LocalDateTime.now().plusSeconds(20)
                )
        );

        assertEquals(
                DeliveryAttemptResult.FAILURE,
                database.attempts().get(0).getResult()
        );
    }

    @Test
    void send_DuringBackoff_ShouldNotRetryImmediately() {
        NotificationDelivery delivery =
                database.add(NotificationPriority.HIGH);

        when(emailSender.supports(NotificationType.EMAIL))
                .thenReturn(true);

        doThrow(new RuntimeException(
                new ConnectException("Connection refused")
        )).when(emailSender).send(delivery);

        assertTrue(send(delivery.getId()));
        assertFalse(send(delivery.getId()));

        assertEquals(1, delivery.getAttemptCount());

        verify(emailSender, times(1)).send(delivery);
    }

    @Test
    void send_WhenFailureIsNotRetryable_ShouldFailImmediately() {
        NotificationDelivery delivery =
                database.add(NotificationPriority.NORMAL);

        when(emailSender.supports(NotificationType.EMAIL))
                .thenReturn(true);

        doThrow(new RuntimeException("SMTP result unknown"))
                .when(emailSender).send(delivery);

        assertTrue(send(delivery.getId()));

        assertEquals(
                NotificationStatus.FAILED,
                delivery.getStatus()
        );

        assertEquals(1, delivery.getAttemptCount());
        assertNull(delivery.getNextAttemptAt());
    }

    @Test
    void send_WhenLastAttemptFails_ShouldMarkFailed() {
        NotificationDelivery delivery =
                database.addSingleAttempt(NotificationPriority.NORMAL);

        when(emailSender.supports(NotificationType.EMAIL))
                .thenReturn(true);

        doThrow(new RuntimeException(
                new ConnectException("Connection refused")
        )).when(emailSender).send(delivery);

        assertTrue(send(delivery.getId()));

        assertEquals(
                NotificationStatus.FAILED,
                delivery.getStatus()
        );

        assertEquals(1, delivery.getAttemptCount());
        assertNull(delivery.getNextAttemptAt());
    }

    @Test
    void send_WhenAlreadySent_ShouldNotSendAgain() {
        NotificationDelivery delivery =
                database.add(NotificationPriority.NORMAL);

        when(emailSender.supports(NotificationType.EMAIL))
                .thenReturn(true);

        assertTrue(send(delivery.getId()));
        assertFalse(send(delivery.getId()));

        verify(emailSender, times(1)).send(delivery);
    }

    private boolean send(Long deliveryId) {
        String processorId =
                deliveryProcessor.currentProcessorId();

        if (!deliveryProcessor.claim(deliveryId, processorId)) {
            return false;
        }

        return deliveryProcessor.process(
                deliveryId, processorId
        );
    }

    private void mockCreation() {
        when(notificationRepository.save(any(Notification.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));

        when(deliveryRepository.save(any(NotificationDelivery.class)))
                .thenAnswer(invocation ->
                        invocation.getArgument(0));
    }
}