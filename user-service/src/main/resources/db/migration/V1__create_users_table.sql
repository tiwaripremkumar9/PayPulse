CREATE TABLE users (
    paypulse_id           UUID PRIMARY KEY,
    full_name             VARCHAR(255) NOT NULL,
    email                 VARCHAR(255) NOT NULL,
    password              VARCHAR(255) NOT NULL,
    mobile_number         VARCHAR(20)  NOT NULL,
    account_status        VARCHAR(30)  NOT NULL,
    kyc_status            VARCHAR(30)  NOT NULL,
    otp                   VARCHAR(10),
    otp_expires_at        TIMESTAMP,
    otp_attempts          INTEGER      NOT NULL DEFAULT 0,
    user_create_tsp       TIMESTAMP    NOT NULL,
    user_update_tsp       TIMESTAMP    NOT NULL,
    last_login_at         TIMESTAMP,
    failed_login_attempts INTEGER      NOT NULL DEFAULT 0,
    locked_until          TIMESTAMP,

    CONSTRAINT uq_users_email          UNIQUE (email),
    CONSTRAINT uq_users_mobile_number  UNIQUE (mobile_number)
);

CREATE TABLE user_roles (
    user_id UUID        NOT NULL,
    role    VARCHAR(30) NOT NULL,

    CONSTRAINT fk_user_roles_user FOREIGN KEY (user_id) REFERENCES users (paypulse_id) ON DELETE CASCADE,
    CONSTRAINT pk_user_roles PRIMARY KEY (user_id, role)
);
