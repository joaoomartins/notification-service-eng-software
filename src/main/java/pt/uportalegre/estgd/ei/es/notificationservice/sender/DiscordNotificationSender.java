
package pt.uportalegre.estgd.ei.es.notificationservice.sender;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import pt.uportalegre.estgd.ei.es.notificationservice.model.Notification;
import pt.uportalegre.estgd.ei.es.notificationservice.model.NotificationDelivery;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationType;
import pt.uportalegre.estgd.ei.es.notificationservice.repository.NotificationRepository;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;

@Component
public class DiscordNotificationSender implements NotificationSender {

    private final RestClient restClient;
    private final String webhookUrl;
    private final NotificationRepository notificationRepository;

    public DiscordNotificationSender(
            @Value("${discord.webhook.notification.url:}")
            String webhookUrl,
            NotificationRepository notificationRepository) {

        this.webhookUrl = webhookUrl;
        this.notificationRepository = notificationRepository;

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        JdkClientHttpRequestFactory requestFactory =
                new JdkClientHttpRequestFactory(httpClient);

        requestFactory.setReadTimeout(Duration.ofSeconds(10));

        this.restClient = RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }

    @Override
    public boolean supports(NotificationType type) {
        return type == NotificationType.DISCORD;
    }

    @Override
    public void send(NotificationDelivery delivery) {

        if (webhookUrl == null || webhookUrl.isBlank()) {
            throw new IllegalStateException("Discord notification webhook URL is not configured.");
        }

        Long notificationId = delivery.getNotification().getId();

        // A entidade Notification é obtida numa consulta independente.
        // Não aceder às propriedades da relação LAZY da entrega fora da sessão JPA.
        Notification notification = notificationRepository.findById(notificationId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Notification not found: " + notificationId));

        String content = notification.getContent();

        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("Discord message content cannot be empty.");
        }

        if (content.length() > 2000) {
            throw new IllegalArgumentException("Discord message exceeds 2000 characters.");
        }

        String applicationName = notification.getSourceApplication();
        String priority = notification.getPriority().name();

        int color = switch (priority) {
            case "HIGH" -> 15158332;   // red
            case "NORMAL" -> 3447003;  // blue
            case "LOW" -> 3066993;     // green
            default -> 9807270;
        };

        String discordTitle = delivery.getDiscordTitle();
        if (discordTitle == null || discordTitle.isBlank()) {
            discordTitle = "New notification";
        }

        Map<String, Object> embed = Map.of(
                "title", discordTitle,
                "description", content,
                "color", color,
                "fields", List.of(
                        Map.of(
                                "name", "Notification ID",
                                "value", String.valueOf(notificationId),
                                "inline", true
                        ),
                        Map.of(
                                "name", "Priority",
                                "value", priority,
                                "inline", true
                        ),
                        Map.of(
                                "name", "Origin",
                                "value", applicationName == null
                                        ? "Unknown"
                                        : applicationName,
                                "inline", false
                        )
                ),
                "footer", Map.of(
                        "text", "Notification Service"
                )
        );

        Map<String, Object> payload = Map.of(
                "username", "Notification Service",
                "embeds", List.of(embed),
                "allowed_mentions", Map.of(
                        "parse", List.of()
                )
        );

        String separator = webhookUrl.contains("?") ? "&" : "?";

        URI uri = URI.create(webhookUrl + separator + "wait=true");

        try {
            ResponseEntity<Map> response = restClient.post()
                    .uri(uri).contentType(MediaType.APPLICATION_JSON)
                    .body(payload).retrieve().toEntity(Map.class);

            Map<?, ?> body = response.getBody();

            if (body == null || !(body.get("id") instanceof String messageId) || messageId.isBlank()) {

                throw new IllegalStateException("Discord did not return a message ID. " + "Delivery outcome is uncertain.");
            }

            delivery.setExternalMessageId(messageId);

        } catch (RestClientResponseException exception) {

            throw new IllegalStateException(
                    "Discord returned HTTP " + exception.getStatusCode().value() + ". Delivery was not confirmed.", exception
            );
        }
    }
}