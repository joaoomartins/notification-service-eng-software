
package pt.uportalegre.estgd.ei.es.notificationservice.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import pt.uportalegre.estgd.ei.es.notificationservice.model.NotificationDelivery;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationStatus;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.NotificationDeliveryRepository;
import pt.uportalegre.estgd.ei.es.notificationservice.service.BounceReader.BounceReport;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Service
@Profile("!simulation")
@ConditionalOnProperty(
        name = "notifications.bounce.enabled",
        havingValue = "true"
)
public class BounceFeedbackService {

    private static final Logger logger =
            LoggerFactory.getLogger(BounceFeedbackService.class);

    private final BounceReader reader;
    private final NotificationDeliveryRepository deliveryRepository;
    private final TransactionTemplate transactionTemplate;

    @Value("${notifications.bounce.confirmation-delay-ms:60000}")
    private long confirmationDelayMs;

    public BounceFeedbackService(
            BounceReader reader,
            NotificationDeliveryRepository deliveryRepository,
            PlatformTransactionManager transactionManager) {

        this.reader = reader;
        this.deliveryRepository = deliveryRepository;

        this.transactionTemplate =
                new TransactionTemplate(transactionManager);

        this.transactionTemplate.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW
        );
    }

    public void checkBounces() {

        List<BounceReport> reports;

        try {
            // No JPA transaction during the IMAP request.
            reports = reader.readBounces();

        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Gmail IMAP verification failed.",
                    exception
            );
        }

        boolean processingFailed = false;

        for (BounceReport report : reports) {

            try {
                processBounce(report);

            } catch (Exception exception) {
                processingFailed = true;

                logger.error(
                        "Failed to process bounce {}",
                        report.bounceMessageId(),
                        exception
                );
            }
        }

        if (processingFailed) {
            throw new IllegalStateException(
                    "One or more bounce reports could not be processed."
            );
        }

        confirmWithoutKnownBounce();
    }

    private void processBounce(BounceReport report) {

        Optional<NotificationDelivery> delivery =
                findOriginalDelivery(report);

        if (delivery.isEmpty()) {
            return;
        }

        Long deliveryId = delivery.get().getId();

        String originalMessageId =
                delivery.get().getExternalMessageId();

        transactionTemplate.executeWithoutResult(status -> {

            NotificationDelivery current =
                    deliveryRepository.findById(deliveryId)
                            .orElseThrow();

            if (!originalMessageId.equals(
                    current.getExternalMessageId())) {

                throw new IllegalStateException(
                        "Message-ID does not match delivery " +
                                deliveryId
                );
            }

            NotificationStatus currentStatus =
                    current.getStatus();

            if (currentStatus !=
                    NotificationStatus.AWAITING_CONFIRMATION
                    && currentStatus != NotificationStatus.SENT
                    && currentStatus != NotificationStatus.BOUNCED) {

                return;
            }

            /*
             * Avoid processing the same DSN message
             * repeatedly on subsequent IMAP scans.
             */
            if (report.bounceMessageId() != null
                    && !report.bounceMessageId().isBlank()
                    && report.bounceMessageId().equals(
                    current.getLastBounceMessageId())) {

                return;
            }

            current.registerBounce(
                    report.bounceMessageId(),
                    report.failedRecipient(),
                    report.reason(),
                    report.permanent()
            );

            logger.warn(
                    "Delivery feedback: delivery={}, " +
                            "recipient={}, permanent={}, reason={}",
                    deliveryId,
                    report.failedRecipient(),
                    report.permanent(),
                    report.reason()
            );
        });
    }

    /**
     * SENT means SMTP accepted the message and no
     * rejection was detected during observation.
     *
     * This is not positive proof of final delivery.
     */
    private void confirmWithoutKnownBounce() {

        if (confirmationDelayMs < 1) {
            throw new IllegalStateException(
                    "Confirmation delay must be positive."
            );
        }

        LocalDateTime cutoff =
                LocalDateTime.now().minus(
                        Duration.ofMillis(confirmationDelayMs)
                );

        Integer confirmed =
                transactionTemplate.execute(status ->
                        deliveryRepository.markSentAfterObservation(
                                NotificationStatus.AWAITING_CONFIRMATION,
                                NotificationStatus.SENT,
                                cutoff
                        )
                );

        int count = confirmed == null ? 0 : confirmed;

        if (count > 0) {
            logger.info(
                    "{} deliveries marked SENT after " +
                            "successful IMAP verification.",
                    count
            );
        }
    }

    private Optional<NotificationDelivery> findOriginalDelivery(
            BounceReport report) {

        Optional<NotificationDelivery> delivery =
                searchByHeader(report.inReplyTo());

        if (delivery.isPresent()) {
            return delivery;
        }

        return searchByHeader(report.references());
    }

    private Optional<NotificationDelivery> searchByHeader(
            String header) {

        for (String messageId :
                BounceReader.extractMessageIds(header)) {

            Optional<NotificationDelivery> delivery =
                    deliveryRepository.findByExternalMessageId(
                            messageId
                    );

            if (delivery.isPresent()) {
                return delivery;
            }
        }

        return Optional.empty();
    }
}