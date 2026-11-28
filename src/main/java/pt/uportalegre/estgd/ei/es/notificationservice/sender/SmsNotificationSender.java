package pt.uportalegre.estgd.ei.es.notificationservice.sender;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import pt.uportalegre.estgd.ei.es.notificationservice.model.NotificationDelivery;
import pt.uportalegre.estgd.ei.es.notificationservice.model.SmsDetails;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationType;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.SmsDetailsRepository;

@Component
public class SmsNotificationSender implements NotificationSender {

    private static final Logger logger = LoggerFactory.getLogger(SmsNotificationSender.class);

    private final  SmsDetailsRepository smsDetailsRepository;

    public SmsNotificationSender(SmsDetailsRepository smsDetailsRepository){
        this.smsDetailsRepository = smsDetailsRepository;
    }

    @Override
    public void send(NotificationDelivery delivery){
        SmsDetails smsDetails = smsDetailsRepository.findByDeliveryId(delivery.getId()).orElseThrow(()->
                 new IllegalStateException("SMS details not found for delivery " + delivery.getId()));


        logger.info("SMS sent to {}: {}", smsDetails.getPhoneNumber(), delivery.getNotification().getContent());
    }

    @Override
    public boolean supports(NotificationType type) {
        return type == NotificationType.SMS;
    }

}
