CREATE TABLE semantic_cache (
    id UUID PRIMARY KEY,
    question TEXT NOT NULL,
    answer TEXT NOT NULL,
    embedding vector(768) NOT NULL,
    cache_version VARCHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    hit_count INTEGER NOT NULL DEFAULT 0,
    last_hit_at TIMESTAMPTZ
);

CREATE INDEX semantic_cache_embedding_idx
    ON semantic_cache USING HNSW (embedding vector_cosine_ops);

CREATE INDEX semantic_cache_expires_at_idx ON semantic_cache (expires_at);
