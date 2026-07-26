# PayPulse — User Service
## Functional Requirements

---

### Goal
Manage everything about a user's identity, access, and account lifecycle — from the moment they register to the moment they log out or get suspended.

---

### FR-1: User Registration

- A new user must be able to register with:
  - Full name
  - Mobile number (primary identifier — like UPI)
  - Email address
  - Password
- Mobile number must be unique — no two accounts can share the same number
- Email must be unique across the system
- Password must be stored as a **bcrypt hash** — never in plain text
- On successful registration:
  - A unique `userId` (UUID) is generated
  - Account status is set to `PENDING_VERIFICATION`
  - A verification OTP is sent to the mobile number

---

### FR-2: Mobile Number / Email Verification

- User must verify their mobile number via OTP before they can transact
- OTP is valid for **5 minutes** only
- Maximum **3 OTP attempts** before the OTP is invalidated
- On successful verification, account status moves to `ACTIVE`
- Email verification via a link sent to the registered email (optional but recommended)

---

### FR-3: User Login / Authentication

- User logs in with mobile number + password
- On successful login:
  - An **Access Token** (JWT, short-lived — 15 minutes) is issued
  - A **Refresh Token** (long-lived — 7 days) is issued
- Failed login attempts are tracked:
  - After **5 consecutive failures**, the account is temporarily locked for 30 minutes
- Login event is logged with: timestamp, device, IP address, location

---

### FR-4: JWT Token Management

- Every API request to any PayPulse service must carry the Access Token in the header
- User Service is the **single source of truth** for token validation
- Access Token contains:
  - `userId`
  - `roles`
  - `deviceId`
  - `issuedAt`
  - `expiresAt`
- When Access Token expires, the client uses the Refresh Token to silently get a new one
- Refresh Token rotation: every time a Refresh Token is used, a new one is issued and the old one is invalidated

---

### FR-5: User Logout

- On logout, the Access Token and Refresh Token are invalidated immediately
- Token blacklist maintained in **Redis** with TTL matching the token expiry
- Logout from a single device vs logout from all devices must both be supported

---

### FR-6: User Profile Management

- Logged-in user must be able to view and update their profile:
  - Full name
  - Email address
  - Profile photo
- Mobile number is **not changeable** after registration — it is the primary identity
- Changes to sensitive fields (email) require OTP re-verification before saving

---

### FR-7: Password Management

- **Change Password:** User provides old password + new password. Old password is verified first.
- **Forgot Password:** User enters registered mobile number → receives OTP → sets new password
- **Password history:** Last 5 passwords cannot be reused
- All password change events are logged and trigger an alert notification to the user

---

### FR-8: KYC (Know Your Customer) Verification

- Basic KYC details must be collected before a user can transact above a certain limit:
  - PAN number
  - Aadhaar number (masked — only last 4 digits stored)
  - Date of birth
- KYC status: `NOT_SUBMITTED` → `PENDING` → `VERIFIED` → `REJECTED`
- Users with `NOT_SUBMITTED` KYC are limited to ₹10,000 per transaction
- Users with `VERIFIED` KYC get full transaction limits

---

### FR-9: Device Management

- Every device a user logs in from is registered with a unique device fingerprint
- User can view all registered devices
- User can remotely deregister any device (useful if phone is stolen)
- Deregistering a device invalidates all tokens associated with it
- New device login triggers an alert notification to the user

---

### FR-10: Account Status Management

- An account can be in one of the following states:

| Status | Meaning |
|---|---|
| `PENDING_VERIFICATION` | Just registered, OTP not yet verified |
| `ACTIVE` | Fully functional |
| `LOCKED` | Temporarily locked due to failed login attempts |
| `SUSPENDED` | Suspended by system due to fraud detection |
| `CLOSED` | User has requested account closure |

- Transitions between states are logged with reason and timestamp
- Only `ACTIVE` accounts can initiate or receive payments

---

### FR-11: Role and Permission Management

- Every user has one or more roles:
  - `ROLE_USER` — standard user, can transact
  - `ROLE_ADMIN` — internal admin, can view all users, suspend accounts
  - `ROLE_SUPPORT` — support agent, can view user details but not transact on their behalf
- Roles are embedded in the JWT token
- All PayPulse services trust the roles in the token — no need to call User Service on every request

---

### FR-12: Session Management

- User can see all active sessions (device, IP, location, last active time)
- User can terminate any individual session remotely
- Sessions idle for more than 30 minutes are automatically expired

---

### FR-13: Audit Trail

- Every significant user action must be logged:
  - Registration
  - Login / Logout
  - Password change
  - Profile update
  - Device addition / removal
  - Account status change
- Logs include: `userId`, `action`, `timestamp`, `IP address`, `deviceId`
- Audit logs are immutable

---

## Account State Transitions

```
PENDING_VERIFICATION
        │
        │ OTP verified
        ▼
      ACTIVE ◄──────────────────────┐
        │                           │
        │ 5 failed logins           │ Lock period expires
        ▼                           │
      LOCKED ──────────────────────►┘
        │
        │ Fraud detected
        ▼
    SUSPENDED
        │
        │ User requests closure
        ▼
      CLOSED
```

---

## Out of Scope (for now)

- Social login (Google, Apple sign-in)
- Biometric authentication
- Multi-factor authentication via authenticator apps (TOTP)
- Full Aadhaar eKYC API integration

---

*Document version: 1.0*
*Project: PayPulse — Distributed Real-Time Payment Processing Platform*
