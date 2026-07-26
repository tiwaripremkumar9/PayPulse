Great question to ask at this stage. Before listing them, you need to understand one important thing — in a Spring Boot project, not all POJOs are the same. There are four distinct types, each serving a different purpose:- **Entity** — a Java class that directly maps to a database table. Annotated with `@Entity`. Hibernate reads and writes it to Postgres.
- **DTO (Data Transfer Object)** — what travels over HTTP as request bodies and responses. Your REST controller receives a `PaymentRequest` DTO, not the `Payment` entity — you never expose your DB structure directly to the outside world.
- **Event** — what travels over Kafka between services. A `PaymentInitiatedEvent` is serialized to JSON, published to a Kafka topic, and consumed by Fraud Service. Completely separate from the HTTP DTOs.
- **Enum** — fixed set of values representing states. `PaymentStatus.SUCCESS`, `AccountStatus.ACTIVE` etc. Used inside Entities, DTOs, and Events.

---

Now here are all the POJOs per service:

---

**User Service**

| Type | Class Name | Purpose |
|---|---|---|
| Entity | `User` | Maps to `users` table |
| Entity | `Device` | Maps to `devices` table — tracks user devices |
| Entity | `KycDetails` | Maps to `kyc_details` table |
| Entity | `AuditLog` | Maps to `user_audit_logs` table |
| DTO | `RegisterRequest` | Incoming registration payload |
| DTO | `LoginRequest` | Mobile + password |
| DTO | `LoginResponse` | Returns access + refresh token |
| DTO | `OtpVerifyRequest` | Mobile + OTP code |
| DTO | `UpdateProfileRequest` | Name, email update |
| DTO | `UserProfileResponse` | What the client sees — never expose entity |
| DTO | `ChangePasswordRequest` | Old + new password |
| Event | `UserRegisteredEvent` | Published to Kafka on registration |
| Event | `UserSuspendedEvent` | Published when account is suspended |
| Enum | `AccountStatus` | `PENDING_VERIFICATION`, `ACTIVE`, `LOCKED`, `SUSPENDED`, `CLOSED` |
| Enum | `KycStatus` | `NOT_SUBMITTED`, `PENDING`, `VERIFIED`, `REJECTED` |
| Enum | `Role` | `ROLE_USER`, `ROLE_ADMIN`, `ROLE_SUPPORT` |

---

**Wallet Service**

| Type | Class Name | Purpose |
|---|---|---|
| Entity | `Wallet` | Maps to `wallets` table — holds balance, version column for optimistic locking |
| Entity | `WalletTransaction` | Maps to `wallet_transactions` — every debit/credit recorded here |
| DTO | `WalletResponse` | Returns wallet balance to caller |
| DTO | `DebitRequest` | Amount + transactionId to debit |
| DTO | `CreditRequest` | Amount + transactionId to credit |
| DTO | `WalletTransactionResponse` | Individual transaction record |
| Event | `WalletDebitedEvent` | Published after successful debit |
| Event | `WalletCreditedEvent` | Published after successful credit |
| Event | `WalletCreditFailedEvent` | Published if credit fails — triggers Saga rollback |
| Enum | `WalletTransactionType` | `DEBIT`, `CREDIT`, `REVERSAL` |
| Enum | `WalletTransactionStatus` | `SUCCESS`, `FAILED`, `REVERSED` |

---

**Payment Service**

| Type | Class Name | Purpose |
|---|---|---|
| Entity | `Payment` | Maps to `payments` table — core transaction record |
| Entity | `OutboxEvent` | Maps to `outbox` table — Outbox pattern events waiting to be published |
| DTO | `PaymentRequest` | Amount + recipient + idempotency key |
| DTO | `PaymentResponse` | Returns transactionId + status |
| DTO | `PaymentHistoryResponse` | Paginated list of past transactions |
| DTO | `RefundRequest` | Original transactionId + amount |
| Event | `PaymentInitiatedEvent` | Published when payment starts — Fraud + Wallet consume this |
| Event | `PaymentSuccessEvent` | Published when fully completed |
| Event | `PaymentFailedEvent` | Published when payment fails at any Saga step |
| Event | `PaymentCancelledEvent` | Published when user cancels |
| Enum | `PaymentStatus` | `INITIATED`, `PENDING`, `FRAUD_REVIEW`, `SUCCESS`, `FAILED`, `REVERSED`, `EXPIRED` |

---

**Fraud Detection Service**

| Type | Class Name | Purpose |
|---|---|---|
| Entity | `FraudRule` | Configurable rules stored in DB — velocity threshold, amount threshold |
| Entity | `BlacklistedAccount` | Known fraudulent accounts |
| Entity | `FraudAuditLog` | Every fraud check result logged here |
| DTO | `FraudCheckResult` | Internal result object combining all 4 check outcomes |
| Event | `FraudClearedEvent` | Published when all checks pass |
| Event | `FraudDetectedEvent` | Published when fraud is found |
| Enum | `FraudCheckStatus` | `CLEARED`, `BLOCKED`, `REVIEW` |
| Enum | `FraudRuleType` | `VELOCITY`, `AMOUNT`, `LOCATION`, `DEVICE`, `BLACKLIST` |

---

**Notification Service**

| Type | Class Name | Purpose |
|---|---|---|
| Entity | `NotificationLog` | Every notification sent — channel, status, timestamp |
| DTO | `NotificationRequest` | Internal object built from consumed Kafka events |
| Enum | `NotificationChannel` | `SMS`, `EMAIL`, `PUSH` |
| Enum | `NotificationStatus` | `SENT`, `FAILED`, `PENDING` |

---

One rule to always follow: **never return an Entity directly from a REST controller.** Always map Entity → DTO before sending the response. Your `Wallet` entity has a `version` column for optimistic locking — a client has no business seeing that. Your `User` entity has a hashed password — that must never leave the service. DTOs are your controlled, intentional public surface.

Want me to write these out as actual Java classes — starting with the `User` entity and its DTOs?