# PayForge — Payment Service
## Functional Requirements

---

### Goal
Be the core transaction engine of PayForge — reliably move money from one wallet to another, coordinate with other services, handle failures gracefully, and ensure every rupee is accounted for.

---

### FR-1: Initiate a Payment

- A logged-in user must be able to initiate a payment by providing:
  - Recipient mobile number or UPI ID
  - Amount
  - Optional note / remarks
  - Device fingerprint (for fraud detection)
- Payment Service validates the request before processing:
  - Sender exists and is `ACTIVE`
  - Recipient exists and is `ACTIVE`
  - Amount is greater than zero
  - Amount does not exceed sender's per-transaction limit
- A unique `transactionId` (UUID) is generated for every payment attempt

---

### FR-2: Idempotency — No Double Payments

- Every payment request must carry a client-generated **idempotency key**
- If the same idempotency key is received again within 24 hours:
  - Do NOT process a new payment
  - Return the result of the original payment request
- This protects against:
  - Network retries from the mobile app
  - User double-tapping the Pay button
  - Duplicate API calls from any upstream system
- Idempotency keys are stored in Redis with a 24-hour TTL

---

### FR-3: Payment Validation

Before any money moves, the following must pass:

| Validation | Rule |
|---|---|
| Sender account | Must be `ACTIVE` |
| Recipient account | Must be `ACTIVE` |
| Amount | Must be > ₹0 |
| Sender balance | Must have sufficient funds |
| Transaction limit | Must not exceed per-transaction limit based on KYC |
| Daily limit | Must not exceed daily transaction cap |
| Self-transfer | Sender and recipient cannot be the same account |

- If any validation fails, the payment is rejected immediately with a clear error message
- No partial processing — either all validations pass or nothing moves

---

### FR-4: Payment Processing via Saga Pattern

Payment involves multiple services. A failure at any step must not leave the system in an inconsistent state. This is implemented using the **Saga Choreography Pattern**:

```
Step 1: Debit sender wallet         → publishes wallet.debited
Step 2: Fraud check clears          → publishes fraud.cleared
Step 3: Credit recipient wallet     → publishes wallet.credited
Step 4: Payment marked SUCCESS      → publishes payment.success
```

If any step fails:

```
Step 3 fails → Credit failed
             → publishes wallet.credit.failed
             → Wallet Service reverses the debit (compensating transaction)
             → Payment marked FAILED
             → User notified
```

- No distributed transaction manager — services coordinate purely through Kafka events
- Every step is independently retryable
- Compensating transactions are defined for every forward step

---

### FR-5: Payment Status Tracking

A payment can be in one of the following states:

| Status | Meaning |
|---|---|
| `INITIATED` | Request received, validation passed |
| `PENDING` | Processing in progress |
| `FRAUD_REVIEW` | Held by Fraud Detection Service |
| `SUCCESS` | Money successfully transferred |
| `FAILED` | Processing failed, money returned |
| `REVERSED` | Successful payment later reversed |
| `EXPIRED` | Payment not completed within allowed window |

- User must be able to query the status of any payment at any time
- Status transitions are logged with timestamps

---

### FR-6: Payment History

- User must be able to view their full payment history:
  - All sent payments
  - All received payments
- Each record shows:
  - Transaction ID
  - Sender / Recipient name and mobile
  - Amount
  - Status
  - Timestamp
  - Remarks
- History must support **pagination** — not all records loaded at once
- History must support **filtering** by date range, status, and amount

---

### FR-7: Transaction Limits

- Limits are enforced at the Payment Service level:

| Limit Type | Default Value |
|---|---|
| Per transaction (non-KYC) | ₹10,000 |
| Per transaction (KYC verified) | ₹1,00,000 |
| Daily limit (non-KYC) | ₹25,000 |
| Daily limit (KYC verified) | ₹5,00,000 |

- Daily limits reset at midnight IST
- Limits are configurable without code changes (stored in config/DB, not hardcoded)

---

### FR-8: Retry Logic for Transient Failures

- If a downstream service (Wallet Service, Kafka) is temporarily unavailable:
  - Retry up to **3 times** with **exponential backoff** (1s, 2s, 4s)
  - If all retries fail, mark payment as `FAILED` and trigger a compensating transaction
- Retries apply only to **transient failures** (network timeout, service restart)
- Permanent failures (insufficient balance, invalid account) are **not retried**

---

### FR-9: Outbox Pattern — Guaranteed Event Publishing

- Payment Service must guarantee that Kafka events are always published, even if the service crashes mid-transaction
- Implemented via the **Outbox Pattern**:
  - When a payment is processed, the event is written to an `outbox` table in the same DB transaction
  - A separate **CDC (Change Data Capture) process** reads the outbox and publishes to Kafka
  - This ensures the DB write and the Kafka publish are never out of sync
- Without this, a crash between "DB commit" and "Kafka publish" would silently lose an event

---

### FR-10: Payment Cancellation

- A user may cancel a payment **only if it is still in `INITIATED` or `PENDING` status**
- Once `SUCCESS` is reached, cancellation is not possible — a refund/reversal must be raised instead
- Cancellation publishes a `payment.cancelled` event to Kafka
- Wallet Service listens and reverses any debit that may have occurred

---

### FR-11: Refund Processing

- A refund is a new payment in the opposite direction — from recipient back to sender
- Refunds can be:
  - **Full refund** — entire amount returned
  - **Partial refund** — portion of the amount returned
- Refund must reference the original `transactionId`
- Refund has its own unique `transactionId`
- Refund follows the same validation and Saga flow as a regular payment

---

### FR-12: Payment Receipt

- On every successful payment, a receipt must be available containing:
  - Transaction ID
  - Sender and recipient details
  - Amount
  - Timestamp
  - Payment mode
  - Reference number (UPI reference or internal)
- Receipt must be downloadable as PDF (future scope)
- Receipt details are published via Notification Service

---

### FR-13: Rate Limiting

- Prevent abuse by limiting how many payment requests a single user can make:
  - Maximum **10 payment requests per minute** per user
- Rate limiting is enforced at the API Gateway level using Redis
- Requests exceeding the limit receive an HTTP 429 Too Many Requests response
- Rate limit counters reset every 60 seconds

---

### FR-14: Audit Trail

- Every payment event must be logged in the Audit Service:
  - `transactionId`
  - `senderId`, `recipientId`
  - Amount
  - Status at each stage
  - Timestamp of each status change
  - Device and IP of the initiating request
  - Fraud check result
- Audit logs are immutable and retained for minimum 7 years (RBI compliance)

---

## Payment Flow — End to End

```
User initiates payment
        │
        ▼
API Gateway (auth check + rate limit)
        │
        ▼
Payment Service
  ├── Validate request (FR-3)
  ├── Idempotency check (FR-2)
  ├── Write to Outbox table (FR-9)
  └── Publish payment.initiated → Kafka
        │
        ├──► Fraud Detection Service (FR-4)
        │         └── fraud.cleared / fraud.blocked → Kafka
        │
        ├──► Wallet Service
        │         ├── Debit sender
        │         └── Credit recipient
        │
        ├──► Notification Service
        │         └── SMS / Email / Push to both parties
        │
        └──► Audit Service
                  └── Logs every event
```

---

## Out of Scope (for now)

- Scheduled / recurring payments
- Split payments (pay among a group)
- International transfers / forex
- QR code based payments
- Merchant payment gateway integration

---

*Document version: 1.0*
*Project: PayForge — Distributed Real-Time Payment Processing Platform*
