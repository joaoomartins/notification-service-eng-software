package pt.uportalegre.estgd.ei.es.notificationservice;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.time.Instant;
import java.util.Date;

// Plays the role of the identity system in the tests: it signs real JWTs with a test key,
// and the service validates them with the matching public key. No Keycloak is needed.
public final class TestTokens {

    public static final String ISSUER = "http://identity.test/realms/notifications";
    public static final String SEND = "notifications.send";
    public static final String READ = "notifications.read";

    private static final RSAKey IDENTITY_KEY = generateKey("identity-key");
    private static final RSAKey UNKNOWN_KEY = generateKey("unknown-key");

    private TestTokens() {
    }

    public static String bearer(String application, String... scopes) {
        return "Bearer " + sign(IDENTITY_KEY, application, scopes);
    }

    public static String bearerSignedWithUnknownKey(String application, String... scopes) {
        return "Bearer " + sign(UNKNOWN_KEY, application, scopes);
    }

    private static String sign(RSAKey key, String application, String... scopes) {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject("service-account-" + application)
                .claim("azp", application)
                .claim("scope", String.join(" ", scopes))
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(300)))
                .build();

        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (JOSEException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static RSAKey generateKey(String keyId) {
        try {
            return new RSAKeyGenerator(2048).keyID(keyId).generate();
        } catch (JOSEException exception) {
            throw new IllegalStateException(exception);
        }
    }

    // Replaces the decoder that Spring would build from the properties with one that trusts the test key.
    @TestConfiguration
    public static class DecoderConfig {

        @Bean
        @Primary
        public JwtDecoder testJwtDecoder() throws JOSEException {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(IDENTITY_KEY.toRSAPublicKey()).build();
            decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(ISSUER));
            return decoder;
        }
    }
}
