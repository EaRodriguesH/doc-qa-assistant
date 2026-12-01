CREATE TABLE documents (
    id UUID PRIMARY KEY,
    title VARCHAR(180) NOT NULL,
    source_name VARCHAR(180) NOT NULL,
    content_hash VARCHAR(64) NOT NULL UNIQUE,
    char_count INT NOT NULL,
    chunk_count INT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE document_chunks (
    id UUID PRIMARY KEY,
    document_id UUID NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
    chunk_index INT NOT NULL,
    start_offset INT NOT NULL,
    end_offset INT NOT NULL,
    content TEXT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    UNIQUE (document_id, chunk_index)
);

CREATE INDEX idx_document_chunks_doc ON document_chunks(document_id, chunk_index);
