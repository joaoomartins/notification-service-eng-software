package pt.uportalegre.estgd.ei.es.notificationservice.dto;

import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationPriority;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationStatus;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationType;

import java.time.LocalDateTime;

public record NotificationStatusDto(
        Long id,
        String sourceApplication,
        NotificationPriority priority,
        LocalDateTime createdAt,
        Long deliveryId,
        NotificationType type,
        NotificationStatus status) {
}
