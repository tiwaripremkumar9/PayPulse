# PayPulse — Architecture Design

**Distributed Real-Time Payment Processing Platform**

*Document version: 1.0 · Java 21 · Spring Boot 4.1 · PostgreSQL 16 · Kafka · Redis · Kubernetes*

---

## Contents

1. [Goals and Non-Goals](#1-goals-and-non-goals)
2. [Quality Attributes and SLOs](#2-quality-attributes-and-slos)
3. [Architecture Principles](#3-architecture-principles)
4. [System Context](#4-system-context)
5. [Service Decomposition](#5-service-decomposition)
6. [Communication Architecture](#6-communication-architecture)
7. [The Money-Movement Core](#7-the-money-movement-core)
8. [Correctness Guarantees](#8-correctness-guarantees)
9. [Data Architecture](#9-data-architecture)
10. [Event and Topic Design](#10-event-and-topic-design)
11. [Fraud Detection Architecture](#11-fraud-detection-architecture)
12. [Concurrency Model](#12-concurrency-model)
13. [Resilience Architecture](#13-resilience-architecture)
14. [Security Architecture](#14-security-architecture)
15. [Caching and Rate Limiting](#15-caching-and-rate-limiting)
16. [Observability](#16-observability)
17. [Deployment Architecture](#17-deployment-architecture)
18. [Repository and Build Structure](#18-repository-and-build-structure)
19. [Architecture Decision Records](#19-architecture-decision-records)
20. [Failure Mode Analysis](#20-failure-mode-analysis)
21. [Delivery Roadmap](#21-delivery-roadmap)

---

## 1. Goals and Non-Goals

### What this system does

PayPulse moves money between user wallets in real time. A user initiates a transfer; the platform validates it, screens it for fraud, moves the funds atomically across two accounts, notifies both parties, and records an immutable audit trail — all within a second, and without ever losing, duplicating, or double-spending a rupee.

### Goals

| # | Goal | Why it shapes the architecture |
|---|---|---|
| G1 | **Never lose or duplicate money** | Drives the ledger model, outbox pattern, and layered idempotency |
| G2 | **Survive partial failure** | Drives saga compensation, bulkheads, and circuit breakers |
| G3 | **Sustain high throughput** | Drives Kafka partitioning, statelessness, and horizontal scaling |
| G4 | **Keep fraud off the critical path** | Drives the two-tier fraud model and strict timeouts |
| G5 | **Explain any transaction, forever** | Drives event sourcing in the Audit Service and double-entry accounting |

### Non-Goals (explicitly out of scope)

- Real bank / NPCI / UPI switch integration — settlement is internal to PayPulse wallets
- Machine-learning fraud scoring (rule-based only; the architecture leaves a seam for it)
- Multi-currency and forex
- Merchant onboarding, QR payments, scheduled or recurring payments
- Multi-region active-active deployment

---

## 2. Quality Attributes and SLOs

These numbers are the contract the design is built against. Every later decision traces back to one of them.

| Attribute | Target | Measured as |
|---|---|---|
| Payment initiation latency | p99 < 300 ms | Gateway request → `INITIATED` response |
| Fraud pre-check latency | p99 < 150 ms | Sync call in, decision out |
| End-to-end settlement | p99 < 2 s | `INITIATED` → `SUCCESS` |
| Throughput | 5,000 payments/sec sustained | Payment Service TPS metric |
| Payment success rate | > 99.9% (excluding legitimate rejections) | `SUCCESS / (SUCCESS + FAILED)` |
| Availability (read paths) | 99.95% | Gateway 5xx rate |
| Consumer lag | < 1,000 messages steady state | Kafka lag exporter |
| Money correctness | **100%** | Sum of all ledger entries = 0, continuously asserted |

That last row is not an SLO — it is an invariant. If it ever breaks, the system stops.

### Consistency posture

PayPulse is **strongly consistent within a service, eventually consistent across services.** A single wallet's balance is always correct and serialized. A payment's *observable* end state converges within seconds. We accept a brief window where the sender's funds are held but the recipient has not yet been credited — that window is explicitly modeled as the `PENDING` state, not hidden.

---

## 3. Architecture Principles

These are the rules that settle arguments. When a design choice is unclear, the earlier principle wins.

**P1 — Money is never a side effect.** Every balance change is an explicit, named, double-entry ledger operation with a transaction id attached. There is no code path that adjusts a balance implicitly.

**P2 — The database is the source of truth; the cache and the event stream are derived.** Redis may be flushed and Kafka may be replayed without changing what is true. Any guarantee that rests only on Redis is not a guarantee.

**P3 — Own your data.** No service reads another service's tables. Cross-service data comes from an API call or a consumed event, never a shared schema.

**P4 — Make the state machine explicit.** A payment's lifecycle lives in one column in one table, driven by one component. Distributed state that has to be reassembled from three services is not observable.

**P5 — Every remote call has a timeout, a retry policy, and a fallback.** A call with no timeout is an outage waiting for a slow dependency.

**P6 — Design for replay.** Every consumer is idempotent, because every message will eventually be delivered twice.

**P7 — Fail closed on money, fail open on convenience.** If fraud detection is down, hold high-value payments. If the notification service is down, complete the payment anyway.

---

## 4. System Context

```mermaid
flowchart TB
    subgraph clients[" "]
        direction LR
        MOBILE["Mobile App"]
        WEB["Web App"]
        ADMIN["Admin Console"]
    end

    GW["API Gateway<br/><i>Spring Cloud Gateway</i><br/>authN · rate limit · routing"]

    subgraph edge["Edge / Synchronous Services"]
        direction LR
        USER["User Service"]
        WALLET["Wallet Service"]
        PAY["Payment Service"]
    end

    KAFKA{{"Apache Kafka<br/><i>event backbone</i>"}}

    subgraph async["Event Consumers"]
        direction LR
        FRAUD["Fraud Service"]
        NOTIFY["Notification Service"]
        AUDIT["Audit Service"]
    end

    subgraph stores["Stateful Infrastructure"]
        direction LR
        PG[("PostgreSQL<br/>db per service")]
        REDIS[("Redis<br/>cache · locks · limits")]
    end

    EXT["SMS / Email / Push<br/><i>third-party providers</i>"]

    MOBILE --> GW
    WEB --> GW
    ADMIN --> GW

    GW -->|"REST + JWT"| USER
    GW -->|"REST + JWT"| WALLET
    GW -->|"REST + JWT"| PAY

    PAY -->|"sync pre-check<br/>150ms timeout"| FRAUD
    PAY -->|"commands"| KAFKA
    WALLET -->|"replies"| KAFKA
    KAFKA --> FRAUD
    KAFKA --> NOTIFY
    KAFKA --> AUDIT
    KAFKA --> WALLET
    KAFKA --> PAY

    NOTIFY --> EXT

    USER --- PG
    WALLET --- PG
    PAY --- PG
    FRAUD --- PG
    AUDIT --- PG

    GW --- REDIS
    USER --- REDIS
    PAY --- REDIS
    FRAUD --- REDIS
```

**The shape to notice:** everything on the request path is synchronous and fast; everything that can be deferred crosses Kafka. The only synchronous *service-to-service* call in the whole system is the fraud pre-check, and it is wrapped in a 150 ms timeout with a bulkhead and a circuit breaker. Every other cross-service interaction is an event.

---

## 5. Service Decomposition

Services are drawn around **bounded contexts that own distinct data and change for distinct reasons** — not around nouns.

| Service | Owns | Does not own | Scaling profile |
|---|---|---|---|
| **User Service** | Identity, credentials, KYC, devices, sessions, roles | Money, transactions | Read-heavy, cacheable |
| **Wallet Service** | Balances, holds, ledger entries | Payment intent or lifecycle | Write-heavy, contention-bound |
| **Payment Service** | Payment intent, saga state, idempotency, limits | Balances | Highest TPS, stateless |
| **Fraud Service** | Rules, blacklists, behavioural counters, decisions | Payment outcome | CPU-bound, burstable |
| **Notification Service** | Delivery attempts and channel state | Message content policy | IO-bound, retry-heavy |
| **Audit Service** | Immutable event log | Anything mutable | Append-only, storage-bound |

### Why Wallet and Payment are separate

This is the most-questioned boundary, so it is worth stating plainly. **Payment Service owns the *intent and lifecycle* of a transfer; Wallet Service owns the *money*.** They separate because:

- They have opposite scaling characteristics. Payment Service is stateless and scales linearly. Wallet Service contends on individual account rows and cannot.
- Wallet Service must be usable by things that are not payments — refunds, cashbacks, reversals, admin adjustments, top-ups.
- Keeping the ledger behind a narrow, boring, heavily-tested interface is how you keep it correct. It has four operations and no business logic.

The Wallet Service's entire public surface is: **reserve, capture, release, credit.** Nothing else touches a balance.

---

## 6. Communication Architecture

### The rule

| Use synchronous REST when | Use asynchronous Kafka when |
|---|---|
| The caller cannot proceed without the answer | The caller only needs the work to *eventually* happen |
| The answer is needed within the user's request | Multiple unknown consumers care about the fact |
| e.g. fraud pre-check, login, balance read | e.g. saga steps, notifications, audit, analytics |

### Applying it

- **Client → Gateway → Service** is REST/JSON. Simple, debuggable, cacheable.
- **Payment → Fraud pre-check** is the one synchronous internal call, because a payment genuinely cannot proceed without a fraud verdict.
- **Payment → Wallet** is asynchronous *command/reply over Kafka*, not REST. This is deliberate — see [ADR-003](#adr-003--wallet-commands-travel-over-kafka-not-rest).
- **Everything → Audit / Notification** is fire-and-forget events.

### Service discovery

Kubernetes `Service` DNS. No Eureka, no Consul. In a Kubernetes deployment a separate service registry is redundant infrastructure that duplicates what the platform already does, and it becomes one more thing that can fail. `http://wallet-service.paypulse.svc.cluster.local:8080` resolves, load-balances, and health-checks for free.

---

## 7. The Money-Movement Core

This is the heart of the system. Everything else is supporting cast.

### 7.1 The ledger primitive

PayPulse uses **reserve → capture** with **double-entry bookkeeping**, not debit-then-reverse.

A wallet carries two numbers:

```
available_balance   — what the user can actually spend
reserved_balance    — held against in-flight payments
spendable           = available_balance - reserved_balance   (derived, never stored)
```

Four operations, and only these four, change a wallet:

| Operation | Effect | Compensated by |
|---|---|---|
| `RESERVE` | `reserved += amount` | `RELEASE` |
| `CAPTURE` | `available -= amount`, `reserved -= amount` | *(terminal — requires a new reversal payment)* |
| `RELEASE` | `reserved -= amount` | *(terminal)* |
| `CREDIT` | `available += amount` | `RESERVE` + `CAPTURE` on the recipient |

**Why this and not debit-then-reverse.** Under debit-then-reverse, a payment blocked by fraud produces a visible debit followed by a refund — the user watches ₹500 leave their account and come back for a transaction that should never have happened, and the ledger carries two entries for a non-event. Under reserve-capture, a blocked payment produces a hold that is silently released. The user's *spendable* balance dips briefly and recovers; no money ever moved, and the ledger says so honestly.

Every operation writes an append-only `ledger_entries` row. The system-wide invariant, asserted by a scheduled reconciliation job:

```
SELECT SUM(CASE WHEN direction = 'CREDIT' THEN amount ELSE -amount END)
FROM ledger_entries;
-- must always equal 0
```

### 7.2 Saga orchestration — the happy path

Payment Service owns the state machine and drives each step. Wallet Service is a dumb, reliable executor of commands.

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant GW as API Gateway
    participant P as Payment Service
    participant F as Fraud Service
    participant W as Wallet Service
    participant K as Kafka
    participant N as Notification

    C->>GW: POST /payments<br/>Idempotency-Key: abc-123
    GW->>GW: validate JWT · rate limit
    GW->>P: forward + userId claim

    P->>P: idempotency check<br/>(Redis, then unique index)
    P->>P: validate: status, amount,<br/>KYC limits, daily cap, self-transfer
    P->>P: INSERT payment (INITIATED)

    rect rgb(240, 244, 250)
    Note over P,F: Tier 1 — synchronous, 150ms budget
    P->>F: POST /fraud/pre-check
    F->>F: blacklist (fast-fail) then<br/>4 rules in parallel
    F-->>P: CLEARED
    end

    P->>P: status = PENDING<br/>+ outbox row (same txn)
    P->>K: wallet.reserve.cmd
    K->>W: consume
    W->>W: optimistic-lock row<br/>reserved += amount
    W->>K: wallet.reserved
    K->>P: consume

    P->>K: wallet.credit.cmd
    K->>W: consume
    W->>W: recipient available += amount
    W->>K: wallet.credited
    K->>P: consume

    P->>K: wallet.capture.cmd
    K->>W: consume
    W->>W: available -= amount<br/>reserved -= amount
    W->>K: wallet.captured
    K->>P: consume

    P->>P: status = SUCCESS
    P->>K: payment.succeeded
    K->>N: consume
    N->>N: SMS + push to both parties
```

**Note step ordering.** Fraud clears *before* any money is touched. This corrects the sequence in `payment-service-functional-requirements.md` FR-4, which debits the sender at step 1 and runs the fraud check at step 2 — screening a transaction after taking the user's money.

**Note also that credit precedes capture.** The recipient is credited while the sender's funds are still held. If the credit fails, the hold is released and nothing moved. If the credit succeeds, the capture is a local operation on a row we already hold — the least likely step to fail is placed last.

### 7.3 Saga compensation — the failure path

```mermaid
sequenceDiagram
    autonumber
    participant P as Payment Service
    participant K as Kafka
    participant W as Wallet Service
    participant N as Notification

    Note over P: status = PENDING, funds reserved

    P->>K: wallet.credit.cmd
    K->>W: consume
    W->>W: recipient wallet is FROZEN
    W->>K: wallet.credit.failed<br/>reason = RECIPIENT_FROZEN

    K->>P: consume
    P->>P: classify: PERMANENT<br/>(no retry)
    P->>P: status = COMPENSATING

    rect rgb(253, 242, 242)
    Note over P,W: compensating transaction
    P->>K: wallet.release.cmd
    K->>W: consume
    W->>W: reserved -= amount<br/>(hold removed, no ledger movement)
    W->>K: wallet.released
    end

    K->>P: consume
    P->>P: status = FAILED<br/>failure_reason persisted
    P->>K: payment.failed
    K->>N: consume
    N->>N: notify sender with reason
```

Every forward step has a defined compensation. Compensations are themselves idempotent and retried indefinitely with backoff — a saga may fail, but **a compensation may not**. A compensation that exhausts its retries pages a human and lands in a `stuck_sagas` table; it is never silently dropped.

### 7.4 Payment state machine

```mermaid
stateDiagram-v2
    [*] --> INITIATED : request validated<br/>+ idempotency claimed

    INITIATED --> FRAUD_REVIEW : fraud verdict = REVIEW
    INITIATED --> FAILED : fraud verdict = BLOCKED
    INITIATED --> PENDING : fraud verdict = CLEARED

    FRAUD_REVIEW --> PENDING : manual/async approval
    FRAUD_REVIEW --> FAILED : rejected
    FRAUD_REVIEW --> EXPIRED : review window elapsed

    PENDING --> COMPENSATING : any saga step failed
    PENDING --> SUCCESS : capture confirmed
    PENDING --> EXPIRED : saga timeout (5 min)

    COMPENSATING --> FAILED : holds released
    EXPIRED --> COMPENSATING : reclaim holds

    SUCCESS --> REVERSED : refund settled

    FAILED --> [*]
    SUCCESS --> [*]
    REVERSED --> [*]
```

`COMPENSATING` is an addition to the states listed in the functional requirements. It is needed because "rolling back" is a real, observable, sometimes-slow phase — without it, a payment mid-rollback is indistinguishable from one that is stuck, and operators cannot tell whether to intervene.

**Timeouts are states, not exceptions.** A saga that has been `PENDING` for more than five minutes is swept by a scheduled reaper into `EXPIRED → COMPENSATING`. Without this, a lost reply message leaves funds held forever.

---

## 8. Correctness Guarantees

Money systems fail in three ways: they lose an operation, they apply one twice, or they apply one partially. Each gets its own defense.

### 8.1 Idempotency — defense in depth

Three independent layers, because any single one can fail.

```mermaid
flowchart LR
    REQ["Payment request<br/>Idempotency-Key: abc-123"]

    subgraph L1["Layer 1 — Fast path"]
        R[("Redis<br/>SETNX key, 24h TTL")]
    end

    subgraph L2["Layer 2 — Durable truth"]
        DB[("Postgres<br/>UNIQUE(idempotency_key)")]
    end

    subgraph L3["Layer 3 — Money layer"]
        LED[("ledger_entries<br/>UNIQUE(txn_id, wallet_id, direction)")]
    end

    REQ -->|"hit → return<br/>cached response"| R
    R -->|"miss"| DB
    DB -->|"violation → return<br/>existing payment"| REQ
    DB -->|"inserted"| L3
    LED -->|"violation → treat<br/>as already applied"| DONE["ACK, no double-spend"]

    style L2 stroke-width:3px
```

**The critical nuance:** Redis is an *optimization*, not the guarantee. Redis can lose data on failover, and a design that rests idempotency on it alone will double-charge a user during a Redis restart. The durable guarantee is the unique index in PostgreSQL, in the same transaction as the payment insert. Redis exists only to avoid hitting the database for the 99.99% of requests that are not retries.

The same layering applies to Kafka consumers: every event carries an `eventId`, and every consumer writes it to a `processed_events` table inside the same transaction as its business effect. A redelivered event hits the unique constraint and is acknowledged without re-applying.

### 8.2 The Outbox Pattern — no lost events

The dangerous gap in any event-driven system is between "database committed" and "event published." A crash in that window means the money moved but nobody was told.

```mermaid
flowchart TB
    subgraph bad["Without outbox — the lost-event window"]
        direction TB
        B1["BEGIN"] --> B2["UPDATE payment<br/>SET status = SUCCESS"]
        B2 --> B3["COMMIT"]
        B3 -.->|"💥 crash here"| B4["kafkaTemplate.send(...)"]
        B4 --> B5["event never published"]
    end

    subgraph good["With outbox — one atomic write"]
        direction TB
        G1["BEGIN"] --> G2["UPDATE payment<br/>SET status = SUCCESS"]
        G2 --> G3["INSERT INTO outbox<br/>(same transaction)"]
        G3 --> G4["COMMIT"]
        G4 --> G5[("outbox table")]
        G5 -->|"Debezium reads WAL"| G6["Kafka Connect"]
        G6 --> G7{{"Kafka topic"}}
    end

    style bad stroke:#c53030,stroke-width:2px
    style good stroke:#2f855a,stroke-width:2px
```

The business state change and the intent-to-publish are **one transaction**. They cannot diverge. A separate Debezium connector tails the PostgreSQL write-ahead log and publishes outbox rows to Kafka at-least-once — which is safe precisely because every consumer is idempotent (§8.1).

*Phase-1 simplification:* a `@Scheduled` polling publisher (`SELECT ... WHERE published = false FOR UPDATE SKIP LOCKED`) gives the same guarantee with more latency and no Debezium dependency. Migrate to CDC when throughput demands it.

### 8.3 Concurrency control on balances

| Contention profile | Strategy | Rationale |
|---|---|---|
| Normal user wallets | **Optimistic locking** (`@Version`) | Contention is rare; retries are cheap; no lock held across the transaction |
| Hot wallets (popular recipients) | **Pessimistic write lock** (`SELECT … FOR UPDATE`) | Under real contention, optimistic locking degrades badly — most transactions fail and retry, wasting the work they already did |
| Extreme hot spots | **Balance sharding** — split one logical balance into N sub-balance rows, write to a random shard, sum on read | Removes the single-row bottleneck entirely |

The switch between the first two is a per-wallet configuration flag, not a code change. Knowing *when optimistic locking is the wrong choice* matters more than knowing what it is.

---

## 9. Data Architecture

### Database per service

```mermaid
flowchart LR
    subgraph svc["Services"]
        direction TB
        U["User Service"]
        W["Wallet Service"]
        P["Payment Service"]
        F["Fraud Service"]
        A["Audit Service"]
    end

    subgraph db["PostgreSQL 16 — logically isolated"]
        direction TB
        UD[("paypulse_user")]
        WD[("paypulse_wallet")]
        PD[("paypulse_payment")]
        FD[("paypulse_fraud")]
        AD[("paypulse_audit")]
    end

    U --> UD
    W --> WD
    P --> PD
    F --> FD
    A --> AD

    U -.->|"❌ forbidden"| WD

    style UD stroke-width:2px
```

Separate databases with separate credentials — not separate schemas in one database, because shared schemas invite the cross-context join that quietly destroys the boundary. Locally, one PostgreSQL container hosts all five databases; in Kubernetes, each gets its own instance.

### Core tables

**`paypulse_wallet.wallets`**
```sql
wallet_id          UUID PRIMARY KEY,
user_id            UUID NOT NULL UNIQUE,
available_balance  NUMERIC(19,4) NOT NULL DEFAULT 0 CHECK (available_balance >= 0),
reserved_balance   NUMERIC(19,4) NOT NULL DEFAULT 0 CHECK (reserved_balance  >= 0),
currency           CHAR(3)       NOT NULL DEFAULT 'INR',
status             VARCHAR(20)   NOT NULL,
version            BIGINT        NOT NULL DEFAULT 0,   -- optimistic lock
updated_at         TIMESTAMPTZ   NOT NULL
```

`NUMERIC(19,4)` — never `DOUBLE`. Binary floating point cannot represent 0.10 exactly, and a rounding error in a ledger is a defect that compounds. In Java this maps to `BigDecimal`, always with an explicit `RoundingMode`.

**`paypulse_wallet.ledger_entries`** — append-only, no `UPDATE` or `DELETE` grant
```sql
entry_id        UUID PRIMARY KEY,
transaction_id  UUID        NOT NULL,
wallet_id       UUID        NOT NULL,
direction       VARCHAR(6)  NOT NULL,   -- DEBIT | CREDIT
entry_type      VARCHAR(20) NOT NULL,   -- RESERVE | CAPTURE | RELEASE | CREDIT | REVERSAL
amount          NUMERIC(19,4) NOT NULL CHECK (amount > 0),
balance_after   NUMERIC(19,4) NOT NULL,
created_at      TIMESTAMPTZ NOT NULL,
UNIQUE (transaction_id, wallet_id, direction, entry_type)   -- the money-layer idempotency guard
```

**`paypulse_payment.payments`**
```sql
transaction_id    UUID PRIMARY KEY,
idempotency_key   VARCHAR(64) NOT NULL,
sender_user_id    UUID NOT NULL,
recipient_user_id UUID NOT NULL,
amount            NUMERIC(19,4) NOT NULL CHECK (amount > 0),
status            VARCHAR(20)  NOT NULL,
failure_reason    VARCHAR(100),
saga_step         VARCHAR(30),          -- resumption point after crash
device_id         VARCHAR(128),
created_at        TIMESTAMPTZ NOT NULL,
UNIQUE (sender_user_id, idempotency_key)
```

Scoping the idempotency key to the sender prevents one user's key collision from returning another user's payment.

### Indexing strategy

| Index | Serves |
|---|---|
| `payments (sender_user_id, created_at DESC)` | Payment history, paginated |
| `payments (status, created_at)` **partial**, `WHERE status IN ('PENDING','COMPENSATING')` | The stuck-saga reaper — small, hot, stays in memory |
| `ledger_entries (wallet_id, created_at DESC)` | Statement generation |
| `outbox (published, created_at)` **partial**, `WHERE published = false` | Publisher poll — index shrinks as rows are marked |

Partial indexes matter here: the reaper query scans a handful of in-flight rows rather than a table of hundreds of millions.

### Partitioning

`payments` and `ledger_entries` are **range-partitioned monthly** on `created_at`. This is what makes seven-year RBI retention survivable — old partitions detach to cold storage in constant time, and every query carries a date range that prunes to one or two partitions.

### Read scaling

Payment history and statements are read-only and tolerate seconds of staleness. Route them to a **streaming replica** via a `@Transactional(readOnly = true)` routing datasource, keeping the primary free for money movement.

---

## 10. Event and Topic Design

### Naming convention

`<context>.<entity>.<event-in-past-tense>` for facts; `<context>.<entity>.<command>.cmd` for commands. Commands are directed at one consumer; events are broadcast to any number.

| Topic | Key | Partitions | Consumers |
|---|---|---|---|
| `user.registered` | `userId` | 6 | Wallet (create wallet), Notification, Audit |
| `user.suspended` | `userId` | 6 | Payment, Fraud, Audit |
| `wallet.reserve.cmd` | `walletId` | 12 | Wallet |
| `wallet.capture.cmd` | `walletId` | 12 | Wallet |
| `wallet.release.cmd` | `walletId` | 12 | Wallet |
| `wallet.credit.cmd` | `walletId` | 12 | Wallet |
| `wallet.reserved` / `.captured` / `.released` / `.credited` | `walletId` | 12 | Payment, Audit |
| `wallet.*.failed` | `walletId` | 12 | Payment (triggers compensation), Audit |
| `payment.initiated` | `senderWalletId` | 12 | Fraud (async tier), Audit |
| `payment.succeeded` / `.failed` / `.cancelled` | `senderWalletId` | 12 | Notification, Audit, Analytics |
| `fraud.blocked` | `userId` | 6 | Payment, User (suspension), Notification |
| `*.DLT` | — | 3 | Dead-letter inspection |

### Why the key choice matters

**Kafka guarantees ordering only within a partition.** Keying wallet operations by `walletId` guarantees that `reserve` → `capture` for the same wallet are processed in order by the same consumer. Keying by `transactionId` instead would scatter a single wallet's operations across partitions and allow a capture to be processed before its reserve — corrupting the balance.

Consequence: a hot wallet is a hot partition. This is the accepted trade-off, and the balance-sharding strategy in §8.3 is its escape hatch.

### Delivery semantics

At-least-once, everywhere. Exactly-once semantics across a Kafka-plus-database boundary is a myth sold by transactional-producer marketing; what actually works is **at-least-once delivery plus idempotent consumers**, which is what §8.1 builds.

- `acks=all`, `min.insync.replicas=2`, `enable.idempotence=true` on producers
- Manual acknowledgment after the database transaction commits, never before
- `max.poll.records` tuned so a batch always completes inside `max.poll.interval.ms`

### Schema evolution

Events are a public contract. Add fields, never remove or repurpose them; consumers ignore unknown fields. Enforce with **Confluent Schema Registry in `BACKWARD` compatibility mode** so an incompatible schema is rejected at publish time rather than discovered in production.

---

## 11. Fraud Detection Architecture

### Two tiers

The functional requirements pull in two directions: FR-10 demands minimal latency and no blocking, while the decision matrix demands that fraudulent transactions be blocked *before* they complete. A single fraud path cannot satisfy both. So there are two.

```mermaid
flowchart TB
    PAY["Payment Service"]

    subgraph t1["Tier 1 — Synchronous pre-check · 150 ms budget"]
        direction TB
        BL{"Blacklist?<br/><i>Redis SET, ~1ms</i>"}
        BL -->|"hit"| REJECT["BLOCKED<br/>reject immediately"]
        BL -->|"miss"| FAN["CompletableFuture.allOf<br/>bounded pool, 120 ms timeout"]

        FAN --> V["Velocity<br/>Redis sliding window"]
        FAN --> A["Amount<br/>vs user baseline"]
        FAN --> D["Device<br/>known fingerprint?"]
        FAN --> G["Geo<br/>impossible travel?"]

        V --> AGG["Aggregate worst verdict"]
        A --> AGG
        D --> AGG
        G --> AGG
    end

    subgraph t2["Tier 2 — Asynchronous deep analysis"]
        direction TB
        MULE["Mule-account detection<br/><i>N distinct senders / hour</i>"]
        STRUCT["Structuring detection<br/><i>repeated ₹9,999 pattern</i>"]
        BASE["Baseline recomputation"]
    end

    PAY -->|"REST, blocking"| BL
    AGG -->|"CLEARED / REVIEW / BLOCKED"| PAY
    PAY -->|"payment.initiated"| KAFKA{{Kafka}}
    KAFKA --> t2
    t2 -->|"fraud.blocked → suspend account"| KAFKA

    AGG -.->|"timeout or circuit open"| FALLBACK["Fallback policy:<br/>< ₹10,000 → allow, flag for tier 2<br/>≥ ₹10,000 → FRAUD_REVIEW"]
    FALLBACK --> PAY

    style t1 stroke-width:2px
    style REJECT stroke:#c53030
```

**Tier 1** answers "should this specific payment proceed?" in under 150 ms. Blacklist runs first and alone, because it is nearly free and definitive — no point spending four parallel rule evaluations on a known fraudster. The remaining four rules fan out concurrently, and the aggregate verdict is the *worst* individual verdict.

**Tier 2** answers "is this account behaving badly?" over minutes. Mule-account detection needs an hour of data; structuring detection needs a pattern across transactions. Neither can run on the critical path, and neither needs to.

### The fallback is the important part

Principle P7 in action. When the fraud service times out or its circuit opens, the payment does not fail and it does not blindly succeed — it takes a **risk-weighted default**: small payments proceed and get screened asynchronously, large payments route to `FRAUD_REVIEW`. The business impact of the fraud service being down is proportional to the money at risk.

---

## 12. Concurrency Model

Java 21 offers two concurrency primitives, and they are for different problems. Using the wrong one is a common and visible mistake.

| Workload | Mechanism | Why |
|---|---|---|
| HTTP request handling | **Virtual threads** (`spring.threads.virtual.enabled=true`) | Thread-per-request that blocks on IO, at scale, with no reactive rewrite |
| Kafka consumers | Platform threads, concurrency = partition count | Consumers are long-lived and partition-bound; virtual threads add nothing |
| Parallel fraud rules | **Bounded `ThreadPoolExecutor` + `CompletableFuture`** | Rules are CPU-bound. Virtual threads do not add CPU. A bounded pool provides backpressure and a bulkhead |
| Bulk settlement (100k rows) | `ForkJoinPool` with a custom pool + parallel streams | Divide-and-conquer over a partitioned dataset |
| Outbox publisher | `@Scheduled` + `SKIP LOCKED` | Multiple instances poll safely without coordination |

### The nuance worth stating

**Virtual threads are for blocking IO, not for CPU work.** Spawning ten thousand virtual threads to run CPU-bound fraud rules does not make them faster — it makes them contend for the same carrier threads and adds scheduling overhead. And any `synchronized` block around a blocking call *pins* the virtual thread to its carrier, silently destroying the benefit; use `ReentrantLock` instead.

### Bulkhead isolation

Each fraud rule type gets its own bounded pool. A geo-lookup provider hanging exhausts only the geo pool; velocity, amount, and device checks continue unaffected and the aggregate verdict degrades gracefully rather than failing entirely.

```java
// Bounded, named, with an explicit rejection policy — never Executors.newCachedThreadPool()
new ThreadPoolExecutor(
    4, 8, 60L, TimeUnit.SECONDS,
    new ArrayBlockingQueue<>(100),          // bounded queue = backpressure
    new CustomizableThreadFactory("fraud-geo-"),
    new ThreadPoolExecutor.AbortPolicy()    // fail fast into the fallback
);
```

An unbounded queue converts a latency problem into an out-of-memory crash. Bound everything.

---

## 13. Resilience Architecture

Patterns are placed where a specific failure would otherwise propagate — not sprinkled uniformly.

| Pattern | Where | Configuration | Failure it contains |
|---|---|---|---|
| **Timeout** | Every remote call | Fraud 150 ms · DB 2 s · Redis 50 ms | A slow dependency consuming all request threads |
| **Circuit breaker** | Payment → Fraud | Open at 50% failures over 20 calls; half-open after 10 s | Hammering a service that is already down |
| **Retry + backoff** | Kafka consumers, Wallet commands | 3 attempts, 1s/2s/4s, ±20% jitter | Transient network blips and rolling restarts |
| **Bulkhead** | Fraud rule pools; Kafka listener containers | Separate bounded pools per concern | One slow rule starving the others |
| **Rate limit** | Gateway | 10 payments/min/user | Abuse and runaway retry loops |
| **Dead-letter topic** | Every consumer | After retries exhausted | A poison message blocking a partition forever |
| **Saga timeout reaper** | Payment Service | Sweeps `PENDING` > 5 min | Funds held forever by a lost reply |

### Retry classification

Blind retrying is worse than no retrying — it doubles load on a struggling system and can duplicate side effects.

| Classification | Examples | Action |
|---|---|---|
| **Transient** | Connection timeout, `503`, broker rebalance, optimistic-lock conflict | Retry with backoff |
| **Permanent** | Insufficient funds, account frozen, validation failure, `400` | Fail immediately, compensate |
| **Ambiguous** | Read timeout after the request was sent | **Do not retry blindly** — query the target's state first, then decide |

The ambiguous case is where double-spends are born. A read timeout does not mean the operation failed; it means you do not know. Because wallet operations are idempotent at the ledger level (§8.1), a retry is safe here — but the classification is written down so nobody has to rediscover why.

---

## 14. Security Architecture

### Token architecture — asymmetric, validated at the edge

```mermaid
flowchart LR
    U["User Service<br/><i>holds RSA private key</i>"]
    JWKS["GET /.well-known/jwks.json<br/><i>public key, cached 1h</i>"]
    GW["API Gateway"]
    SVC["Wallet · Payment · Fraud"]
    R[("Redis<br/>revocation list")]

    U -->|"signs RS256 JWT<br/>15 min TTL"| GW
    U --> JWKS
    JWKS -->|"public key"| GW
    JWKS -->|"public key"| SVC
    GW -->|"validates locally<br/>no network hop"| GW
    GW -->|"checks jti"| R
    GW -->|"forwards claims"| SVC

    style U stroke-width:2px
```

**RS256, not HS256.** With a symmetric secret, every service that validates a token can also *forge* one — a compromised notification service could mint an admin token. With RS256 only the User Service holds the private key; everyone else validates with a public key and can forge nothing.

Validation happens **at the gateway, locally, with no network call**. Calling the User Service on every request would make it a synchronous dependency of the entire platform and cap throughput at whatever it can serve.

### Revocation

Local validation and instant revocation are in tension: a locally-validated token stays valid until it expires. The resolution is a **short access-token TTL (15 min) plus a Redis `jti` denylist** checked at the gateway with a TTL matching the token's own expiry. The denylist stays small because entries evict themselves, and the worst-case exposure without a denylist hit is 15 minutes.

### Refresh token rotation with reuse detection

Every refresh issues a new token and invalidates the old one. If an *already-used* refresh token is presented, that means it was stolen — so the entire token family for that device is revoked and the user is alerted. Rotation without reuse detection catches nothing; the detection is the security control.

### Data protection

| Data | Protection |
|---|---|
| Password | bcrypt, cost factor 12 |
| Aadhaar | Only last 4 digits stored, ever |
| PAN | AES-256-GCM column encryption via JPA `AttributeConverter`; key in Kubernetes Secret, ideally backed by external KMS |
| Card / bank details | Not stored — out of scope by design |
| Logs | PII redaction filter on the logging appender; mobile numbers masked |

### Service-to-service trust

Inside the cluster, services trust gateway-injected identity headers — which means **the gateway must be the only route in**. Enforced with a `NetworkPolicy` restricting ingress to service pods to the gateway namespace, plus a `default-deny` baseline. Without that policy the whole auth model is decorative, because any pod could call Wallet Service directly with forged headers.

---

## 15. Caching and Rate Limiting

### Redis responsibility map

| Purpose | Structure | TTL | Loss impact |
|---|---|---|---|
| Idempotency fast path | `STRING` + `SETNX` | 24 h | None — Postgres unique index is the real guard |
| Token denylist | `STRING` per `jti` | = token expiry | Revoked tokens work until natural expiry |
| Rate limit counters | `STRING` + Lua token bucket | 60 s | Limits reset; brief over-admission |
| User profile cache | `HASH` | 10 min | Cache miss, falls through to Postgres |
| Fraud velocity window | `ZSET`, score = timestamp | 60 s | Velocity rule degrades to open |
| Blacklist | `SET` | ∞, refreshed on change | Falls back to Postgres query |
| Distributed lock | `SET NX PX` + Redlock | 30 s | Reaper may run twice — safe, it is idempotent |

**Nothing in that table is unrecoverable.** Principle P2 held: Redis can be flushed entirely and the system degrades in latency, never in correctness.

### Rate limiting must be atomic

A read-then-write rate limiter has a race: two concurrent requests both read `count = 9`, both decide they are under the limit of 10, both write `10`. Under load this leaks well past the limit. The fix is a **Lua script**, which Redis executes atomically:

```lua
-- check-and-increment in a single atomic step
local current = redis.call('GET', KEYS[1])
if current and tonumber(current) >= tonumber(ARGV[1]) then
  return 0
end
redis.call('INCR', KEYS[1])
redis.call('EXPIRE', KEYS[1], ARGV[2])
return 1
```

### Cache invalidation

Write-through on profile updates, plus **event-driven invalidation** — the User Service publishes `user.updated`, and every service holding a cached copy evicts on consumption. TTL alone means a suspended user keeps transacting for up to ten minutes.

---

## 16. Observability

Three signals, correlated by two ids.

```mermaid
flowchart LR
    subgraph app["Every service"]
        M["Micrometer<br/><i>metrics</i>"]
        T["OpenTelemetry<br/><i>traces</i>"]
        L["Logback JSON<br/><i>logs</i>"]
    end

    P[("Prometheus")]
    TE[("Tempo")]
    LO[("Loki")]
    G["Grafana<br/><i>single pane</i>"]

    M -->|"scrape /actuator/prometheus"| P
    T -->|"OTLP"| TE
    L -->|"promtail"| LO
    P --> G
    TE --> G
    LO --> G

    G -.->|"traceId links log ↔ trace"| G
```

### Correlation

Two identifiers travel through everything:

- **`traceId`** — technical, generated at the gateway, propagated via W3C `traceparent` headers *and Kafka message headers*. Without explicit Kafka header propagation, every trace dies at the first async hop, which is exactly where distributed tracing earns its keep.
- **`transactionId`** — the business id, placed in the logging MDC so `transactionId=abc-123` in Loki returns every log line from all six services for one payment.

### Key metrics

| Metric | Type | Alert |
|---|---|---|
| `paypulse.payment.initiated` | counter, tagged by status | — |
| `paypulse.payment.duration` | timer, percentile histogram | p99 > 2 s for 5 min |
| `paypulse.saga.compensated` | counter, tagged by failed step | rate > 1% |
| `paypulse.saga.stuck` | gauge | **> 0 — pages immediately** |
| `paypulse.wallet.lock.conflict` | counter | sustained rise = hot wallet |
| `paypulse.fraud.precheck.duration` | timer | p99 > 150 ms |
| `paypulse.fraud.circuit.state` | gauge | open > 1 min |
| `kafka.consumer.lag` | gauge per group | > 10,000 |
| `paypulse.ledger.imbalance` | gauge | **≠ 0 — halts the system** |

The last one is the most important metric in the platform. A reconciliation job sums every ledger entry on a schedule; the sum must be zero. If it is not, money has been created or destroyed, and no amount of uptime matters more than stopping.

### Health checks

Distinguish liveness from readiness, or Kubernetes will restart healthy pods during a dependency outage:

- **Liveness** — is the JVM responsive? Checks nothing external. A failing dependency must never trigger a restart loop.
- **Readiness** — can this pod serve traffic? Checks the database and Kafka connection. A pod that cannot reach its database is removed from the load balancer but left running.

---

## 17. Deployment Architecture

```mermaid
flowchart TB
    INET(["Internet"])
    ING["Ingress Controller<br/><i>NGINX · TLS termination</i>"]

    subgraph ns["Namespace: paypulse"]
        direction TB

        subgraph gwd["Gateway"]
            GW["api-gateway<br/>3 pods · HPA 3→10"]
        end

        subgraph stateless["Stateless services — HPA on CPU + custom metrics"]
            direction LR
            US["user-service<br/>2→6"]
            PS["payment-service<br/>4→20"]
            FS["fraud-service<br/>3→12"]
            NS["notification-service<br/>2→8"]
            AS["audit-service<br/>2→4"]
        end

        subgraph stateful["Stateful — bounded scaling"]
            WS["wallet-service<br/>4→8<br/><i>capped: DB contention</i>"]
        end

        CM["ConfigMaps"]
        SEC["Secrets<br/><i>External Secrets Operator</i>"]
    end

    subgraph data["Data tier — StatefulSets / managed"]
        direction LR
        KFK["Kafka<br/>3 brokers · KRaft<br/>RF=3, min.isr=2"]
        PGP[("Postgres primary<br/>+ streaming replica")]
        RDS[("Redis<br/>3 masters + 3 replicas")]
    end

    INET --> ING --> GW
    GW --> US & PS & FS & NS
    PS --> FS
    PS & WS & US & NS & AS --> KFK
    US & PS & WS & FS & AS --> PGP
    GW & US & PS & FS --> RDS
    CM -.-> stateless
    SEC -.-> stateless

    style WS stroke-width:2px
    style stateful stroke-dasharray: 4 4
```

### Scaling asymmetry

Payment Service scales to 20 replicas; **Wallet Service is capped at 8**. This is deliberate and the most instructive detail in the topology. Wallet Service is bound by row-level contention and database connections, not CPU — adding replicas past a point *increases* optimistic-lock conflicts and exhausts the connection pool, making throughput worse. Scaling limits belong where the real bottleneck is, and the bottleneck is the database, not the pods.

Wallet Service replicas are also constrained by Kafka partition count: with 12 partitions on `wallet.*.cmd`, replicas beyond 12 sit idle.

### Kubernetes resources per service

`Deployment` · `Service` · `HorizontalPodAutoscaler` · `ConfigMap` · `Secret` · `PodDisruptionBudget` (`minAvailable: 2`, so a node drain never takes a service to zero) · `NetworkPolicy` (default-deny plus explicit allows).

Rolling updates use `maxUnavailable: 0, maxSurge: 1` — capacity never drops during a deploy — with `preStop` hooks and graceful shutdown so in-flight payments finish before a pod terminates.

### Local development

Replace the manually-configured Docker Desktop container from `docs/docker/setup-postgres-docker-desktop.md` with a checked-in `docker-compose.yml`: PostgreSQL 16, Redis, Kafka in KRaft mode (no ZooKeeper), Schema Registry, Prometheus, Grafana, Tempo. One `docker compose up` reproduces the environment on any machine, and the configuration lives in version control rather than in a GUI's memory.

Use **Testcontainers** for integration tests so tests run against real PostgreSQL and real Kafka. H2 and embedded brokers do not reproduce the behaviour that matters here — `SELECT … FOR UPDATE`, `SKIP LOCKED`, serialization failures, consumer rebalancing.

---

## 18. Repository and Build Structure

Restructure from the current single-project layout into a Maven multi-module monorepo:

```
PayPulse/
├── pom.xml                          # parent: dependency + plugin management
├── docker-compose.yml
├── docs/
├── paypulse-common/                 # shared: error model, correlation, base config
├── paypulse-events/                 # event contracts — the cross-service ABI
├── api-gateway/
├── user-service/
├── wallet-service/
├── payment-service/
├── fraud-service/
├── notification-service/
├── audit-service/
└── k8s/
    ├── base/                        # Kustomize base
    └── overlays/{local,staging,prod}
```

### On the shared modules

`paypulse-events` is a **deliberate, bounded coupling**. It contains event POJOs and nothing else — no logic, no dependencies beyond Jackson and Lombok. The trade-off is honest: a shared module means a breaking event change breaks compilation everywhere, which for a single-team project is a *feature* — it surfaces the break at build time rather than at 3 a.m. in production. The migration path when teams diverge is Avro schemas in the Schema Registry with generated classes per service.

**`paypulse-common` must never accumulate business logic.** A shared module that grows domain code becomes a distributed monolith where every service redeploys together. Keep it to cross-cutting infrastructure.

### Migrations

**Flyway per service**, versioned SQL in `src/main/resources/db/migration`. Never `ddl-auto: update` outside local development — it will silently drop a column in production. Set `ddl-auto: validate` everywhere else so the application refuses to start against a schema it does not expect.

---

## 19. Architecture Decision Records

### ADR-001 — Database per service

**Status:** Accepted
**Context:** A shared database is simpler to operate and allows joins across contexts.
**Decision:** Each service owns a private database with private credentials.
**Consequences:** Cross-context queries become API calls or event-derived local projections. Reporting requires a separate analytics path. In exchange, services deploy and evolve their schemas independently, and no service can be broken by another's migration.

---

### ADR-002 — Saga orchestration over choreography

**Status:** Accepted — supersedes `payment-service-functional-requirements.md` FR-4
**Context:** FR-4 specifies choreography: each service listens for the previous event and emits the next.

**Decision:** Payment Service acts as saga orchestrator, owning an explicit state machine and issuing commands.

**Why choreography was rejected:**

- **The saga state is nowhere.** Answering "why is payment X stuck?" requires correlating three services' tables and a Kafka topic. With orchestration it is one row: `status` and `saga_step`.
- **Compensation logic is scattered.** Each service must know what to undo and when, so a change to the flow touches every service.
- **The flow is implicit.** Nobody can read the payment sequence in one place; it must be reconstructed from event subscriptions across the codebase.
- **Adding a step means editing multiple services.** Under orchestration it is one method in one class.

**What choreography would have bought:** looser coupling and no central component. Real benefits — but for money movement, *observability of the flow* outweighs coupling. Payment Service is already the service that owns payment lifecycle; making that ownership explicit is not an added dependency, it is an honest one.

**Consequences:** Payment Service is more complex and is a critical path component. Mitigated by keeping it stateless and horizontally scaled, and by persisting `saga_step` so any replica can resume a saga after a crash.

---

### ADR-003 — Wallet commands travel over Kafka, not REST

**Status:** Accepted
**Context:** With orchestration, the natural implementation is a synchronous REST call from Payment to Wallet.

**Decision:** Commands go over Kafka topics; Wallet publishes reply events.

**Rationale:**
- A synchronous call that times out leaves the caller in the ambiguous state that causes double-spends. A Kafka command is durable — it will be processed exactly when the consumer is ready.
- Wallet Service can restart, scale, or fall behind without failing payments; commands queue.
- The `walletId` partition key serializes all operations on one wallet, which is precisely the ordering guarantee the ledger needs.
- Kafka provides natural backpressure. A REST flood would exhaust Wallet's connection pool.

**Consequences:** Higher latency per step (~10–20 ms) and more moving parts. Payment Service must correlate replies asynchronously and handle reply timeouts via the saga reaper. Accepted: the durability and ordering are worth more than the milliseconds.

---

### ADR-004 — Reserve/capture ledger instead of debit/reverse

**Status:** Accepted — supersedes `payment-service-functional-requirements.md` FR-4
**Context:** FR-4 debits the sender first and reverses on failure.
**Decision:** Funds are reserved after fraud clearance, then captured after the recipient is credited. Failure releases the hold.
**Consequences:** The wallet schema carries `reserved_balance` and the Wallet API has four operations rather than two. In exchange, a blocked or failed payment never produces a visible debit-and-refund, the ledger contains no entries for money that never moved, and the compensation is a cheap local release rather than a full reversing transaction.

---

### ADR-005 — Two-tier fraud detection

**Status:** Accepted
**Context:** FR-10 requires low latency and non-blocking behaviour; the decision matrix requires blocking fraudulent transactions before completion.
**Decision:** A synchronous pre-check with a 150 ms budget handles per-transaction rules; asynchronous consumers handle behavioural analysis that needs a longer window.
**Consequences:** Two code paths and two sets of rules to maintain. In exchange, both requirements are actually met, and a fraud service outage degrades to a risk-weighted fallback rather than either blocking all payments or waving them all through.

---

### ADR-006 — At-least-once delivery with idempotent consumers

**Status:** Accepted
**Context:** Kafka offers transactional producers marketed as exactly-once.
**Decision:** At-least-once delivery; every consumer is idempotent via a `processed_events` table written in the same transaction as its effect.
**Rationale:** Kafka's exactly-once semantics apply to Kafka-to-Kafka topologies. The moment a consumer writes to PostgreSQL, the guarantee no longer spans both systems, and pretending otherwise produces duplicate money movement. Idempotency is a property we can actually verify with a test.
**Consequences:** Every consumer carries deduplication code and a table. This is non-negotiable boilerplate, so it is provided as a shared `@IdempotentConsumer` aspect in `paypulse-common`.

---

### ADR-007 — Kubernetes-native discovery and configuration

**Status:** Accepted
**Decision:** Kubernetes `Service` DNS for discovery; `ConfigMap` and `Secret` for configuration. No Eureka, no Spring Cloud Config Server.
**Rationale:** Both would duplicate platform capabilities and add components that must themselves be made highly available. A service registry inside Kubernetes is a registry of things Kubernetes already tracks.
**Consequences:** Tighter coupling to Kubernetes. Acceptable — Kubernetes is the stated deployment target, and the abstraction cost of staying platform-neutral exceeds any realistic benefit here.

---

## 20. Failure Mode Analysis

| Failure | Detected by | System behaviour | Recovery |
|---|---|---|---|
| Payment Service crashes mid-saga | Liveness probe; `saga.stuck` gauge | Saga state persisted at `saga_step`; funds remain reserved | Replica resumes from `saga_step`; reaper sweeps `PENDING` > 5 min |
| Wallet Service down | Readiness probe; consumer lag | Commands queue in Kafka; payments sit `PENDING` | Auto-recovers on restart; queue drains |
| Kafka broker lost | Under-replicated partitions | RF=3 / min.isr=2 — no impact | Broker rejoins, replicas catch up |
| All Kafka down | Producer errors | Payment writes succeed to outbox; **no money moves** | Outbox drains on recovery; nothing lost |
| Redis cluster down | Connection errors | Idempotency falls to Postgres index; rate limiting fails open; profile cache misses | Restart; caches rewarm |
| Postgres primary down | Readiness failure | Writes fail; reads continue on replica | Promote replica; repoint via service |
| Fraud Service down | Circuit breaker opens | Risk-weighted fallback (§11) | Circuit half-opens automatically |
| Notification provider down | Delivery failures | **Payments still succeed**; notifications retry then dead-letter | Provider failover; DLT replay |
| Poison message | Retries exhausted | Routed to `.DLT`; partition keeps moving | Manual inspect, fix, replay |
| Duplicate payment request | Idempotency layers (§8.1) | Original response returned; no second payment | None needed |
| Hot wallet contention | `wallet.lock.conflict` counter rising | Optimistic retries; latency climbs | Flip wallet to pessimistic locking; shard if severe |
| Clock skew across nodes | Impossible-travel false positives | Fraud flags legitimate transactions | NTP; use event-time from a single source, never node wall-clock |
| **Ledger imbalance** | `ledger.imbalance ≠ 0` | **Halt payment processing** | Manual reconciliation against the audit log before resuming |

---

## 21. Delivery Roadmap

Ordered so that each phase is independently demonstrable, and so the hardest correctness problems are solved while the system is still small enough to reason about.

### Phase 0 — Foundation (week 1)
- Restructure into the multi-module Maven layout (§18)
- `docker-compose.yml` with Postgres, Redis, Kafka (KRaft)
- `paypulse-common` and `paypulse-events` skeletons
- Flyway wired into `user-service`; switch `ddl-auto` to `validate`
- Testcontainers base test class

### Phase 1 — User Service, end to end (weeks 2–3)
*Current state: entity, enums, DTOs, and events exist. Everything below is new.*
- Repository, service, and controller layers; global exception handler with a consistent error envelope
- Spring Security with **RS256** JWT, JWKS endpoint, refresh rotation with reuse detection
- OTP flow (Redis-backed, 5 min TTL, 3 attempts)
- Publish `user.registered` **via the outbox pattern** — build it here, on the simplest service, before it matters
- Integration tests against real Postgres

**Milestone:** register → verify OTP → login → call an authenticated endpoint.

### Phase 2 — Wallet Service (weeks 4–5)
- Schema with `available_balance` / `reserved_balance` / `version`; append-only `ledger_entries`
- The four operations: reserve, capture, release, credit
- Optimistic locking with retry; a concurrency test that fires 100 concurrent debits at one wallet and asserts the final balance is exactly right
- Consume `user.registered` → auto-create wallet (proves the event backbone)
- Reconciliation job asserting ledger sum = 0

**Milestone:** concurrent transfers under load with a provably correct balance.

### Phase 3 — Payment Service and the saga (weeks 6–8) — *the core*
- Payment entity, state machine, saga orchestrator
- Three-layer idempotency (§8.1)
- Kafka command/reply with Wallet; outbox + polling publisher
- Compensation paths and the stuck-saga reaper
- KYC-based transaction and daily limits
- Chaos test: kill Wallet Service mid-saga, assert no money is lost or created

**Milestone:** end-to-end money movement that survives a service being killed at any step.

### Phase 4 — Fraud, Notification, Audit (weeks 9–10)
- Fraud tier 1: parallel `CompletableFuture` rules on bounded pools, blacklist fast-path, circuit breaker and fallback
- Fraud tier 2: async mule and structuring detection
- Notification consumers with retry and DLT
- Audit Service: append-only event log, queryable by `transactionId`

**Milestone:** a fraudulent transaction blocked in under 150 ms, with the user alerted.

### Phase 5 — Gateway and cross-cutting (week 11)
- Spring Cloud Gateway: routing, JWT validation, Lua-based rate limiting
- Distributed tracing **including Kafka header propagation**
- Prometheus metrics and Grafana dashboards
- Structured JSON logging with `traceId` and `transactionId` in MDC

### Phase 6 — Kubernetes and load (weeks 12–14)
- Dockerfiles (layered JARs, distroless base, non-root user)
- Kustomize base plus overlays; HPAs, PDBs, NetworkPolicies
- Gatling scenario ramping 1k → 5k → 10k RPS
- Capture the numbers: TPS, p50/p95/p99, CPU, memory, consumer lag — these are what make the résumé line credible

### Phase 7 — Polish
- Read replica routing for history endpoints
- Monthly partitioning on `payments` and `ledger_entries`
- Debezium replacing the polling outbox publisher
- Refunds and reversals
- Architecture diagrams and a written performance report

---

### Build order rationale

Wallet Service comes before Payment Service because **the ledger is the hardest thing to get right and everything else depends on it being correct.** Building payments on an unproven ledger means debugging two hard problems at once.

The outbox pattern is built in Phase 1 on User Service — the simplest possible consumer — rather than in Phase 3 where it is actually critical. Learn the mechanism where a bug costs a missed welcome SMS, not a lost payment.

---

*Project: PayPulse — Distributed Real-Time Payment Processing Platform*
*Supersedes: `payment-service-functional-requirements.md` FR-4 (see ADR-002, ADR-004)*
