CREATE TABLE tool_audit_log (
    id BIGSERIAL PRIMARY KEY,
    occurred_at TIMESTAMPTZ NOT NULL,
    username VARCHAR(64),
    account_id VARCHAR(32),
    conversation_id VARCHAR(255),
    tool_name VARCHAR(100) NOT NULL,
    arguments TEXT NOT NULL,
    success BOOLEAN NOT NULL,
    result_message TEXT,
    duration_ms BIGINT NOT NULL
);

CREATE INDEX tool_audit_log_conversation_id_occurred_at_idx ON tool_audit_log (conversation_id, occurred_at);
CREATE INDEX tool_audit_log_account_id_occurred_at_idx ON tool_audit_log (account_id, occurred_at);
