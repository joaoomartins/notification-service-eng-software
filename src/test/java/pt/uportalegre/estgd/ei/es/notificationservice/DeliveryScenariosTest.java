package pt.uportalegre.estgd.ei.es.notificationservice;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import pt.uportalegre.estgd.ei.es.notificationservice.dto.NotificationDetailsDto;
import pt.uportalegre.estgd.ei.es.notificationservice.model.*;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.DeliveryAttemptResult;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.EmailRecipientType;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationPriority;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationStatus;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationType;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.DeliveryAttemptRepository;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.EmailDetailsRepository;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.NotificationDeliveryRepository;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.NotificationRepository;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.SmsDetailsRepository;
import pt.uportalegre.estgd.ei.es.notificationservice.sender.NotificationSender;
import pt.uportalegre.estgd.ei.es.notificationservice.service.DeliveryProcessor;
import pt.uportalegre.estgd.ei.es.notificationservice.service.NotificationService;

import java.util.List;
import java.util.Optional;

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
    private SmsDetailsRepository smsDetailsRepository;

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
        database = new FakeDeliveryDatabase(deliveryRepository, attemptRepository);

        deliveryProcessor = new DeliveryProcessor(deliveryRepository, attemptRepository,
                List.of(emailSender), transactionManager, 10, 60, 300
        );

        notificationService = new NotificationService(notificationRepository, deliveryRepository,
                emailDetailsRepository, smsDetailsRepository, attemptRepository, 3
        );
    }

    @Test
    void createEmailNotification_WithValidRecipients_Success() {
        String content = "Hello World";
        String subject = "Subject Test";
        List<EmailRecipient> recipients = List.of(
                new EmailRecipient("22999@uportalegre.pt", EmailRecipientType.TO),
                new EmailRecipient("23406@uportalegre.pt", EmailRecipientType.CC)
        );

        when(notificationRepository.save(any(Notification.class))).thenAnswer(i -> i.getArgument(0));
        when(deliveryRepository.save(any(NotificationDelivery.class))).thenAnswer(i -> i.getArgument(0));

        Notification result = notificationService.createEmailNotification(content, subject, recipients,
                NotificationPriority.HIGH);

        assertNotNull(result);
        assertEquals(content, result.getContent());
        assertEquals(NotificationPriority.HIGH, result.getPriority());
        verify(notificationRepository, times(1)).save(any(Notification.class));
        verify(deliveryRepository, times(1)).save(any(NotificationDelivery.class));
        verify(emailDetailsRepository, times(1)).save(any(EmailDetails.class));
    }

    @Test
    void createEmailNotification_WithoutToRecipient_ShouldThrowException() {
        List<EmailRecipient> recipients = List.of(
                new EmailRecipient("22999@uportalegre.pt", EmailRecipientType.CC)
        );

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                notificationService.createEmailNotification("Content", "Subject", recipients,
                        NotificationPriority.NORMAL)
        );

        assertEquals("At least one TO recipient is required.", ex.getMessage());
        verifyNoInteractions(notificationRepository, deliveryRepository, emailDetailsRepository);
    }

    @Test
    void createEmailNotification_ShouldStoreSourceApplication() {
        when(notificationRepository.save(any(Notification.class))).thenAnswer(i -> i.getArgument(0));
        when(deliveryRepository.save(any(NotificationDelivery.class))).thenAnswer(i -> i.getArgument(0));
        List<EmailRecipient> recipients = List.of(new EmailRecipient("22999@uportalegre.pt", EmailRecipientType.TO));

        Notification result = notificationService.createEmailNotification(
                "Hello", "Subject", recipients, NotificationPriority.NORMAL, "billing-app");

        assertEquals("billing-app", result.getSourceApplication());
    }

    @Test
    void createSmsNotification_ShouldSaveSmsDeliveryAndDetails() {
        when(notificationRepository.save(any(Notification.class))).thenAnswer(i -> i.getArgument(0));
        when(deliveryRepository.save(any(NotificationDelivery.class))).thenAnswer(i -> i.getArgument(0));

        Notification result = notificationService.createSmsNotification(
                "Your code is 1234", " +351912345678 ", NotificationPriority.HIGH, "auth-app");

        ArgumentCaptor<NotificationDelivery> deliveryCaptor = ArgumentCaptor.forClass(NotificationDelivery.class);
        verify(deliveryRepository).save(deliveryCaptor.capture());
        ArgumentCaptor<SmsDetails> smsCaptor = ArgumentCaptor.forClass(SmsDetails.class);
        verify(smsDetailsRepository).save(smsCaptor.capture());

        assertEquals("auth-app", result.getSourceApplication());
        assertEquals(NotificationType.SMS, deliveryCaptor.getValue().getType());
        assertEquals("+351912345678", smsCaptor.getValue().getPhoneNumber());
    }

    @Test
    void createSmsNotification_WithBlankPhone_ShouldThrowException() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                notificationService.createSmsNotification("Hi", "  ", NotificationPriority.NORMAL, "auth-app")
        );

        assertEquals("A phone number is required.", ex.getMessage());
        verifyNoInteractions(notificationRepository, deliveryRepository, smsDetailsRepository);
    }

    @Test
    void send_WhenSuccess_ShouldMarkAsSentAndSuccessAttempt() {
        NotificationDelivery delivery = database.add(NotificationPriority.NORMAL);

        when(emailSender.supports(NotificationType.EMAIL)).thenReturn(true);

        NotificationDelivery result = send(delivery.getId());

        assertEquals(NotificationStatus.SENT, result.getStatus());
        assertEquals(1, result.getAttemptCount());
        assertNotNull(result.getSentAt());
        assertNull(result.getProcessorId());
        assertNull(result.getStartedAt());

        verify(emailSender, times(1)).send(delivery);

        ArgumentCaptor<DeliveryAttempt> attemptCaptor = ArgumentCaptor.forClass(DeliveryAttempt.class);
        verify(attemptRepository).save(attemptCaptor.capture());
        assertEquals(DeliveryAttemptResult.SUCCESS, attemptCaptor.getValue().getResult());
        assertEquals(1, attemptCaptor.getValue().getAttemptNumber());
        assertNull(attemptCaptor.getValue().getErrorMessage());
    }

    @Test
    void send_WhenSenderFailsAndAttemptsRemain_ShouldKeepPending() {
        NotificationDelivery delivery = database.add(NotificationPriority.NORMAL);

        when(emailSender.supports(NotificationType.EMAIL)).thenReturn(true);
        doThrow(new RuntimeException("Error connecting SMTP")).when(emailSender).send(delivery);

        NotificationDelivery result = send(delivery.getId());

        assertEquals(NotificationStatus.PENDING, result.getStatus());
        assertEquals(1, result.getAttemptCount());
        assertNull(result.getSentAt());
        assertNull(result.getProcessorId());

        ArgumentCaptor<DeliveryAttempt> attemptCaptor = ArgumentCaptor.forClass(DeliveryAttempt.class);
        verify(attemptRepository).save(attemptCaptor.capture());
        assertEquals(DeliveryAttemptResult.FAILURE, attemptCaptor.getValue().getResult());
        assertEquals("Error connecting SMTP", attemptCaptor.getValue().getErrorMessage());
    }

    @Test
    void send_WhenSenderFailsOnLastAttempt_ShouldMarkAsFailed() {
        NotificationDelivery delivery = database.addSingleAttempt(NotificationPriority.NORMAL);

        when(emailSender.supports(NotificationType.EMAIL)).thenReturn(true);
        doThrow(new RuntimeException("Timeout")).when(emailSender).send(delivery);

        NotificationDelivery result = send(delivery.getId());

        assertEquals(NotificationStatus.FAILED, result.getStatus());
        assertEquals(1, result.getAttemptCount());
        assertNull(result.getSentAt());
    }

    @Test
    void send_WhenFailsTwiceThenSucceeds_ShouldRecordEveryAttempt() {
        NotificationDelivery delivery = database.add(NotificationPriority.NORMAL);

        when(emailSender.supports(NotificationType.EMAIL)).thenReturn(true);
        doThrow(new RuntimeException("Error 1"))
                .doThrow(new RuntimeException("Error 2"))
                .doNothing()
                .when(emailSender).send(delivery);

        send(delivery.getId());
        send(delivery.getId());
        NotificationDelivery result = send(delivery.getId());

        assertEquals(NotificationStatus.SENT, result.getStatus());
        assertEquals(3, result.getAttemptCount());

        ArgumentCaptor<DeliveryAttempt> attemptCaptor = ArgumentCaptor.forClass(DeliveryAttempt.class);
        verify(attemptRepository, times(3)).save(attemptCaptor.capture());

        List<DeliveryAttempt> attempts = attemptCaptor.getAllValues();
        assertEquals(DeliveryAttemptResult.FAILURE, attempts.getFirst().getResult());
        assertEquals(1, attempts.get(0).getAttemptNumber());
        assertEquals("Error 1", attempts.get(0).getErrorMessage());
        assertEquals(DeliveryAttemptResult.FAILURE, attempts.get(1).getResult());
        assertEquals(2, attempts.get(1).getAttemptNumber());
        assertEquals("Error 2", attempts.get(1).getErrorMessage());
        assertEquals(DeliveryAttemptResult.SUCCESS, attempts.get(2).getResult());
        assertEquals(3, attempts.get(2).getAttemptNumber());
    }

    @Test
    void send_WhenAttemptsAreExhausted_ShouldNotSendAgain() {
        NotificationDelivery delivery = database.addSingleAttempt(NotificationPriority.NORMAL);

        when(emailSender.supports(NotificationType.EMAIL)).thenReturn(true);
        doThrow(new RuntimeException("Timeout")).when(emailSender).send(delivery);

        send(delivery.getId());
        NotificationDelivery result = send(delivery.getId());

        assertEquals(NotificationStatus.FAILED, result.getStatus());
        assertEquals(1, result.getAttemptCount());
        verify(emailSender, times(1)).send(delivery);
        verify(attemptRepository, times(1)).save(any(DeliveryAttempt.class));
    }

    @Test
    void send_WhenAlreadySent_ShouldNotSendAgain() {
        NotificationDelivery delivery = database.add(NotificationPriority.NORMAL);

        when(emailSender.supports(NotificationType.EMAIL)).thenReturn(true);

        send(delivery.getId());
        NotificationDelivery result = send(delivery.getId());

        assertEquals(NotificationStatus.SENT, result.getStatus());
        assertEquals(1, result.getAttemptCount());
        verify(emailSender, times(1)).send(delivery);
    }

    @Test
    void findNotificationDetailsById_WhenNotificationExists_ShouldReturnDto() {
        Notification notification = new Notification("Hello World", NotificationPriority.HIGH);
        when(notificationRepository.findById(1L)).thenReturn(Optional.of(notification));

        NotificationDetailsDto dto = notificationService.findNotificationDetailsById(1L);

        assertEquals("Hello World", dto.getContent());
        assertEquals(NotificationPriority.HIGH, dto.getPriority());
    }

    @Test
    void findNotificationDetailsById_WhenNotificationDoesNotExist_ShouldThrowException() {
        when(notificationRepository.findById(99L)).thenReturn(Optional.empty());

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                notificationService.findNotificationDetailsById(99L)
        );

        assertEquals("Notification not found: 99", ex.getMessage());
    }

    private NotificationDelivery send(Long deliveryId) {
        String processorId = deliveryProcessor.currentProcessorId();

        if (deliveryProcessor.claim(deliveryId, processorId)) {
            deliveryProcessor.process(deliveryId, processorId);
        }

        return deliveryRepository.findById(deliveryId).orElseThrow();
    }
}
