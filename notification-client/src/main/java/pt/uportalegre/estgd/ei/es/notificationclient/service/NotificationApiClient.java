
package pt.uportalegre.estgd.ei.es.notificationclient.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class NotificationApiClient {

    private final RestClient restClient;
    private final RestClient identityClient;
    private final String clientId;
    private final String clientSecret;

    private String token;
    private Instant tokenExpiresAt = Instant.MIN;

    public NotificationApiClient(
            @Value("${notification.service.url}")
            String serviceUrl,

            @Value("${notification.client.id}")
            String applicationId,

            @Value("${notification.client.secret}")
            String clientSecret,

            @Value("${notification.identity.token-url}")
            String tokenUrl,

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

        this.identityClient = RestClient.builder()
                .baseUrl(tokenUrl)
                .requestFactory(requestFactory)
                .build();
        this.clientId = applicationId;
        this.clientSecret = clientSecret;

        // Every call to the service carries a Bearer token from the identity system (Phase 5).
        this.restClient = RestClient.builder()
                .baseUrl(serviceUrl)
                .requestFactory(requestFactory)
                .requestInterceptor((request, body, execution) -> {
                    request.getHeaders().setBearerAuth(accessToken());
                    return execution.execute(request, body);
                })
                .build();
    }

    // OAuth2 client credentials: asks Keycloak for a token and reuses it until shortly before it expires.
    private synchronized String accessToken() {
        if (token != null && Instant.now().isBefore(tokenExpiresAt)) {
            return token;
        }

        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);

        Map<?, ?> response = identityClient.post()
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(Map.class);

        if (response == null || response.get("access_token") == null) {
            throw new IllegalStateException("The identity system did not return an access token.");
        }

        long expiresIn = ((Number) response.get("expires_in")).longValue();
        token = (String) response.get("access_token");
        tokenExpiresAt = Instant.now().plusSeconds(Math.max(expiresIn - 30, 0));

        return token;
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
