package pt.uportalegre.estgd.ei.es.notificationservice;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import pt.uportalegre.estgd.ei.es.notificationservice.model.Notification;
import pt.uportalegre.estgd.ei.es.notificationservice.model.NotificationDelivery;
import pt.uportalegre.estgd.ei.es.notificationservice.model.SmsDetails;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationPriority;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationType;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.SmsDetailsRepository;
import pt.uportalegre.estgd.ei.es.notificationservice.sender.SmsNotificationSender;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SmsNotificationSenderTest {

    @Mock
    private SmsDetailsRepository smsDetailsRepository;

    private SmsNotificationSender sender;

    @BeforeEach
    void setUp() {
        sender = new SmsNotificationSender(smsDetailsRepository);
    }

    @Test
    void supports_ShouldOnlyAcceptSms() {
        assertTrue(sender.supports(NotificationType.SMS));
        assertFalse(sender.supports(NotificationType.EMAIL));
    }

    @Test
    void send_WhenDetailsExist_ShouldNotThrow() {
        NotificationDelivery delivery = smsDelivery(1L);
        when(smsDetailsRepository.findByDeliveryId(1L))
                .thenReturn(Optional.of(new SmsDetails(delivery, "+351912345678")));

        assertDoesNotThrow(() -> sender.send(delivery));

        verify(smsDetailsRepository).findByDeliveryId(1L);
    }

    @Test
    void send_WhenDetailsDoNotExist_ShouldThrowException() {
        NotificationDelivery delivery = smsDelivery(2L);
        when(smsDetailsRepository.findByDeliveryId(2L)).thenReturn(Optional.empty());

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> sender.send(delivery));

        assertEquals("SMS details not found for delivery 2", ex.getMessage());
    }

    private NotificationDelivery smsDelivery(Long id) {
        NotificationDelivery delivery = new NotificationDelivery(
                new Notification("Hello", NotificationPriority.NORMAL), NotificationType.SMS, 3);
        ReflectionTestUtils.setField(delivery, "id", id);

        return delivery;
    }
}