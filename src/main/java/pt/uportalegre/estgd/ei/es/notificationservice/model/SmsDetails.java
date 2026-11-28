package pt.uportalegre.estgd.ei.es.notificationservice.model;

import jakarta.persistence.*;

@Entity
@Table(name = "sms_details")

public class SmsDetails {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private  Long id;

    @OneToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "delivery_id", nullable = false, unique = true)
    private NotificationDelivery delivery;

    @Column(nullable = false)
    private String phoneNumber;

    protected SmsDetails() {
    }

    public SmsDetails(NotificationDelivery delivery, String phoneNumber) {
        this.delivery = delivery;
        this.phoneNumber = phoneNumber;
    }

    public Long getId(){
        return id;
    }

    public NotificationDelivery getDelivery(){
        return delivery;
    }

    public String getPhoneNumber(){
        return  phoneNumber;
    }
}
