# Phase 2 - Delivery Control

## 1. Summary

Asking for a notification to be sent and actually sending it are now two different operations. Submitting stores the notification and its delivery as `PENDING` and returns at once. A background component later takes `PENDING` deliveries, sends them, and stores the result of every attempt. If sending fails and attempts remain, the delivery goes back to `PENDING`; when the attempts are used up it becomes `FAILED`. The notification is stored before anything is sent, so a failure never loses it.

This document describes the part of the current solution that answers Phase 2, on top of `phase-1-architecture.md`. Phase 3 reuses all of it (see `phase-3-architecture.md`).

## 2. Architectural changes (Phase 1 to Phase 2)

| Area | Phase 1 | Phase 2 |
|------|---------|---------|
| Sending | During the submission | Later, by a background component |
| State | Not tracked | `status` on the delivery: `PENDING`, `SENT`, `FAILED` |
| Attempts | Not recorded | `DeliveryAttempt` for every try (number, time, result, error) |
| Attempt limit | None | `maxAttempts` on the delivery (`notifications.delivery.max-attempts`, default 3) |
| Failure testing | Not possible | `simulation` profile and `/simulation` page |
| History | None | Shown in the notification details page |

Unchanged: the domain model of Phase 1 (notification, delivery, email details), `NotificationSender` and the layers.

## 3. Requirements coverage

| Requirement (Phase 2) | Where | Test |
|-----------------------|-------|------|
| Know the current state of each notification | `NotificationDelivery.status`; details page and `/deliveries/{id}/processing-details` | - |
| Pending, sent and failed | `NotificationStatus` | `DeliveryScenariosTest.send_*` |
| Record every attempt | `DeliveryAttempt`, `DeliveryAttemptRepository` | `send_WhenFailsTwiceThenSucceeds_ShouldRecordEveryAttempt` |
| Retry after a temporary failure | A failed delivery returns to `PENDING` while attempts remain | `send_WhenSenderFailsAndAttemptsRemain_ShouldKeepPending` |
| Limit the number of attempts | `attemptCount < maxAttempts` is part of the claim condition | `send_WhenSenderFailsOnLastAttempt_ShouldMarkAsFailed`, `send_WhenAttemptsAreExhausted_ShouldNotSendAgain` |
| A failure must not lose the notification | The notification is stored before sending; a failure only changes the state | all `send_*` tests |
| Consult the processing history | `DeliveryDetailsDto` and `DeliveryAttemptDto` | - |
| The user does not wait | `POST /notifications` returns after storing; `BackgroundWorker` sends | `BackgroundWorkerTest.processPendingDeliveries_ShouldReturnWithoutWaitingForTheProcessing` |
| Simulate failures | `SimulatedEmailSender` (`simulation` profile), `SimulationController` | used by all scenario tests |
| Scenarios: success; failure then success; several failures; maximum attempts | See the tests column above | `send_WhenSuccess_ShouldMarkAsSentAndSuccessAttempt`, `send_WhenFailsTwiceThenSucceeds_*`, `send_WhenSenderFailsAndAttemptsRemain_*`, `send_WhenSenderFailsOnLastAttempt_*` |

The scenario tests run against `DeliveryProcessor`, which today holds the processing logic that was first written in the service.

## 4. Components

```mermaid
flowchart LR
    Browser --> Controller[NotificationController]
    Controller --> Service[NotificationService]
    Service --> Repos[Repositories]
    Worker[BackgroundWorker] --> Processor[DeliveryProcessor]
    Processor --> Repos
    Processor -.-> Sender[[NotificationSender]]
    Sender --> Email[EmailNotificationSender]
    Sender --> Sim[SimulatedEmailSender]
    Repos --> DB[(MySQL)]
```

| Component | Responsibility |
|-----------|----------------|
| `NotificationService` | Creates the notification and its `PENDING` delivery. Never sends. |
| `BackgroundWorker` | Decides when processing runs (a scheduled tick). |
| `DeliveryProcessor` | Takes a delivery, calls the sender, records the attempt and the new state. |
| `NotificationSender` | Does the delivery. A failure is an exception. |
| Repositories | Persist the state and the attempts. |

## 5. Class diagram

```mermaid
classDiagram
    class NotificationDelivery {
        NotificationType type
        NotificationStatus status
        int attemptCount
        int maxAttempts
        LocalDateTime sentAt
    }
    class DeliveryAttempt {
        int attemptNumber
        LocalDateTime attemptedAt
        DeliveryAttemptResult result
        String errorMessage
    }
    class NotificationStatus {
        <<enumeration>>
        PENDING
        SENT
        FAILED
    }
    class DeliveryProcessor
    class BackgroundWorker
    class NotificationSender {
        <<interface>>
    }
    class SimulatedEmailSender

    NotificationDelivery "1" <-- "0..*" DeliveryAttempt : delivery
    NotificationDelivery --> NotificationStatus
    BackgroundWorker --> DeliveryProcessor
    DeliveryProcessor --> NotificationDelivery
    DeliveryProcessor --> DeliveryAttempt
    DeliveryProcessor --> NotificationSender
    NotificationSender <|.. SimulatedEmailSender
```

`PROCESSING` and the processor fields are added in Phase 3.

## 6. Justification of the decisions

### 6.1 Where and how the state is kept

On the delivery, in the database (`NotificationDelivery.status`, `attemptCount`, `maxAttempts`). The state belongs to the delivery, not to the notification, because the notification is the message and one message can have several deliveries with different results. The database survives a restart; memory does not.

### 6.2 How the processing is triggered

By a scheduled tick (`BackgroundWorker`) that looks for `PENDING` deliveries. The request that created the notification is already finished, so the user never waits.

### 6.3 How failures are handled

The sender throws an exception when it fails. The processor catches it, stores a `DeliveryAttempt` with the error message, and chooses the next state: `PENDING` if attempts remain, `FAILED` if not. The exception never reaches the user and never stops the other deliveries.

### 6.4 How retries are done

A failed delivery returns to `PENDING`, so the same code that sends the first attempt sends the next one. The limit is checked in one place (`attemptCount < maxAttempts`). There is no waiting time between attempts yet (see section 7).

### 6.5 How the notification is not lost

The notification and its delivery are saved before the first attempt. Sending only changes the state and adds attempts. If the application stops in the middle, the row is still there; Phase 3 adds recovery for rows left in `PROCESSING`.

### 6.6 How responsibilities are separated

| Question | Component |
|----------|-----------|
| What must be sent? | `NotificationService` (creates it) |
| When is it processed? | `BackgroundWorker` |
| How is a delivery processed and recorded? | `DeliveryProcessor` |
| How is a message delivered? | `NotificationSender` |
| Where is the state kept? | Repositories |

### 6.7 Alternatives considered

| Alternative | Why not |
|-------------|---------|
| `@Async` or an in-memory queue | Pending work is lost when the application stops, which breaks "the notification must not disappear". |
| `@Retryable` around the send | Retries inside one call; the user or the thread waits, and nothing is stored between attempts. |
| A message broker (RabbitMQ, Kafka) | Correct for large volumes, but it adds a new system to run and explain. The database already gives durability. See `phase-3-architecture.md`, 5.7 for the path to it. |

## 7. Simplifications and cost of changing them

| Simplification | Cost of changing it later |
|----------------|---------------------------|
| A failed delivery is retried at the next tick, with no waiting time. | Low: one `nextAttemptAt` column and one extra condition in the candidate query. |
| Any exception counts as a failed attempt; there is no distinction between temporary and permanent errors. | Low to medium: the sender would throw different exception types and the processor would map them to `FAILED` or `PENDING`. |
| No check of the provider for a message that may already have been sent (the statement mentions the Gmail `messageId`). | Medium: store the `messageId` on the delivery and ask the provider before retrying. Today a send that succeeded but was not recorded can be repeated (at-least-once). |
| Status is a single enum on the delivery. | Low while the states stay few. |

## 8. Failure simulation and demonstration

Run with the `simulation` profile (no real email is sent). On `/simulation` choose how many consecutive failures to produce, or make every send fail, and optionally add a delay per send.

1. Create a notification with 0 failures: it becomes `SENT` after one successful attempt.
2. Set 2 failures and create another: attempts 1 and 2 fail, attempt 3 succeeds (history shows `FAILURE`, `FAILURE`, `SUCCESS`).
3. Set "always fail" and create another: three failures, then `FAILED`. It is not sent again.

The same cases are automated in `DeliveryScenariosTest`.
