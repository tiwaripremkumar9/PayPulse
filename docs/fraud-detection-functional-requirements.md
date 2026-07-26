# PayForge — Fraud Detection Service
## Functional Requirements

---

### Goal
Protect the user's money without getting in the way of legitimate payments.

---

### FR-1: Prevent Double Payments

- If a user initiates the same payment twice in quick succession, only one should go through
- The system must detect duplicate payment attempts using idempotency keys
- The second attempt must be silently blocked without charging the user twice

---

### FR-2: Detect Unusual Transaction Velocity

- Track number of transactions per user within a rolling time window
- If a user exceeds **5 transactions within 30 seconds**, flag and block
- Applicable even if each individual transaction looks legitimate in isolation

---

### FR-3: Detect Suspicious Amount Patterns

- Flag transactions where the amount is significantly outside the user's historical range
  - Example: User normally transacts ₹500–₹2,000 but suddenly attempts ₹2,00,000
- Detect **structuring behaviour** — multiple transactions just below a threshold
  - Example: Repeated ₹9,999 transfers to avoid ₹10,000 reporting limits
- Configurable thresholds per user tier or account type

---

### FR-4: Detect Unknown Device

- Every payment request carries a device fingerprint
- If a payment originates from a device not previously associated with the user's account, flag it
- First-time device payments may require additional verification rather than outright blocking

---

### FR-5: Detect Geographic Anomalies

- Track the geographic location of each transaction
- Flag **impossible travel** — where two transactions from the same account occur in locations that are physically unreachable within the time gap
  - Example: Payment from Mumbai at 10:00 AM, another from London at 10:15 AM
- Use IP-based geolocation as the source for location data

---

### FR-6: Detect Compromised or Mule Accounts

- If a single account receives money from an unusually high number of distinct senders within a short window, flag it
  - Example: 50 different users sending money to the same account within 1 hour
- Such accounts should be flagged for review and temporarily frozen pending investigation

---

### FR-7: Block Blacklisted Users and Accounts

- Maintain a blacklist of known fraudulent users, account numbers, and UPI IDs
- Any transaction involving a blacklisted entity must be **immediately rejected**
- Blacklist check should be the first check performed — before any other rule runs
- Blacklist must be updatable in real time without a service restart

---

### FR-8: Alert the User in Real Time

- When a fraudulent transaction is detected, notify the account owner immediately via:
  - SMS
  - Email
  - Push notification
- Notification must include: amount attempted, timestamp, device used, and action taken
- User should be given the ability to report a false positive directly from the notification

---

### FR-9: Produce a Full Audit Trail

- Every fraud check — pass or fail — must be logged with:
  - Transaction ID
  - User ID
  - Amount
  - Device fingerprint
  - Location
  - Which rule triggered (if any)
  - Final decision (approved / blocked)
  - Timestamp
- Audit logs are immutable and must be retained for regulatory compliance
- Logs must be queryable by compliance and operations teams

---

### FR-10: Ensure Legitimate Transactions Pass With Minimal Latency

- All fraud checks must run **in parallel**, not sequentially
- A clean transaction should add no more than an acceptable latency overhead
- The fraud service must not become a bottleneck for the payment pipeline
- Service failure in fraud detection must not bring down payment processing (bulkhead pattern)

---

## Decision Matrix

| Scenario | Action |
|---|---|
| Blacklisted user | Immediately reject |
| Velocity limit exceeded | Block + alert user |
| Impossible travel detected | Block + alert user |
| Unknown device | Flag for additional verification |
| Suspicious amount | Flag for review |
| Mule account pattern | Freeze account + alert |
| All checks pass | Approve transaction |

---

## Out of Scope (for now)

- Machine learning based fraud scoring
- Manual review dashboard for operations team
- Cross-bank fraud signal sharing
- Chargeback and dispute management

---

*Document version: 1.0*
*Project: PayForge — Distributed Real-Time Payment Processing Platform*
