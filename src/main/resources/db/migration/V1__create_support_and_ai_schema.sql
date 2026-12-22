CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS hstore;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

CREATE TABLE accounts (
    account_id VARCHAR(32) PRIMARY KEY,
    customer_name VARCHAR(120) NOT NULL,
    plan_name VARCHAR(100) NOT NULL,
    service_status VARCHAR(24) NOT NULL,
    zip_code VARCHAR(10) NOT NULL
);

CREATE TABLE invoices (
    invoice_id VARCHAR(32) PRIMARY KEY,
    account_id VARCHAR(32) NOT NULL REFERENCES accounts (account_id),
    due_date DATE NOT NULL,
    amount_due NUMERIC(10, 2) NOT NULL,
    status VARCHAR(24) NOT NULL
);

CREATE INDEX invoices_account_id_due_date_idx ON invoices (account_id, due_date DESC);

CREATE TABLE outages (
    outage_id VARCHAR(32) PRIMARY KEY,
    zip_code VARCHAR(10) NOT NULL,
    summary VARCHAR(300) NOT NULL,
    status VARCHAR(24) NOT NULL,
    estimated_resolution TIMESTAMP NOT NULL
);

CREATE INDEX outages_zip_code_status_idx ON outages (zip_code, status);

CREATE TABLE tickets (
    ticket_id VARCHAR(36) PRIMARY KEY,
    account_id VARCHAR(32) NOT NULL REFERENCES accounts (account_id),
    category VARCHAR(80) NOT NULL,
    description TEXT NOT NULL,
    status VARCHAR(24) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE kb_documents (
    source_filename VARCHAR(255) PRIMARY KEY,
    content_hash CHAR(64) NOT NULL,
    chunk_count INTEGER NOT NULL,
    ingested_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE SPRING_AI_CHAT_MEMORY (
    conversation_id VARCHAR(36) NOT NULL,
    content TEXT NOT NULL,
    type VARCHAR(10) NOT NULL CHECK (type IN ('USER', 'ASSISTANT', 'SYSTEM', 'TOOL')),
    "timestamp" TIMESTAMP NOT NULL,
    sequence_id BIGINT NOT NULL
);

CREATE INDEX SPRING_AI_CHAT_MEMORY_CONVERSATION_ID_TIMESTAMP_IDX
    ON SPRING_AI_CHAT_MEMORY (conversation_id, "timestamp");

CREATE INDEX SPRING_AI_CHAT_MEMORY_CONVERSATION_ID_SEQUENCE_ID_IDX
    ON SPRING_AI_CHAT_MEMORY (conversation_id, sequence_id);

CREATE TABLE vector_store (
    id UUID PRIMARY KEY,
    content TEXT,
    metadata JSON,
    embedding VECTOR(768)
);

CREATE INDEX vector_store_embedding_idx
    ON vector_store USING HNSW (embedding vector_cosine_ops);
