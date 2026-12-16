package pt.uportalegre.estgd.ei.es.notificationservice.security;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
public class ApplicationIdentity {
    public String getApplicationId() {
        return SecurityContextHolder.getContext().getAuthentication().getName();
    }
}
