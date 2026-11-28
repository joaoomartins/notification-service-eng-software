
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
import pt.uportalegre.estgd.ei.es.notificationservice.dto.NotificationRequest;
import pt.uportalegre.estgd.ei.es.notificationservice.dto.NotificationStatusDto;
import pt.uportalegre.estgd.ei.es.notificationservice.model.*;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.*;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.DeliveryAttemptRepository;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.EmailDetailsRepository;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.NotificationDeliveryRepository;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.NotificationRepository;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.SmsDetailsRepository;

import java.util.ArrayList;
import java.util.List;

@Service
public class NotificationService {

    private static final String NO_SUBJECT = "(No subject)";

    private final NotificationRepository notificationRepository;
    private final NotificationDeliveryRepository deliveryRepository;
    private final EmailDetailsRepository emailDetailsRepository;
    private final SmsDetailsRepository smsDetailsRepository;
    private final DeliveryAttemptRepository attemptRepository;
    private final int maxAttempts;

    public NotificationService(NotificationRepository notificationRepository, NotificationDeliveryRepository deliveryRepository, EmailDetailsRepository emailDetailsRepository,
            SmsDetailsRepository smsDetailsRepository,
            DeliveryAttemptRepository attemptRepository,
            @Value("${notifications.delivery.max-attempts:3}") int maxAttempts) {

        if (maxAttempts < 1) {
            throw new IllegalArgumentException("notifications.delivery.max-attempts must be at least 1.");
        }

        this.notificationRepository = notificationRepository;
        this.deliveryRepository = deliveryRepository;
        this.emailDetailsRepository = emailDetailsRepository;
        this.smsDetailsRepository = smsDetailsRepository;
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
                notification.getPriority(),
                notification.getSourceApplication());
    }

    @Transactional
    public Notification createEmailNotification(String content, String subject, List<EmailRecipient> recipients, NotificationPriority priority) {
        return createEmailNotification(content, subject, recipients, priority, Notification.DEFAULT_SOURCE_APPLICATION);
    }

    @Transactional
    public Notification createEmailNotification(String content, String subject, List<EmailRecipient> recipients, NotificationPriority priority, String sourceApplication) {

        boolean hasToRecipient = recipients != null && recipients.stream()
                .anyMatch(recipient -> recipient.getRecipientType() == EmailRecipientType.TO);

        if (!hasToRecipient) {
            throw new IllegalArgumentException("At least one TO recipient is required.");
        }

        Notification notification = saveNotification(content, priority, sourceApplication);
        NotificationDelivery delivery = saveDelivery(notification, NotificationType.EMAIL);

        EmailDetails emailDetails = new EmailDetails(delivery, subject);
        emailDetails.getRecipients().addAll(recipients);

        emailDetailsRepository.save(emailDetails);

        return notification;
    }

    @Transactional
    public Notification createSmsNotification(String content, String phoneNumber, NotificationPriority priority, String sourceApplication) {

        if (phoneNumber == null || phoneNumber.isBlank()) {
            throw new IllegalArgumentException("A phone number is required.");
        }

        Notification notification = saveNotification(content, priority, sourceApplication);
        NotificationDelivery delivery = saveDelivery(notification, NotificationType.SMS);

        smsDetailsRepository.save(new SmsDetails(delivery, phoneNumber.trim()));

        return notification;
    }

    private Notification saveNotification(String content, NotificationPriority priority, String sourceApplication) {
        return notificationRepository.save(new Notification(content, priority, sourceApplication));
    }

    private NotificationDelivery saveDelivery(Notification notification, NotificationType type) {
        return deliveryRepository.save(new NotificationDelivery(notification, type, this.maxAttempts));
    }

    @Transactional
    public Long createEmailNotificationFromStrings(String content, String subject, String to, String cc, String bcc, NotificationPriority priority) {
        return createEmailNotificationFromStrings(content, subject, to, cc, bcc, priority, Notification.DEFAULT_SOURCE_APPLICATION);
    }

    @Transactional
    public Long createEmailNotificationFromStrings(String content, String subject, String to, String cc, String bcc, NotificationPriority priority, String sourceApplication) {

        List<EmailRecipient> recipients = new ArrayList<>();

        recipients.addAll(parseRecipients(to, EmailRecipientType.TO));
        recipients.addAll(parseRecipients(cc, EmailRecipientType.CC));
        recipients.addAll(parseRecipients(bcc, EmailRecipientType.BCC));

        return createEmailNotification(content, subject, recipients, priority, sourceApplication).getId();
    }

    // Entry point for external applications: one request creates one delivery of the requested type.
    @Transactional
    public Long createNotification(NotificationRequest request) {
        return switch (request.getType()) {
            case EMAIL -> {
                if (request.getSubject() == null || request.getSubject().isBlank()) {
                    throw new IllegalArgumentException("A subject is required for EMAIL notifications.");
                }

                yield createEmailNotificationFromStrings(request.getContent(), request.getSubject(), request.getTo(),
                        request.getCc(), request.getBcc(), request.getPriority(), request.getSourceApplication());
            }
            case SMS -> createSmsNotification(request.getContent(), request.getPhoneNumber(),
                    request.getPriority(), request.getSourceApplication()).getId();
        };
    }

    @Transactional
    public NotificationStatusDto findNotificationStatus(Long id) {
        return toStatusDto(findNotification(id));
    }

    @Transactional
    public DeliveryDetailsDto findProcessingResult(Long notificationId) {
        findNotification(notificationId);

        return toDeliveryDetailsDto(findSingleDelivery(notificationId));
    }

    @Transactional
    public List<NotificationStatusDto> findStatusesBySourceApplication(String sourceApplication, int page, int size) {
        return notificationRepository
                .findBySourceApplication(sourceApplication, PageRequest.of(page, size, Sort.Direction.DESC, "createdAt"))
                .map(this::toStatusDto)
                .getContent();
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
                .orElseThrow(() -> new NotificationNotFoundException("Notification not found: " + id));
    }

    private NotificationDelivery findDelivery(Long deliveryId) {
        return deliveryRepository.findById(deliveryId)
                .orElseThrow(() -> new NotificationNotFoundException("Delivery not found: " + deliveryId));
    }

    private NotificationDelivery findSingleDelivery(Long notificationId) {
        return deliveryRepository.findByNotificationId(notificationId).stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Notification " + notificationId + " has no delivery."));
    }

    private NotificationStatusDto toStatusDto(Notification notification) {
        NotificationDelivery delivery = findSingleDelivery(notification.getId());

        return new NotificationStatusDto(
                notification.getId(),
                notification.getSourceApplication(),
                notification.getPriority(),
                notification.getCreatedAt(),
                delivery.getId(),
                delivery.getType(),
                delivery.getStatus());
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
