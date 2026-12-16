package pt.uportalegre.estgd.ei.es.notificationclient.controller;

import org.springframework.stereotype.Controller;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;

import pt.uportalegre.estgd.ei.es.notificationclient.service.NotificationApiClient;

import java.util.Map;

@Controller
public class NotificationClientController {

    private final NotificationApiClient notificationApiClient;
    private final boolean canCreate;

    public NotificationClientController(
            NotificationApiClient notificationApiClient,
            @Value("${notification.client.can-create}") boolean canCreate) {

        this.notificationApiClient = notificationApiClient;
        this.canCreate = canCreate;
    }

    @GetMapping("/")
    public String home() {
        return canCreate ? "redirect:/notifications/new" : "redirect:/notifications";
    }

    @GetMapping("/notifications/new")
    public String showForm(Model model) {
        if (!canCreate) throw new ResponseStatusException(HttpStatus.FORBIDDEN);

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

            Model model, RedirectAttributes redirectAttributes) {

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

            redirectAttributes.addFlashAttribute("success",
                    "Notification created successfully. ID: " + id.longValue());
            return "redirect:/notifications/new";

        } catch (HttpClientErrorException exception) {
            if (isSecurityError(exception)) throw exception;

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
            if (exception instanceof HttpClientErrorException httpError && isSecurityError(httpError)) throw httpError;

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
            if (exception instanceof HttpClientErrorException httpError && isSecurityError(httpError)) throw httpError;
            model.addAttribute(
                    "error",
                    "Unable to view notifications: "
                            + exception.getMessage()
            );
        }

        return "notifications";
    }

    private boolean isSecurityError(HttpClientErrorException exception) {
        return exception.getStatusCode().value() == 401
                || exception.getStatusCode().value() == 403;
    }

    @ExceptionHandler(HttpClientErrorException.class)
    public ModelAndView apiSecurityError(HttpClientErrorException exception) {
        return securityError(exception.getStatusCode().value());
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ModelAndView localSecurityError(ResponseStatusException exception) {
        return securityError(exception.getStatusCode().value());
    }

    private ModelAndView securityError(int status) {
        ModelAndView view = new ModelAndView("access-denied");
        view.setStatus(HttpStatus.valueOf(status));
        view.addObject("status", status);
        return view;
    }
}
