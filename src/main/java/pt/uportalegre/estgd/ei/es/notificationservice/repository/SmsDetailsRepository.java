package pt.uportalegre.estgd.ei.es.notificationservice.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import pt.uportalegre.estgd.ei.es.notificationservice.model.SmsDetails;

import java.util.Optional;

public interface SmsDetailsRepository extends JpaRepository<SmsDetails, Long> {
    Optional<SmsDetails> findByDeliveryId(Long deliveryId);
}