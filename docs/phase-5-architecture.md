# Phase 5 - Security and Authentication

## 1. Summary

Only authorized applications can use the API. Applications get a signed access token (JWT) from an external identity system (Keycloak) with the OAuth2 *client credentials* flow and send it as `Authorization: Bearer <token>`. Spring Security validates the token, takes the application's name from it and checks its permission (scope) before the controller runs. The API controller only asks "which application is calling?" through a one-method interface, `CurrentApplication`. The service stores no passwords or secrets.

## 2. Architectural changes (Phase 4 to Phase 5)

| Area | Phase 4 | Phase 5 |
|------|---------|---------|
| Who can call the API | Anyone | Applications with a valid token from Keycloak |
| Identity of the caller | `X-Application-Id` header, declared by the caller (anyone could use any name) | `azp` claim of the token (client id in Keycloak); the header was removed |
| Permissions | None | Scopes `notifications.send` and `notifications.read` |
| New code | - | `SecurityConfig`, `CurrentApplication`, `SecurityContextCurrentApplication` |
| Client application | Sends `X-Application-Id` | Gets a token from Keycloak (client id + secret) and sends it on every call |
| Infrastructure | MySQL | MySQL and Keycloak (`docker-compose.yml`, `identity/notifications-realm.json`) |

Unchanged: the database, `NotificationService`, the processing core, the senders (email, Discord), the bounce detection, the monitor and the web interface. The rule "an application only sees its own notifications" from Phase 4 is kept; it now compares with the authenticated name instead of a header.

## 3. Components

```mermaid
flowchart LR
    App1[notification-client<br/>as billing-app] -- 1. client id + secret --> KC[Keycloak<br/>identity system]
    App2[notification-client<br/>as auth-app] -- 1. client id + secret --> KC
    KC -- 2. JWT --> App1
    KC -- 2. JWT --> App2
    App1 -- 3. Bearer token --> F
    App2 -- 3. Bearer token --> F
    subgraph Notification Service
        F[Security filter chain<br/>SecurityConfig] --> API[ApiNotificationController]
        F -. public keys .-> KC
        API --> CA[[CurrentApplication]]
        CA --> SC[SecurityContextCurrentApplication]
        API --> NS[NotificationService]
        Browser --> NC[NotificationController] --> NS
        NS --> DB[(MySQL)]
    end
```

```mermaid
classDiagram
    class SecurityConfig {
        apiSecurity(http) token + scope per endpoint
        webSecurity(http) unchanged
        jwtAuthenticationConverter() name = azp
    }
    class CurrentApplication {
        <<interface>>
        name() String
    }
    class SecurityContextCurrentApplication {
        name() String
    }
    class ApiNotificationController {
        createNotification(request)
        getNotification(id)
        getDeliveries(id)
        getNotifications()
    }
    class NotificationService
    CurrentApplication <|.. SecurityContextCurrentApplication
    ApiNotificationController --> CurrentApplication
    ApiNotificationController --> NotificationService
```

## 4. Authentication and authorization model

| Application | Permissions (scopes) |
|-------------|----------------------|
| `billing-app` | `notifications.send` |
| `auth-app` | `notifications.send`, `notifications.read` |

| Operation | Required permission |
|-----------|---------------------|
| `POST /api/v1/notifications` | `notifications.send` |
| `GET /api/v1/notifications`, `/{id}`, `/{id}/deliveries` | `notifications.read` |
| anything else under `/api/**` | denied |

Applications and their scopes are configured in Keycloak (`identity/notifications-realm.json`, imported when the container starts). Changing them needs no change in the service.

## 5. Justification of the decisions

**Mechanism.** OAuth2 client credentials is the standard way for an application to authenticate to another. Keycloak keeps the secrets, so the service manages no passwords and stores no credentials. JWTs are signed, so the service verifies them itself without calling Keycloak on every request. Spring Security supports this with configuration only (`spring.security.oauth2.resourceserver.jwt.*`).

**Where authentication takes place.** In the `/api/**` security filter chain, before any controller. Spring checks the signature (Keycloak's public key), the expiry and the issuer.

**Where authorization takes place.** In the same chain, in one place: one scope per endpoint in `SecurityConfig`. The controller and the services have no permission checks. Seeing only one's own notifications is a data rule and stays in the controller (`validateNotificationOrigin`).

**How the identity reaches the components.** Spring keeps the authenticated application in the security context of the request. Its name is the `azp` claim (the client id). `ApiNotificationController` gets it through `CurrentApplication.name()` and passes it to `NotificationService` as the source application, as in Phase 4. No method receives a token or header.

**How coupling is avoided.** The application code depends only on `CurrentApplication`, an interface with one method and no Spring Security imports. Everything specific to tokens is in the `security` package and in `application.properties`. Another identity provider changes only properties; another mechanism changes only the `security` package.

**Missing or invalid credentials.** Rejected by the filter chain with `401 Unauthorized` and `WWW-Authenticate: Bearer`: no token, malformed, wrong signature, expired or another issuer. A wrong client secret never reaches the service: Keycloak does not issue the token.

**Authorization errors.** A valid token without the required scope gets `403 Forbidden`. The controller is never called. A notification of another application gets `404`, as in Phase 4.

**Identity system unavailable.** Tokens are validated locally. The service only needs Keycloak to download its public keys, which Spring keeps in memory after the first request and downloads again only when a token signed with an unknown key arrives. While Keycloak is down:
- tokens already issued keep working until they expire (5 minutes);
- applications cannot get new tokens, so after that they receive `401`;
- accepted notifications keep being processed, and the web interface is not affected;
- if the service starts while Keycloak is down, it has no keys and rejects API requests until Keycloak is back.

A longer token lifespan would extend the first guarantee, at the cost of a stolen token staying valid for longer.

**Web interface.** It is an internal operator tool and stays as in Phase 4 (Spring Security now adds CSRF protection to its forms). Protecting it would use the same Keycloak with a login page; it is out of the scope of this phase.

## 6. Tests

`TestTokens` plays the identity system in the tests: it signs real JWTs with a test RSA key, and the service trusts that key. No Keycloak is needed.

| Scenario | Test (`SecurityScenariosTest`) |
|----------|-------------------------------|
| Without authentication | `requestWithoutAuthentication_ShouldReturnUnauthorized` |
| Valid authentication | `requestWithValidAuthentication_ShouldBeAccepted` |
| Invalid credentials | `requestWithInvalidCredentials_ShouldReturnUnauthorized` (token signed by an unknown key) |
| Without permission | `applicationWithoutPermission_ShouldBeForbidden` |
| With permission | `applicationWithPermission_ShouldBeAllowed` |
| Simultaneous use, different permissions | `simultaneousUseByApplicationsWithDifferentPermissions_ShouldKeepThemApart` |

Run with `./mvnw test`.

## 7. Demonstration

1. `docker compose up -d` (MySQL and Keycloak; admin console at http://localhost:8180, admin/admin).
2. Start the service (`./mvnw spring-boot:run`).
3. Start two instances of `notification-client` with different credentials (from the `notification-client` folder):
   ```bash
   CLIENT_PORT=8081 CLIENT_ID=auth-app    CLIENT_SECRET=auth-app-dev-secret    ./mvnw spring-boot:run
   CLIENT_PORT=8082 CLIENT_ID=billing-app CLIENT_SECRET=billing-app-dev-secret ./mvnw spring-boot:run
   ```
   (on Windows PowerShell set them first, for example `$env:CLIENT_ID="auth-app"`).
4. In `auth-app` (port 8081) create a notification and open it: it works.
5. In `billing-app` (port 8082) create a notification: accepted. Opening it or the list shows the error `403`: it may send, not read.
6. A request without a token: `curl -i -X POST http://localhost:8080/api/v1/notifications` returns `401`.
7. Outage: stop Keycloak (`docker stop notification-keycloak`); requests keep working until the client's token expires, then fail because no new token can be obtained.

## 8. Simplifications and cost of changing them

| Simplification | Cost of changing it later |
|----------------|---------------------------|
| The web interface is not protected. | Medium: a Keycloak client for people and `oauth2Login` in the web chain. |
| 401 and 403 use Spring's default answer (no JSON body). | Low: an entry point and access-denied handler that write JSON. |
| A revoked application keeps access until its token expires (5 minutes). | Medium: shorter tokens or token introspection. |
| Client secrets in `identity/notifications-realm.json` are demo values. | Low: create the clients in Keycloak and do not commit secrets. |
