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

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import top.continew.starter.core.exception.BusinessException;

import jakarta.annotation.PreDestroy;
import java.sql.Timestamp;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 用数据库租约协调多个图谱抽取实例。仅在发布阶段锁定当前资料版本。
 *
 * @author 工程实训小组
 * @since 4.2.0
 */
@Service
@Slf4j
@RequiredArgsConstructor
class TrainingGraphIndexService {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final TrainingGraphWorker worker;
    private final TransactionTemplate transactions;
    private final ScheduledExecutorService queue = Executors.newSingleThreadScheduledExecutor();

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (worker.configured()) {
            queue.scheduleWithFixedDelay(this::poll, 3, 2, TimeUnit.SECONDS);
        }
    }

    @PreDestroy
    void stop() {
        queue.shutdownNow();
    }

    private record Cleanup(long id, String documentId, int version) {
    }

    private static final int MAX_ATTEMPTS = 3;
    private static final String DUE = " graph_state = 'pending'"
        + " AND (graph_due_at IS NULL OR graph_due_at <= CURRENT_TIMESTAMP)";
    private static final String OWNED = " WHERE id = ? AND version = ? AND graph_state = 'pending'"
        + " AND graph_token = ? AND graph_due_at > CURRENT_TIMESTAMP";

    record Job(String id, int version, int attempts, String token) {
    }

    private void poll() {
        try {
            cleanup();
        } catch (RuntimeException e) {
            log.warn("图谱清理暂时不可用，将在下次轮询重试");
        }
        try {
            Job job = claim();
            if (job != null) {
                index(job);
            }
        } catch (RuntimeException e) {
            log.warn("图谱任务轮询异常，未完成的任务将在租约到期后重试");
        }
    }

    private void cleanup() {
        var retired = jdbc.query(
            "SELECT id, document_id, version FROM training_graph_cleanup ORDER BY id LIMIT 10",
            (r, i) -> new Cleanup(r.getLong(1), r.getString(2), r.getInt(3)));
        for (Cleanup item : retired) {
            // Older deployments could enqueue the winning instance's live version.
            Integer active = jdbc.queryForObject(
                "SELECT COUNT(*) FROM training_document WHERE id = ? AND version = ?",
                Integer.class, item.documentId(), item.version());
            if (Integer.valueOf(0).equals(active)) {
                worker.run(mapper.createObjectNode().put("op", "delete")
                    .put("documentId", item.documentId())
                    .put("version", item.version()), 60);
            }
            jdbc.update("DELETE FROM training_graph_cleanup WHERE id = ?", item.id());
        }
    }

    private Timestamp deadline(int seconds) {
        Timestamp now = jdbc.queryForObject("SELECT CURRENT_TIMESTAMP", Timestamp.class);
        return Timestamp.from(now.toInstant().plusSeconds(seconds));
    }

    Job claim() {
        var candidates = jdbc.query(
            "SELECT id, version, graph_attempts FROM training_document WHERE"
                + DUE + " ORDER BY updated_at, id LIMIT 1",
            (r, i) -> new Job(r.getString(1),
                r.getInt(2), r.getInt(3) + 1, UUID.randomUUID().toString()));
        if (candidates.isEmpty()) {
            return null;
        }
        Job job = candidates.get(0);
        if (job.attempts() > MAX_ATTEMPTS) {
            jdbc.update("UPDATE training_document SET graph_state = 'failed', graph_token = NULL,"
                + " graph_due_at = NULL, graph_error = '图谱任务多次中断，请重试'"
                + " WHERE id = ? AND version = ? AND graph_attempts >= ? AND" + DUE,
                job.id(), job.version(), MAX_ATTEMPTS);
            return null;
        }
        int changed = jdbc.update("UPDATE training_document SET graph_token = ?, graph_due_at = ?,"
            + " graph_attempts = graph_attempts + 1 WHERE id = ? AND version = ?"
            + " AND graph_attempts = ? AND" + DUE, job.token(), deadline(45), job.id(),
            job.version(), job.attempts() - 1);
        return changed == 1 ? job : null;
    }

    private boolean renew(Job job) {
        return jdbc.update("UPDATE training_document SET graph_due_at = ?" + OWNED,
            deadline(45), job.id(), job.version(), job.token()) == 1;
    }

    void publish(Job job, Runnable writeGraph) {
        transactions.executeWithoutResult(status -> {
            // This update locks the row. Ready becomes visible only after Neo4j acknowledges.
            int changed = jdbc.update("UPDATE training_document SET graph_state = 'ready',"
                + " graph_error = NULL, graph_token = NULL, graph_due_at = NULL" + OWNED,
                job.id(), job.version(), job.token());
            if (changed == 1) {
                writeGraph.run();
            }
        });
    }

    private void index(Job job) {
        var files = jdbc.query("SELECT file_name, file_content FROM training_document" + OWNED,
            (r, i) -> mapper.createObjectNode().put("op", "prepare")
                .put("documentId", job.id()).put("version", job.version())
                .put("fileName", r.getString(1)).put("file", r.getBytes(2)),
            job.id(), job.version(), job.token());
        if (files.isEmpty()) {
            return;
        }
        try {
            worker.build(files.get(0), () -> renew(job), write -> publish(job, write));
        } catch (RuntimeException e) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            boolean retry = job.attempts() < MAX_ATTEMPTS;
            String message = e instanceof BusinessException ? e.getMessage() : "图谱抽取失败，请重试";
            jdbc.update("UPDATE training_document SET graph_state = ?, graph_error = ?,"
                + " graph_token = NULL, graph_due_at = ?" + OWNED, retry ? "pending" : "failed",
                retry ? null : message, retry ? deadline(5 * job.attempts()) : null,
                job.id(), job.version(), job.token());
            log.warn("图谱任务 {} v{} 第 {} 次处理未完成", job.id(), job.version(), job.attempts());
        }
    }
}
