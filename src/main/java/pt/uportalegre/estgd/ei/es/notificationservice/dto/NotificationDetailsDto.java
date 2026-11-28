package pt.uportalegre.estgd.ei.es.notificationservice.dto;

import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationPriority;

import java.time.LocalDateTime;

public class NotificationDetailsDto {
    private final Long id;
    private final String content;
    private final LocalDateTime createdAt;
    private final NotificationPriority priority;

    public NotificationDetailsDto(Long id, String content, LocalDateTime createdAt, NotificationPriority priority) {
        this.id = id;
        this.content = content;
        this.createdAt = createdAt;
        this.priority = priority;
    }

    public Long getId() {
        return id;
    }

    public String getContent() {
        return content;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public NotificationPriority getPriority() {
        return priority;
    }
}
