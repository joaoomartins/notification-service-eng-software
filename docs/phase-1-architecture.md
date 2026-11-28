# Phase 1 - Notification Service (email)

## 1. Summary

A web application (Spring Boot, MVC with Thymeleaf) where a user creates a notification with a subject, a content and one or more recipients (TO, CC, BCC), asks for it to be sent by email, and later lists or opens the notifications. The design keeps the message, the way it is delivered and the email-specific data in separate classes, because in the next phases email will be only one delivery mechanism among others.

This document describes the part of the current solution that answers Phase 1. Later phases add to it; they do not replace it.

## 2. Requirements coverage

| Requirement (Phase 1) | Where | Test |
|-----------------------|-------|------|
| Create a notification | `NotificationController` (`POST /notifications`), `NotificationService.createEmailNotification` | `DeliveryScenariosTest.createEmailNotification_WithValidRecipients_Success` |
| One or several recipients | `EmailDetails.recipients` (`EmailRecipient`: address + TO/CC/BCC) | same |
| At least one recipient required | `NotificationService.createEmailNotification` | `createEmailNotification_WithoutToRecipient_ShouldThrowException` |
| Subject and content | `EmailDetails.subject`, `Notification.content` | same |
| Request the sending | Submitting the form stores the notification and its delivery as `PENDING` (see 5.4) | Phase 2 tests |
| List notifications | `GET /notifications` (paginated), `NotificationService.findNotificationPage` | - |
| Open one notification | `GET /notifications/{id}`, `NotificationService.findNotificationDetailsById` | `findNotificationDetailsById_*` |
| Several recipients are one notification | One `Notification`, one `NotificationDelivery`, one `EmailDetails` with a list of recipients | `createEmailNotification_WithValidRecipients_Success` |
| MVC with Thymeleaf | `controller` + `templates/*.html` | - |
| Send through Google SMTP | `EmailNotificationSender` (`JavaMailSender`, credentials in environment variables) | - |

## 3. Components

```mermaid
flowchart LR
    Browser --> Controller[NotificationController]
    Controller --> Service[NotificationService]
    Service --> Repos[Repositories - Spring Data JPA]
    Repos --> DB[(MySQL)]
    Service -.-> Sender[[NotificationSender]]
    Sender --> Email[EmailNotificationSender]
    Email --> SMTP[Google SMTP]
```

| Component | Responsibility |
|-----------|----------------|
| `NotificationController` | HTTP and views only. Receives form data, calls the service, returns a view name. Works with DTOs, never with entities. |
| `NotificationService` | Use cases: create a notification (validates recipients), read notifications. Converts entities to DTOs. |
| Repositories | The only code that talks to the database (DAO through Spring Data JPA, ORM through Hibernate). |
| `NotificationSender` | Contract of a delivery mechanism: `send(delivery)` and `supports(type)`. |
| `EmailNotificationSender` | Builds and sends the email with `JavaMailSender`. |

In Phase 1 the service called the sender when the notification was submitted. From Phase 2 on, that call is made by `DeliveryProcessor` (see `phase-2-architecture.md`).

## 4. Class diagram

```mermaid
classDiagram
    class Notification {
        Long id
        String content
        LocalDateTime createdAt
    }
    class NotificationDelivery {
        Long id
        NotificationType type
        NotificationStatus status
    }
    class EmailDetails {
        Long id
        String subject
    }
    class EmailRecipient {
        String emailAddress
        EmailRecipientType recipientType
    }
    class NotificationSender {
        <<interface>>
        send(NotificationDelivery)
        supports(NotificationType) boolean
    }
    class EmailNotificationSender
    class NotificationService
    class NotificationController

    Notification "1" <-- "1..*" NotificationDelivery : notification
    NotificationDelivery "1" <-- "0..1" EmailDetails : delivery
    EmailDetails "1" *-- "1..*" EmailRecipient
    NotificationSender <|.. EmailNotificationSender
    NotificationController --> NotificationService
    NotificationService --> Notification
    NotificationService --> NotificationDelivery
    NotificationService --> EmailDetails
```

## 5. Justification of the decisions

### 5.1 Layers and MVC

The application has three layers: controller, service, repository. Each layer only calls the one below it. This gives high cohesion (each class has one reason to change) and low coupling (the controller does not know about JPA, the repository does not know about HTTP). The views are produced by Thymeleaf; the controller picks a view and fills a model, as in MVC.

### 5.2 Notification, delivery and email details

A notification is the message itself: its content. How it reaches the recipient is a separate concern, so it lives in `NotificationDelivery` (the mechanism and, later, its state). What only an email needs (subject, TO/CC/BCC addresses) lives in `EmailDetails`, which points to the delivery.

Alternatives considered:

| Alternative | Why not |
|-------------|---------|
| Subject and recipients inside `Notification` | An SMS has no subject or CC; every new mechanism would add fields that most notifications do not use. |
| One notification per recipient | The statement says a notification is a single unit of processing, even with several recipients. Several addresses go in the TO, CC and BCC fields of one email. |
| One class with a `type` and a map of attributes | Loses type safety and validation; hard to read and to test. |

The details class points to the delivery, not the other way round, so a delivery does not need to know which kinds of details exist. A new mechanism adds a class; `NotificationDelivery` does not change.

### 5.3 `NotificationSender` (strategy, resolved by Spring)

Each mechanism implements `NotificationSender`. Spring injects all of them as a list and the caller picks the one where `supports(type)` is true. Nobody instantiates a sender directly (inversion of control). Adding SMS is a new class; the code that uses senders is not edited (open-closed principle). With the `simulation` profile, `SimulatedEmailSender` replaces the real one without any change to the callers.

### 5.4 When the email is sent

Phase 1 sent the email as part of the submission. This was the simplest option and the statement asks for it ("after submission the system sends the email and registers the notification"). Its limits (the user waits, a failure can lose the request) are exactly what Phase 2 addresses.

### 5.5 Data transfer objects

The views receive `NotificationListItem`, `NotificationDetailsDto` and `EmailDetailsDto`. Each one exists for a reason: the list shows the subject (which lives in another entity), the details page joins data from several entities, and entities must not reach the view (lazy loading, accidental changes). They are not copies of the entities.

## 6. Simplifications and cost of changing them

| Simplification | Cost of changing it later |
|----------------|---------------------------|
| Only `EMAIL` exists in `NotificationType`; only `EmailDetails` exists as details. | Low: one enum value, one details entity, one sender. No change in `Notification`, services or controllers. |
| One delivery per notification today, although the model allows several (`1..*`). | None for the model. The service that creates deliveries is the only place to change. |
| No REST API (not required). | Low: new controllers calling the same service and DTOs. |
| No `sourceApplication` or user on the notification (Phase 4 and 5). | One column and one parameter in `createEmailNotification`. Not added to avoid unused code. |
| Recipients are kept as embedded values inside `EmailDetails`. | If recipients ever need their own identity or status, they become an entity: medium cost, limited to `EmailDetails`. |

## 7. Tests

`DeliveryScenariosTest` covers creating a notification with valid recipients, rejecting one without a TO recipient, and reading a notification (found and not found). Mockito replaces the repositories; no database or SMTP server is needed.
