CREATE TABLE escalations (
    escalation_id VARCHAR(36) PRIMARY KEY,
    account_id VARCHAR(32) NOT NULL REFERENCES accounts(account_id),
    username VARCHAR(64) NOT NULL,
    conversation_id VARCHAR(255) NOT NULL,
    reason VARCHAR(300),
    summary TEXT,
    status VARCHAR(16) NOT NULL CHECK (status IN ('OPEN', 'RESOLVED')),
    created_at TIMESTAMPTZ NOT NULL,
    resolved_at TIMESTAMPTZ,
    resolved_by VARCHAR(64)
);

CREATE UNIQUE INDEX escalations_one_open_per_conversation_idx
    ON escalations (conversation_id) WHERE status = 'OPEN';
CREATE INDEX escalations_status_created_at_idx ON escalations (status, created_at);
