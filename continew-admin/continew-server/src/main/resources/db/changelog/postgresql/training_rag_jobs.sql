-- liquibase formatted sql

-- changeset training:rag-jobs-1 dbms:postgresql
CREATE TABLE training_rag_job (
    id VARCHAR(48) PRIMARY KEY,
    document_id VARCHAR(36) NOT NULL,
    document_version INTEGER NOT NULL,
    state VARCHAR(12) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    run_token VARCHAR(36),
    due_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    error_message VARCHAR(255)
);
CREATE INDEX idx_training_rag_job_due ON training_rag_job(state, due_at);
