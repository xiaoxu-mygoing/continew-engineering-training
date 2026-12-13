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
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;

/**
 * 管理普通 RAG 的版本化索引文件。
 *
 * @author 工程实训小组
 * @since 4.2.0
 */
@Component
@Slf4j
@RequiredArgsConstructor
class TrainingVectorStore {

    private final JdbcTemplate jdbc;
    @Value("${TRAINING_RAG_HOME:}")
    private String home;

    record Retired(long id, String documentId, int version) {
    }

    boolean configured() {
        return !home.isBlank();
    }

    Path directory() {
        return Path.of(home).resolve("index");
    }

    private Path index(String id, int version) {
        if (!id.matches("[0-9a-f-]{36}") || version < 1) {
            throw new IllegalArgumentException("无效的资料索引编号");
        }
        return directory().resolve(id + "-v" + version + ".sqlite3");
    }

    private Path stage(TrainingRagJobs.Job job) {
        Path index = index(job.documentId(), job.version());
        return index.resolveSibling(index.getFileName() + "." + job.token() + ".stage");
    }

    boolean publish(TrainingRagJobs.Job job) {
        try {
            Files.move(stage(job), index(job.documentId(), job.version()),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException e) {
            log.warn("无法发布索引任务 {}", job.id());
            return false;
        }
    }

    void discard(TrainingRagJobs.Job job) {
        try {
            Path stage = stage(job);
            Files.deleteIfExists(stage);
            deleteMatching(stage.getFileName() + ".*.building");
        } catch (IOException e) {
            log.warn("暂时无法清理索引任务 {} 的临时文件", job.id());
        }
    }

    void purgeStaging() throws IOException {
        deleteMatching("*.sqlite3.*.stage*");
    }

    void purge() {
        if (!configured()) {
            return;
        }
        var jobs = jdbc.query("SELECT id, document_id, version FROM training_vector_cleanup"
            + " WHERE next_attempt_at <= CURRENT_TIMESTAMP ORDER BY next_attempt_at, id LIMIT 10",
            (row, n) -> new Retired(row.getLong(1), row.getString(2), row.getInt(3)));
        for (Retired job : jobs) {
            try {
                Path index = index(job.documentId(), job.version());
                Files.deleteIfExists(index);
                for (String suffix : new String[] {"-journal", "-wal", "-shm"}) {
                    Files.deleteIfExists(index.resolveSibling(index.getFileName() + suffix));
                }
                deleteMatching(index.getFileName() + ".*.stage*");
                jdbc.update("DELETE FROM training_vector_cleanup WHERE id = ?", job.id());
            } catch (IOException | IllegalArgumentException | SecurityException e) {
                jdbc.update("UPDATE training_vector_cleanup SET next_attempt_at = ? WHERE id = ?",
                    LocalDateTime.now().plusSeconds(15), job.id());
                log.warn("旧版向量索引暂时无法清理，等待重试");
            }
        }
    }

    private void deleteMatching(String pattern) throws IOException {
        if (!Files.isDirectory(directory())) {
            return;
        }
        try (var files = Files.newDirectoryStream(directory(), pattern)) {
            for (Path file : files) {
                Files.deleteIfExists(file);
            }
        }
    }
}
