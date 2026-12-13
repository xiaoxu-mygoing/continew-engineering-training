/*
 * Copyright (c) 2022-present Charles7c Authors. All Rights Reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package top.continew.admin.training.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * 通过数据库持久化待发布任务及消费者状态。
 *
 * @author 工程实训小组
 * @since 4.2.0
 */
@Repository
@RequiredArgsConstructor
class TrainingRagJobs {

    static final int MAX_ATTEMPTS = 3;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    record Message(String jobId, String documentId, int version, String type) {
    }

    record Job(String id, String documentId, int version, String state, int attempts,
        String token, String error) {

        Message message() {
            return new Message(id, documentId, version, "build");
        }
    }

    record Source(String name, byte[] content) {
    }

    record Counts(long pending, long running, long failed) {
    }

    private static final String SELECT = "SELECT id, document_id, document_version, state,"
        + " attempts, run_token, error_message FROM training_rag_job";

    // The caller locks or updates the document in the same upload/retry transaction.
    void enqueue(String documentId, int version) {
        String id = documentId + ":" + version;
        Job job = find(id);
        if (job == null) {
            jdbc.update("INSERT INTO training_rag_job (id, document_id, document_version, state)"
                + " VALUES (?, ?, ?, 'queued')", id, documentId, version);
        } else if (!"queued".equals(job.state()) && !"sent".equals(job.state())
            && !"running".equals(job.state())) {
            jdbc.update("UPDATE training_rag_job SET state = 'queued', attempts = 0,"
                + " run_token = NULL, due_at = CURRENT_TIMESTAMP, error_message = NULL WHERE id = ?",
                id);
        }
    }

    void seedPending() {
        var documents = jdbc.query("SELECT d.id, d.version FROM training_document d"
            + " WHERE d.index_state = 'pending' AND NOT EXISTS (SELECT 1 FROM training_rag_job j"
            + " WHERE j.id = CONCAT(d.id, ':', d.version) AND j.state IN ('queued','sent','running'))"
            + " LIMIT 20", (rs, n) -> new Message("", rs.getString(1), rs.getInt(2), "build"));
        for (Message doc : documents) {
            transactions.executeWithoutResult(status -> {
                if (isPending(doc.documentId(), doc.version())) {
                    enqueue(doc.documentId(), doc.version());
                }
            });
        }
    }

    List<Job> due() {
        return jdbc.query(SELECT + " WHERE state IN ('queued','running')"
            + " AND due_at <= CURRENT_TIMESTAMP ORDER BY due_at, id LIMIT 20",
            TrainingRagJobs::read);
    }

    void sent(Job job) {
        jdbc.update("UPDATE training_rag_job SET state = 'sent', run_token = NULL WHERE id = ?"
            + " AND state = ? AND attempts = ? AND due_at <= CURRENT_TIMESTAMP", job.id(),
            job.state(), job.attempts());
    }

    Job find(String id) {
        return jdbc.query(SELECT + " WHERE id = ?", TrainingRagJobs::read, id)
            .stream().findFirst().orElse(null);
    }

    Job claim(Message message) {
        return transactions.execute(status -> {
            boolean pending = isPending(message.documentId(), message.version());
            Job job = lockJob(message.jobId());
            if (job == null || !job.message().equals(message)) {
                return null;
            }
            if (!pending) {
                jdbc.update("UPDATE training_rag_job SET state = 'obsolete', run_token = NULL"
                    + " WHERE id = ? AND state IN ('queued','sent','running')", job.id());
                return null;
            }
            if (job.attempts() >= MAX_ATTEMPTS) {
                int changed = jdbc.update("UPDATE training_rag_job SET state = 'failed',"
                    + " error_message = ?, run_token = NULL WHERE id = ? AND "
                    + "(state = 'sent' OR (state IN ('queued','running')"
                    + " AND due_at <= CURRENT_TIMESTAMP))", "索引多次中断，请重试", job.id());
                if (changed == 1) {
                    updateDocument(job, "failed", "索引多次中断，请重试");
                }
                return null;
            }
            String token = UUID.randomUUID().toString();
            int changed = jdbc.update("UPDATE training_rag_job SET state = 'running',"
                + " attempts = attempts + 1, run_token = ?, due_at = ?, error_message = NULL"
                + " WHERE id = ? AND (state = 'sent' OR (state IN ('queued','running')"
                + " AND due_at <= CURRENT_TIMESTAMP))", token, LocalDateTime.now().plusMinutes(20),
                job.id());
            return changed == 1 ? find(job.id()) : null;
        });
    }

    void recoverInterrupted() {
        jdbc.update("UPDATE training_rag_job SET state = 'queued',"
            + "run_token = NULL, due_at = CURRENT_TIMESTAMP WHERE state = 'running'");
    }

    Source source(Job job) {
        return jdbc.query("SELECT file_name, file_content FROM training_document WHERE id = ?"
            + " AND version = ? AND index_state = 'pending'",
            (rs, n) -> new Source(rs.getString(1), rs.getBytes(2)), job.documentId(), job.version())
            .stream().findFirst().orElse(null);
    }

    void finish(Job job, String error, BooleanSupplier publishIndex) {
        transactions.executeWithoutResult(status -> {
            boolean pending = isPending(job.documentId(), job.version());
            Job active = lockJob(job.id());
            if (active == null || !job.token().equals(active.token())) {
                return;
            }
            if (!pending) {
                setState(job, "obsolete", null, LocalDateTime.now());
            } else if (error == null && publishIndex.getAsBoolean()) {
                updateDocument(job, "ready", null);
                setState(job, "ready", null, LocalDateTime.now());
            } else {
                String reason = error == null ? "无法保存索引，请重试" : error;
                if (job.attempts() < MAX_ATTEMPTS) {
                    setState(job, "queued", reason, LocalDateTime.now().plusSeconds(5));
                } else {
                    updateDocument(job, "failed", reason);
                    setState(job, "failed", reason, LocalDateTime.now());
                }
            }
        });
    }

    Counts counts() {
        return jdbc.queryForObject("SELECT"
            + " COUNT(CASE WHEN state IN ('queued','sent') THEN 1 END),"
            + " COUNT(CASE WHEN state = 'running' THEN 1 END),"
            + " COUNT(CASE WHEN state = 'failed' THEN 1 END) FROM training_rag_job",
            (rs, n) -> new Counts(rs.getLong(1), rs.getLong(2), rs.getLong(3)));
    }

    private boolean isPending(String id, int version) {
        return !jdbc.query("SELECT id FROM training_document WHERE id = ? AND version = ?"
            + " AND index_state = 'pending' FOR UPDATE", (rs, n) -> rs.getString(1), id, version)
            .isEmpty();
    }

    private Job lockJob(String id) {
        return jdbc.query(SELECT + " WHERE id = ? FOR UPDATE", TrainingRagJobs::read, id)
            .stream().findFirst().orElse(null);
    }

    private void updateDocument(Job job, String state, String error) {
        jdbc.update("UPDATE training_document SET index_state = ?, index_error = ?"
            + " WHERE id = ? AND version = ? AND index_state = 'pending'", state, error,
            job.documentId(), job.version());
    }

    private void setState(Job job, String state, String error, LocalDateTime due) {
        jdbc.update("UPDATE training_rag_job SET state = ?, run_token = NULL, error_message = ?,"
            + " due_at = ? WHERE id = ? AND run_token = ?", state, error, due, job.id(),
            job.token());
    }

    private static Job read(ResultSet rs, int row) throws SQLException {
        return new Job(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getString(4),
            rs.getInt(5),
            rs.getString(6), rs.getString(7));
    }
}
