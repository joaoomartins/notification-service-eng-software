
package pt.uportalegre.estgd.ei.es.notificationservice.service;

import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import pt.uportalegre.estgd.ei.es.notificationservice.dto.DeliveryAttemptDto;
import pt.uportalegre.estgd.ei.es.notificationservice.dto.DeliveryDetailsDto;
import pt.uportalegre.estgd.ei.es.notificationservice.dto.EmailDetailsDto;
import pt.uportalegre.estgd.ei.es.notificationservice.dto.NotificationDetailsDto;
import pt.uportalegre.estgd.ei.es.notificationservice.dto.NotificationListItem;
import pt.uportalegre.estgd.ei.es.notificationservice.model.*;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.*;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.DeliveryAttemptRepository;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.EmailDetailsRepository;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.NotificationDeliveryRepository;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.NotificationRepository;

import java.util.ArrayList;
import java.util.List;

@Service
public class NotificationService {

    private static final String NO_SUBJECT = "(No subject)";

    private final NotificationRepository notificationRepository;
    private final NotificationDeliveryRepository deliveryRepository;
    private final EmailDetailsRepository emailDetailsRepository;
    private final DeliveryAttemptRepository attemptRepository;
    private final int maxAttempts;

    public NotificationService(NotificationRepository notificationRepository, NotificationDeliveryRepository deliveryRepository, EmailDetailsRepository emailDetailsRepository,
            DeliveryAttemptRepository attemptRepository,
            @Value("${notifications.delivery.max-attempts:3}") int maxAttempts) {

        if (maxAttempts < 1) {
            throw new IllegalArgumentException("notifications.delivery.max-attempts must be at least 1.");
        }

        this.notificationRepository = notificationRepository;
        this.deliveryRepository = deliveryRepository;
        this.emailDetailsRepository = emailDetailsRepository;
        this.attemptRepository = attemptRepository;
        this.maxAttempts = maxAttempts;
    }

    @Transactional
    public Page<NotificationListItem> findNotificationPage(int page, int size) {
        return notificationRepository.findAll(PageRequest.of(page, size, Sort.Direction.DESC, "createdAt"))
                .map(notification -> new NotificationListItem(
                        notification.getId(),
                        findEmailSubjectByNotificationId(notification.getId()),
                        notification.getCreatedAt()));
    }

    public NotificationDetailsDto findNotificationDetailsById(Long id) {
        Notification notification = findNotification(id);

        return new NotificationDetailsDto(
                notification.getId(),
                notification.getContent(),
                notification.getCreatedAt(),
                notification.getPriority());
    }

    @Transactional
    public Notification createEmailNotification(String content, String subject, List<EmailRecipient> recipients, NotificationPriority priority) {

        boolean hasToRecipient = recipients != null && recipients.stream()
                .anyMatch(recipient -> recipient.getRecipientType() == EmailRecipientType.TO);

        if (!hasToRecipient) {
            throw new IllegalArgumentException("At least one TO recipient is required.");
        }

        Notification notification = new Notification(content, priority);
        notification = notificationRepository.save(notification);

        NotificationDelivery delivery = new NotificationDelivery(
                notification,
                NotificationType.EMAIL,
                this.maxAttempts);

        delivery = deliveryRepository.save(delivery);

        EmailDetails emailDetails = new EmailDetails(delivery, subject);
        emailDetails.getRecipients().addAll(recipients);

        emailDetailsRepository.save(emailDetails);

        return notification;
    }

    @Transactional
    public Long createEmailNotificationFromStrings(String content, String subject, String to, String cc, String bcc, NotificationPriority priority) {

        List<EmailRecipient> recipients = new ArrayList<>();

        recipients.addAll(parseRecipients(to, EmailRecipientType.TO));
        recipients.addAll(parseRecipients(cc, EmailRecipientType.CC));
        recipients.addAll(parseRecipients(bcc, EmailRecipientType.BCC));

        return createEmailNotification(content, subject, recipients, priority).getId();
    }

    public List<EmailRecipient> parseRecipients(
            String addresses,
            EmailRecipientType type) {

        if (addresses == null || addresses.isBlank()) {
            return List.of();
        }

        List<EmailRecipient> recipients = new ArrayList<>();

        for (String address : addresses.split("[,;]")) {
            String trimmed = address.trim();

            if (!trimmed.isEmpty()) {
                recipients.add(new EmailRecipient(trimmed, type));
            }
        }

        return recipients;
    }

    private String findEmailSubjectByNotificationId(Long notificationId) {

        return deliveryRepository.findByNotificationId(notificationId).stream()
                .filter(delivery -> delivery.getType() == NotificationType.EMAIL)
                .findFirst()
                .flatMap(delivery -> emailDetailsRepository.findByDeliveryId(delivery.getId()))
                .map(EmailDetails::getSubject)
                .orElse(NO_SUBJECT);
    }

    @Transactional
    public EmailDetailsDto findEmailDetailsByDeliveryId(Long deliveryId) {

        NotificationDelivery delivery = findDelivery(deliveryId);

        if (delivery.getType() != NotificationType.EMAIL) {
            throw new IllegalArgumentException("This delivery is not an email.");
        }

        EmailDetails emailDetails = emailDetailsRepository.findByDeliveryId(deliveryId)
                .orElseThrow(() -> new IllegalArgumentException("Email details not found for delivery: " + deliveryId));

        return new EmailDetailsDto(delivery.getId(), emailDetails.getSubject(), delivery.getNotification().getContent(),
                new ArrayList<>(emailDetails.getRecipients()));
    }

    @Transactional
    public List<DeliveryDetailsDto> findDeliveryDetailsByNotificationId(
            Long notificationId) {

        findNotification(notificationId);

        return deliveryRepository.findByNotificationId(notificationId)
                .stream()
                .map(this::toDeliveryDetailsDto)
                .toList();
    }

    @Transactional
    public DeliveryDetailsDto findDeliveryDetailsById(Long deliveryId) {

        return toDeliveryDetailsDto(findDelivery(deliveryId));
    }

    private Notification findNotification(Long id) {
        return notificationRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Notification not found: " + id));
    }

    private NotificationDelivery findDelivery(Long deliveryId) {
        return deliveryRepository.findById(deliveryId)
                .orElseThrow(() -> new IllegalArgumentException("Delivery not found: " + deliveryId));
    }

    private DeliveryDetailsDto toDeliveryDetailsDto(NotificationDelivery delivery) {

        List<DeliveryAttempt> attempts =
                attemptRepository.findByDeliveryIdOrderByAttemptNumberAsc(delivery.getId());

        List<DeliveryAttemptDto> attemptDtos = attempts.stream()
                .map(attempt -> new DeliveryAttemptDto(
                        attempt.getAttemptNumber(),
                        attempt.getAttemptedAt(),
                        attempt.getResult(),
                        attempt.getErrorMessage()))
                .toList();

        String lastErrorMessage = attempts.isEmpty()
                ? null
                : attempts.getLast().getErrorMessage();

        return new DeliveryDetailsDto(
                delivery.getId(),
                delivery.getType(),
                delivery.getStatus(),
                delivery.getAttemptCount(),
                delivery.getMaxAttempts(),
                delivery.getSentAt(),
                lastErrorMessage,
                attemptDtos);
    }
}
