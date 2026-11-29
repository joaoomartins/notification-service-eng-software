package pt.uportalegre.estgd.ei.es.notificationservice.service;

public class NotificationNotFoundException extends IllegalArgumentException {

    public NotificationNotFoundException(String message) {
        super(message);
    }
}
