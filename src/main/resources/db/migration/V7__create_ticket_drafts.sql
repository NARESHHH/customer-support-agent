CREATE TABLE ticket_drafts (
    draft_id VARCHAR(36) PRIMARY KEY,
    account_id VARCHAR(32) NOT NULL REFERENCES accounts (account_id),
    username VARCHAR(64) NOT NULL,
    conversation_id VARCHAR(255) NOT NULL,
    category VARCHAR(80) NOT NULL,
    description TEXT NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('DRAFT', 'CONFIRMED')),
    ticket_id VARCHAR(36) REFERENCES tickets (ticket_id),
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX ticket_drafts_account_id_created_at_idx ON ticket_drafts (account_id, created_at);

ALTER TABLE tickets
    ADD COLUMN created_by VARCHAR(64),
    ADD COLUMN conversation_id VARCHAR(255);
