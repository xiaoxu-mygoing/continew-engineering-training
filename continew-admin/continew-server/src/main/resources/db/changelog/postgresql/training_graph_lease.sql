-- liquibase formatted sql

-- changeset training:graph-lease-1 dbms:postgresql
ALTER TABLE training_document ADD COLUMN graph_token VARCHAR(36);
ALTER TABLE training_document ADD COLUMN graph_due_at TIMESTAMP NULL;
ALTER TABLE training_document ADD COLUMN graph_attempts INTEGER NOT NULL DEFAULT 0;
CREATE INDEX idx_training_graph_due ON training_document(graph_state, graph_due_at);
