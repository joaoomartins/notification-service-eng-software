
package pt.uportalegre.estgd.ei.es.notificationclient.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class NotificationApiClient {

    private final RestClient restClient;

    public NotificationApiClient(
            @Value("${notification.service.url}")
            String serviceUrl,

            @Value("${notification.client.id}")
            String applicationId,

            @Value("${notification.client.password}") String password,

            @Value("${notification.service.timeout-seconds:10}")
            int timeoutSeconds) {

        if (applicationId == null || applicationId.isBlank()) {
            throw new IllegalArgumentException(
                    "Notification Client ID is required."
            );
        }

        HttpClient httpClient =
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(5))
                        .build();

        JdkClientHttpRequestFactory requestFactory =
                new JdkClientHttpRequestFactory(httpClient);

        requestFactory.setReadTimeout(
                Duration.ofSeconds(timeoutSeconds)
        );

        this.restClient = RestClient.builder()
                .baseUrl(serviceUrl)
                .requestFactory(requestFactory)
                .defaultHeaders(headers -> headers.setBasicAuth(applicationId, password))
                .build();
    }

    public Map<String, Object> createNotification(
            String content,
            String priority,
            boolean sendEmail,
            boolean sendDiscord,
            String discordTitle,
            String subject,
            String to,
            String cc,
            String bcc) {

        Map<String, Object> request =
                new LinkedHashMap<>();

        request.put("content", content);
        request.put("priority", priority);

        request.put("sendEmail", sendEmail);
        request.put("sendDiscord", sendDiscord);
        request.put("discordTitle", discordTitle);

        request.put("subject", subject);
        request.put("to", to);
        request.put("cc", cc);
        request.put("bcc", bcc);

        return restClient.post()
                .uri("/api/v1/notifications")
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(Map.class);
    }

    public Map<String, Object> getNotification(Long id) {

        return restClient.get()
                .uri("/api/v1/notifications/{id}", id)
                .retrieve()
                .body(Map.class);
    }

    public List<?> getDeliveries(Long id) {

        return restClient.get()
                .uri(
                        "/api/v1/notifications/{id}/deliveries",
                        id
                )
                .retrieve()
                .body(List.class);
    }

    public List<?> getNotifications() {

        return restClient.get()
                .uri("/api/v1/notifications")
                .retrieve()
                .body(List.class);
    }

}
