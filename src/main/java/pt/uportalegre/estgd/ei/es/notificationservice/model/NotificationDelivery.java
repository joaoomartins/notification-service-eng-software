
package pt.uportalegre.estgd.ei.es.notificationservice.model;

import jakarta.persistence.*;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationStatus;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationType;

import java.time.LocalDateTime;

@Entity
@Table(name = "notification_deliveries")
public class NotificationDelivery {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "notification_id", nullable = false)
    private Notification notification;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private NotificationType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private NotificationStatus status;

    @Column(nullable = false)
    private int maxAttempts;

    @Column(nullable = false)
    private int attemptCount;

    @Column(unique = true)
    private String externalMessageId;

    // Optional title for the Discord embed, persisted for asynchronous delivery.
    @Column(length = 256)
    private String discordTitle;

    private LocalDateTime sentAt;
    private String processorId;
    private LocalDateTime startedAt;

    // SMTP retry scheduling
    private LocalDateTime nextAttemptAt;

    // Bounce feedback
    @Column(length = 255)
    private String lastBounceMessageId;

    @Column(length = 320)
    private String failedRecipient;

    @Column(columnDefinition = "TEXT")
    private String bounceReason;

    private Boolean permanentBounce;
    private LocalDateTime bouncedAt;

    protected NotificationDelivery() {
    }

    public NotificationDelivery(
            Notification notification,
            NotificationType type,
            int maxAttempts) {

        if (maxAttempts < 1) {
            throw new IllegalArgumentException(
                    "Max attempts must be at least 1.");
        }

        this.notification = notification;
        this.type = type;
        this.status = NotificationStatus.PENDING;
        this.maxAttempts = maxAttempts;
        this.attemptCount = 0;
    }

    public String getDiscordTitle() {
        return discordTitle;
    }

    public void setDiscordTitle(String discordTitle) {
        this.discordTitle = discordTitle;
    }

    public Long getId() {
        return id;
    }

    public Notification getNotification() {
        return notification;
    }

    public NotificationType getType() {
        return type;
    }

    public NotificationStatus getStatus() {
        return status;
    }

    public void setStatus(NotificationStatus status) {
        this.status = status;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public int getAttemptCount() {
        return attemptCount;
    }

    public void incrementAttemptCount() {
        if (attemptCount >= maxAttempts) {
            throw new IllegalStateException(
                    "Max number of attempts has been reached.");
        }
        attemptCount++;
    }

    public String getExternalMessageId() {
        return externalMessageId;
    }

    public void setExternalMessageId(String externalMessageId) {
        this.externalMessageId = externalMessageId;
    }

    public LocalDateTime getSentAt() {
        return sentAt;
    }

    public void setSentAt(LocalDateTime sentAt) {
        this.sentAt = sentAt;
    }

    public String getProcessorId() {
        return processorId;
    }

    public void setProcessorId(String processorId) {
        this.processorId = processorId;
    }

    public LocalDateTime getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(LocalDateTime startedAt) {
        this.startedAt = startedAt;
    }

    public LocalDateTime getNextAttemptAt() {
        return nextAttemptAt;
    }

    public void setNextAttemptAt(LocalDateTime nextAttemptAt) {
        this.nextAttemptAt = nextAttemptAt;
    }

    public String getLastBounceMessageId() {
        return lastBounceMessageId;
    }

    public String getFailedRecipient() {
        return failedRecipient;
    }

    public String getBounceReason() {
        return bounceReason;
    }

    public Boolean getPermanentBounce() {
        return permanentBounce;
    }

    public LocalDateTime getBouncedAt() {
        return bouncedAt;
    }

    public void registerBounce(
            String bounceMessageId,
            String recipient,
            String reason,
            boolean permanent) {

        if (status != NotificationStatus.AWAITING_CONFIRMATION
                && status != NotificationStatus.SENT
                && status != NotificationStatus.BOUNCED) {

            throw new IllegalStateException(
                    "Cannot register bounce for status: " + status);
        }

        this.lastBounceMessageId = bounceMessageId;
        this.failedRecipient = recipient;
        this.bounceReason = reason;
        this.permanentBounce = permanent;
        this.bouncedAt = LocalDateTime.now();

        if (permanent) {
            this.status = NotificationStatus.BOUNCED;
        } else if (status != NotificationStatus.BOUNCED) {
            this.status = NotificationStatus.AWAITING_CONFIRMATION;
        }
    }
}
