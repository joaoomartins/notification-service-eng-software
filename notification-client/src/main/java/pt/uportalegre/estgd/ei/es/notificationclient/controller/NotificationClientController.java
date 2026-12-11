package pt.uportalegre.estgd.ei.es.notificationclient.controller;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;

import pt.uportalegre.estgd.ei.es.notificationclient.service.NotificationApiClient;

import java.util.Map;

@Controller
public class NotificationClientController {

    private final NotificationApiClient notificationApiClient;

    public NotificationClientController(
            NotificationApiClient notificationApiClient) {

        this.notificationApiClient = notificationApiClient;
    }

    @GetMapping("/")
    public String home() {
        return "redirect:/notifications";
    }

    @GetMapping("/notifications/new")
    public String showForm(Model model) {

        model.addAttribute(
                "priorities",
                new String[]{"HIGH", "NORMAL", "LOW"}
        );

        return "notification-form";
    }

    @PostMapping("/notifications")
    public String createNotification(
            @RequestParam String content,

            @RequestParam(defaultValue = "NORMAL")
            String priority,

            @RequestParam(defaultValue = "false")
            boolean sendEmail,

            @RequestParam(defaultValue = "false")
            boolean sendDiscord,

            @RequestParam(defaultValue = "")
            String discordTitle,

            @RequestParam(defaultValue = "")
            String subject,

            @RequestParam(defaultValue = "")
            String to,

            @RequestParam(defaultValue = "")
            String cc,

            @RequestParam(defaultValue = "")
            String bcc,

            Model model) {

        try {
            Map<String, Object> result =
                    notificationApiClient.createNotification(
                            content,
                            priority,
                            sendEmail,
                            sendDiscord,
                            discordTitle,
                            subject,
                            to,
                            cc,
                            bcc
                    );

            if (result == null ||
                    !(result.get("notificationId") instanceof Number id)) {

                throw new IllegalStateException(
                        "The server did not return a notification ID."
                );
            }

            return "redirect:/notifications/" + id.longValue();

        } catch (HttpClientErrorException exception) {

            model.addAttribute(
                    "error",
                    "The service rejected the request (HTTP "
                            + exception.getStatusCode().value()
                            + "): "
                            + exception.getResponseBodyAsString()
            );

        } catch (RestClientException | IllegalStateException exception) {

            model.addAttribute(
                    "error",
                    "We were unable to contact the service: "
                            + exception.getMessage()
            );
        }

        model.addAttribute(
                "priorities",
                new String[]{"HIGH", "NORMAL", "LOW"}
        );

        return "notification-form";
    }

    @GetMapping("/notifications/{id}")
    public String viewNotification(
            @PathVariable Long id,
            Model model) {

        try {
            Map<String, Object> notification =
                    notificationApiClient.getNotification(id);

            model.addAttribute("notification", notification);

        } catch (RestClientException exception) {

            model.addAttribute(
                    "error",
                    "Unable to view notification: "
                            + exception.getMessage()
            );
        }

        return "notification-details";
    }


    @GetMapping("/notifications")
    public String listNotifications(Model model) {

        try {
            model.addAttribute(
                    "notifications",
                    notificationApiClient.getNotifications()
            );

        } catch (RestClientException exception) {
            model.addAttribute(
                    "error",
                    "Unable to view notifications: "
                            + exception.getMessage()
            );
        }

        return "notifications";
    }

}
