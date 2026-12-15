package pt.uportalegre.estgd.ei.es.notificationservice.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import pt.uportalegre.estgd.ei.es.notificationservice.service.CurrentApplication;

// The name of the authenticated application, taken from the security context of the current request.
// The JWT converter in SecurityConfig makes this name the "azp" claim (the client id in the identity system).
@Component
public class SecurityContextCurrentApplication implements CurrentApplication {

    @Override
    public String name() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        if (authentication == null || !authentication.isAuthenticated()) {
            throw new IllegalStateException("No authenticated application in this request.");
        }

        return authentication.getName();
    }
}
