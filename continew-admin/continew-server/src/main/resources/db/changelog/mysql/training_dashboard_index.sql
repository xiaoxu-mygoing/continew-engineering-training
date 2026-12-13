-- liquibase formatted sql

-- changeset training:dashboard-covering-index-mysql-1 dbms:mysql
CREATE INDEX idx_training_document_dashboard
    ON training_document (tenant_id, owner_id, file_size, index_state, graph_state, file_name);
-- rollback DROP INDEX idx_training_document_dashboard ON training_document;
