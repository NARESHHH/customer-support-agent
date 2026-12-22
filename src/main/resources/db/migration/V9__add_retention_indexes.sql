CREATE INDEX tool_audit_log_occurred_at_idx ON tool_audit_log (occurred_at);

CREATE INDEX ticket_drafts_draft_expires_at_idx
    ON ticket_drafts (expires_at)
    WHERE status = 'DRAFT';
