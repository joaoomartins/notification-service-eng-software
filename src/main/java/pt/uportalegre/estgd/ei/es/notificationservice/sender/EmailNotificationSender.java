
package pt.uportalegre.estgd.ei.es.notificationservice.sender;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import pt.uportalegre.estgd.ei.es.notificationservice.model.EmailDetails;
import pt.uportalegre.estgd.ei.es.notificationservice.model.EmailRecipient;
import pt.uportalegre.estgd.ei.es.notificationservice.model.NotificationDelivery;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.EmailRecipientType;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationType;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.EmailDetailsRepository;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.NotificationDeliveryRepository;

import java.util.Arrays;
import java.util.List;

@Component
@Profile("!simulation")
public class EmailNotificationSender implements NotificationSender {

    private static final Logger logger =
            LoggerFactory.getLogger(EmailNotificationSender.class);

    private final JavaMailSender mailSender;
    private final EmailDetailsRepository emailDetailsRepository;
    private final NotificationDeliveryRepository deliveryRepository;
    private final TransactionTemplate transactionTemplate;

    public EmailNotificationSender(
            JavaMailSender mailSender,
            EmailDetailsRepository emailDetailsRepository,
            NotificationDeliveryRepository deliveryRepository,
            PlatformTransactionManager transactionManager) {

        this.mailSender = mailSender;
        this.emailDetailsRepository = emailDetailsRepository;
        this.deliveryRepository = deliveryRepository;

        this.transactionTemplate =
                new TransactionTemplate(transactionManager);

        this.transactionTemplate.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        this.transactionTemplate.setReadOnly(true);
    }

    private String readMessageId(MimeMessage message) {
        try {
            return message.getMessageID();
        } catch (MessagingException exception) {
            throw new IllegalStateException(
                    "Could not read the MIME Message-ID.",
                    exception
            );
        }
    }

    @Override
    public void send(NotificationDelivery delivery) {

        if (delivery == null || delivery.getId() == null) {
            throw new IllegalArgumentException(
                    "A persisted delivery is required.");
        }

        Long deliveryId = delivery.getId();

        /*
         * Load the required data and prepare the MIME
         * message inside a short read-only transaction.
         *
         * No SMTP network operation happens here.
         */
        MimeMessage message = transactionTemplate.execute(
                status -> prepareMessage(deliveryId)
        );

        if (message == null) {
            throw new IllegalStateException(
                    "Could not prepare message for delivery " +
                            deliveryId);
        }

        String messageId = readMessageId(message);

        if (messageId == null || messageId.isBlank()) {
            throw new IllegalStateException(
                    "Message-ID was not generated for delivery " +
                            deliveryId);
        }

        delivery.setExternalMessageId(messageId);

        logger.info(
                "[Delivery {}] Prepared Message-ID={}",
                deliveryId,
                messageId
        );

        mailSender.send(message);

        String finalMessageId = readMessageId(message);

        if (finalMessageId != null &&
                !finalMessageId.isBlank()) {

            delivery.setExternalMessageId(finalMessageId);
        }

        logger.info(
                "[Delivery {}] SMTP accepted. Message-ID={}",
                deliveryId,
                delivery.getExternalMessageId()
        );
    }

    private MimeMessage prepareMessage(Long deliveryId) {

        NotificationDelivery persistedDelivery =
                deliveryRepository.findById(deliveryId)
                        .orElseThrow(() ->
                                new IllegalArgumentException(
                                        "Delivery not found: " +
                                                deliveryId));

        EmailDetails emailDetails = emailDetailsRepository
                .findByDeliveryId(deliveryId)
                .orElseThrow(() ->
                        new IllegalStateException(
                                "Email details not found for delivery " +
                                        deliveryId));

        List<EmailRecipient> recipients =
                emailDetails.getRecipients();

        String[] to = filterRecipients(
                recipients, EmailRecipientType.TO);

        String[] cc = filterRecipients(
                recipients, EmailRecipientType.CC);

        String[] bcc = filterRecipients(
                recipients, EmailRecipientType.BCC);

        if (to.length == 0) {
            throw new IllegalStateException(
                    "At least one TO recipient is required.");
        }

        try {
            MimeMessage message =
                    mailSender.createMimeMessage();

            MimeMessageHelper helper =
                    new MimeMessageHelper(
                            message,
                            false,
                            "UTF-8"
                    );

            helper.setTo(to);

            if (cc.length > 0) {
                helper.setCc(cc);
            }

            if (bcc.length > 0) {
                helper.setBcc(bcc);
            }

            helper.setSubject(
                    emailDetails.getSubject()
            );

            helper.setText(
                    persistedDelivery
                            .getNotification()
                            .getContent()
            );

            message.saveChanges();

            return message;

        } catch (MessagingException exception) {

            throw new IllegalStateException(
                    "Could not prepare MIME message for delivery " +
                            deliveryId,
                    exception
            );
        }
    }

    @Override
    public boolean supports(NotificationType type) {
        return type == NotificationType.EMAIL;
    }

    private String[] filterRecipients(
            List<EmailRecipient> recipients,
            EmailRecipientType type) {

        return recipients.stream()
                .filter(recipient ->
                        recipient.getRecipientType() == type)
                .flatMap(recipient -> Arrays.stream(
                        recipient.getEmailAddress().split("[,;]")))
                .map(String::trim)
                .filter(address -> !address.isEmpty())
                .toArray(String[]::new);
    }
}
