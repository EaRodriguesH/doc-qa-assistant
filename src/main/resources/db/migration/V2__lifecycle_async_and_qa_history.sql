ALTER TABLE documents ADD COLUMN status VARCHAR(24) NOT NULL DEFAULT 'READY';
ALTER TABLE documents ADD COLUMN version INT NOT NULL DEFAULT 1;
ALTER TABLE documents ADD COLUMN raw_content TEXT NOT NULL DEFAULT '';
ALTER TABLE documents ADD COLUMN error_message VARCHAR(500);
ALTER TABLE documents ADD COLUMN updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE documents ADD COLUMN indexed_at TIMESTAMP WITH TIME ZONE;

CREATE INDEX idx_documents_status ON documents(status);

CREATE TABLE qa_history (
    id UUID PRIMARY KEY,
    question VARCHAR(500) NOT NULL,
    answered BOOLEAN NOT NULL,
    answer TEXT,
    refusal_reason VARCHAR(500),
    provider VARCHAR(80) NOT NULL,
    retrieval_strategy VARCHAR(32) NOT NULL,
    fallback_used BOOLEAN NOT NULL DEFAULT FALSE,
    top_score DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    latency_ms BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_qa_history_created ON qa_history(created_at DESC);

CREATE TABLE qa_history_citations (
    id UUID PRIMARY KEY,
    history_id UUID NOT NULL REFERENCES qa_history(id) ON DELETE CASCADE,
    citation_number INT NOT NULL,
    document_id UUID NOT NULL,
    document_title VARCHAR(180) NOT NULL,
    source_name VARCHAR(180) NOT NULL,
    chunk_index INT NOT NULL,
    score DOUBLE PRECISION NOT NULL,
    excerpt TEXT NOT NULL
);

CREATE INDEX idx_qa_history_citations_hist ON qa_history_citations(history_id, citation_number);
