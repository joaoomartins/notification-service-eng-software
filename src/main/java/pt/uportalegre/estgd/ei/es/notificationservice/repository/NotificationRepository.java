package pt.uportalegre.estgd.ei.es.notificationservice.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import pt.uportalegre.estgd.ei.es.notificationservice.model.Notification;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    Page<Notification> findBySourceApplication(String sourceApplication, Pageable pageable);
}
