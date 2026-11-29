package pt.uportalegre.estgd.ei.es.notificationservice.controller;

import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import pt.uportalegre.estgd.ei.es.notificationservice.dto.DeliveryDetailsDto;
import pt.uportalegre.estgd.ei.es.notificationservice.dto.NotificationRequest;
import pt.uportalegre.estgd.ei.es.notificationservice.dto.NotificationStatusDto;
import pt.uportalegre.estgd.ei.es.notificationservice.service.NotificationService;

import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationApiController {

    private final NotificationService notificationService;

    public NotificationApiController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @PostMapping
    public ResponseEntity<NotificationStatusDto> create(@Valid @RequestBody NotificationRequest request) {
        Long notificationId = notificationService.createNotification(request);

        return ResponseEntity
                .created(URI.create("/api/v1/notifications/" + notificationId))
                .body(notificationService.findNotificationStatus(notificationId));
    }

    @GetMapping("/{id}")
    public NotificationStatusDto getStatus(@PathVariable Long id) {
        return notificationService.findNotificationStatus(id);
    }

    @GetMapping("/{id}/result")
    public DeliveryDetailsDto getResult(@PathVariable Long id) {
        return notificationService.findProcessingResult(id);
    }

    @GetMapping
    public List<NotificationStatusDto> listBySourceApplication(
            @RequestParam String sourceApplication,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {

        return notificationService.findStatusesBySourceApplication(sourceApplication, page, size);
    }
}
