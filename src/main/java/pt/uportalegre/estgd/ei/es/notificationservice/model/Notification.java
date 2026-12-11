package pt.uportalegre.estgd.ei.es.notificationservice.model;

import jakarta.persistence.*;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationPriority;
import java.time.LocalDateTime;

@Entity
@Table(name = "notifications")
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private NotificationPriority priority =
            NotificationPriority.NORMAL;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(length = 80)
    private String sourceApplication;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }

    protected Notification() {
    }

    public Notification(
            String content,
            NotificationPriority priority) {

        this(content, priority, "WEB");
    }

    public Notification(
            String content,
            NotificationPriority priority,
            String sourceApplication) {

        this.content = content;
        this.priority = priority;
        this.sourceApplication = sourceApplication;
    }

    public Long getId() {
        return id;
    }

    public String getContent() {
        return content;
    }

    public NotificationPriority getPriority() {
        return priority;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public String getSourceApplication() {
        return sourceApplication;
    }

    public void setSourceApplication(String sourceApplication) {
        this.sourceApplication = sourceApplication;
    }
}