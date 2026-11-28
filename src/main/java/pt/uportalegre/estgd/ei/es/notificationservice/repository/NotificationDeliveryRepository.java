package pt.uportalegre.estgd.ei.es.notificationservice.repository;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import pt.uportalegre.estgd.ei.es.notificationservice.model.NotificationDelivery;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationPriority;
import pt.uportalegre.estgd.ei.es.notificationservice.model.enums.NotificationStatus;

import java.time.LocalDateTime;
import java.util.List;

public interface NotificationDeliveryRepository extends JpaRepository<NotificationDelivery, Long> {
    List<NotificationDelivery> findByNotificationId(Long notification);

    @Query("""
            SELECT d.id
            FROM NotificationDelivery d
            JOIN d.notification n
            WHERE d.status = :status
              AND d.attemptCount < d.maxAttempts
              AND n.priority = :priority
            ORDER BY n.createdAt ASC, d.id ASC
            """)
    List<Long> findNextIdsByPriority(@Param("status") NotificationStatus status,
                                     @Param("priority") NotificationPriority priority,
                                     Pageable pageable);

    @Query("""
            SELECT d.id
            FROM NotificationDelivery d
            JOIN d.notification n
            WHERE d.status = :status
              AND d.attemptCount < d.maxAttempts
              AND n.createdAt <= :agingCutoff
            ORDER BY n.createdAt ASC, d.id ASC
            """)
    List<Long> findAgedIds(@Param("status") NotificationStatus status,
                           @Param("agingCutoff") LocalDateTime agingCutoff,
                           Pageable pageable);

    List<NotificationDelivery> findByStatusAndStartedAtBefore(NotificationStatus status, LocalDateTime startedAt);

    long countByStatus(NotificationStatus status);

    long countByStatusAndNotificationPriority(NotificationStatus status, NotificationPriority priority);

    List<NotificationDelivery> findByStatusOrderByStartedAtAsc(NotificationStatus status);

    List<NotificationDelivery> findTop10ByStatusOrderBySentAtDesc(NotificationStatus status);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE NotificationDelivery d
            SET d.status = :processing,
                d.processorId = :processorId,
                d.startedAt = :startedAt,
                d.attemptCount = d.attemptCount + 1
            WHERE d.id = :id
              AND d.status = :pending
              AND d.attemptCount < d.maxAttempts
            """)
    int claim(@Param("id") Long id,
              @Param("pending") NotificationStatus pending,
              @Param("processing") NotificationStatus processing,
              @Param("processorId") String processorId,
              @Param("startedAt") LocalDateTime startedAt);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE NotificationDelivery d
            SET d.status = :newStatus,
                d.sentAt = :sentAt,
                d.processorId = null,
                d.startedAt = null
            WHERE d.id = :id
              AND d.status = :processing
              AND d.processorId = :processorId
            """)
    int finish(@Param("id") Long id,
               @Param("processorId") String processorId,
               @Param("processing") NotificationStatus processing,
               @Param("newStatus") NotificationStatus newStatus,
               @Param("sentAt") LocalDateTime sentAt);
}
