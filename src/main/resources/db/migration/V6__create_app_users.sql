CREATE TABLE app_users (
    username VARCHAR(64) PRIMARY KEY,
    password_hash VARCHAR(100) NOT NULL,
    account_id VARCHAR(32) REFERENCES accounts (account_id),
    "role" VARCHAR(16) NOT NULL CHECK ("role" IN ('CUSTOMER', 'ADMIN')),
    enabled BOOLEAN NOT NULL DEFAULT TRUE
);
