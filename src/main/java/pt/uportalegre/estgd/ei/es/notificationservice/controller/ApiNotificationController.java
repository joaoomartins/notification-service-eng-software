package pt.uportalegre.estgd.ei.es.notificationservice.controller;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import pt.uportalegre.estgd.ei.es.notificationservice.dto.DeliveryDetailsDto;
import pt.uportalegre.estgd.ei.es.notificationservice.dto.NotificationDetailsDto;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationPriority;
import pt.uportalegre.estgd.ei.es.notificationservice.service.NotificationService;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/notifications")
public class ApiNotificationController {

    private final NotificationService notificationService;

    public ApiNotificationController(
            NotificationService notificationService) {

        this.notificationService = notificationService;
    }

    public record CreateNotificationRequest(
            String content,
            NotificationPriority priority,
            boolean sendEmail,
            boolean sendDiscord,
            String discordTitle,
            String subject,
            String to,
            String cc,
            String bcc
    ) {
    }

    public record CreateNotificationResponse(
            Long notificationId,
            String sourceApplication,
            String requestStatus,
            List<DeliveryDetailsDto> deliveries
    ) {
    }

    public record NotificationResponse(
            Long notificationId,
            String content,
            NotificationPriority priority,
            String sourceApplication,
            List<DeliveryDetailsDto> deliveries
    ) {
    }

    @PostMapping
    public ResponseEntity<CreateNotificationResponse> createNotification(
            @RequestHeader("X-Application-Id")
            String applicationId,

            @RequestBody
            CreateNotificationRequest request) {

        validateApplicationId(applicationId);

        if (request == null) {
            throw new IllegalArgumentException(
                    "Request body is required."
            );
        }

        NotificationPriority priority =
                request.priority() == null
                        ? NotificationPriority.NORMAL
                        : request.priority();

        Long notificationId =
                notificationService.createExternalNotification(
                        request.content(),
                        request.subject(),
                        request.to(),
                        request.cc(),
                        request.bcc(),
                        priority,
                        request.sendEmail(),
                        request.sendDiscord(),
                        applicationId,
                        request.discordTitle()
                );

        List<DeliveryDetailsDto> deliveries =
                notificationService.findDeliveryDetailsByNotificationId(
                        notificationId
                );

        CreateNotificationResponse response =
                new CreateNotificationResponse(
                        notificationId,
                        applicationId,
                        "ACCEPTED",
                        deliveries
                );

        return ResponseEntity
                .status(HttpStatus.ACCEPTED)
                .header(
                        HttpHeaders.LOCATION,
                        "/api/v1/notifications/" + notificationId
                )
                .body(response);
    }

    @GetMapping("/{id}")
    public NotificationResponse getNotification(
            @PathVariable Long id,
            @RequestHeader("X-Application-Id") String applicationId) {

        validateNotificationOrigin(id, applicationId);

        NotificationDetailsDto notification =
                notificationService.findNotificationDetailsById(id);

        String sourceApplication =
                notificationService.findSourceApplication(id);

        List<DeliveryDetailsDto> deliveries =
                notificationService.findDeliveryDetailsByNotificationId(id);

        return new NotificationResponse(
                notification.getId(),
                notification.getContent(),
                notification.getPriority(),
                sourceApplication,
                deliveries
        );
    }

    @GetMapping("/{id}/deliveries")
    public List<DeliveryDetailsDto> getDeliveries(
            @PathVariable Long id,
            @RequestHeader("X-Application-Id") String applicationId) {

        validateNotificationOrigin(id, applicationId);

        return notificationService.findDeliveryDetailsByNotificationId(id);
    }

    private void validateApplicationId(String applicationId) {

        if (applicationId == null
                || !applicationId.matches("[a-zA-Z0-9_-]{1,80}")) {

            throw new IllegalArgumentException(
                    "Invalid X-Application-Id."
            );
        }
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleValidationError(
            IllegalArgumentException exception) {

        String message = exception.getMessage() == null
                ? "Invalid request."
                : exception.getMessage();

        if (message.startsWith("Notification not found:")) {
            return ResponseEntity
                    .status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", message));
        }

        return ResponseEntity
                .badRequest()
                .body(Map.of("error", message));
    }


    @GetMapping
    public List<NotificationService.ExternalNotificationSummary>
    getNotifications(
            @RequestHeader("X-Application-Id")
            String applicationId) {

        validateApplicationId(applicationId);

        return notificationService.findExternalNotifications(
                applicationId
        );
    }

    private void validateNotificationOrigin(
            Long notificationId,
            String applicationId) {

        validateApplicationId(applicationId);

        String origin =
                notificationService.findSourceApplication(notificationId);

        if (!java.util.Objects.equals(origin, applicationId)) {
            throw new IllegalArgumentException(
                    "Notification not found: " + notificationId
            );
        }
    }
}