package pt.uportalegre.estgd.ei.es.notificationservice.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;

// All security decisions are here. Controllers and services contain no security code.
// The token is validated by Spring with the identity system's public keys (see application.properties).
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private static final String API = "/api/v1/notifications";

    // External applications: a Bearer token (JWT) on every request, and one permission (scope) per operation.
    @Bean
    @Order(1)
    public SecurityFilterChain apiSecurity(HttpSecurity http) throws Exception {
        http.securityMatcher("/api/**")
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, API).hasAuthority("SCOPE_notifications.send")
                        .requestMatchers(HttpMethod.GET, API, API + "/**").hasAuthority("SCOPE_notifications.read")
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth -> oauth.jwt(Customizer.withDefaults()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.disable()); // no cookies or sessions on the API

        return http.build();
    }

    // Web interface: unchanged (internal operator tool).
    @Bean
    @Order(2)
    public SecurityFilterChain webSecurity(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(auth -> auth.anyRequest().permitAll());

        return http.build();
    }

    // The application's name is the client id in the token ("azp").
    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setPrincipalClaimName("azp");

        return converter;
    }
}
