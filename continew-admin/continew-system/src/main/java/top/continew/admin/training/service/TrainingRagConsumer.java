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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 单实例索引消费者。索引构建、发布和清理在同一任务线程执行。
 *
 * @author 工程实训小组
 * @since 4.2.0
 */
@Slf4j
@RequiredArgsConstructor
class TrainingRagConsumer {

    private final TrainingRagBroker broker;
    private final TrainingRagJobs jobs;
    private final TrainingRagWorker worker;
    private final TrainingVectorStore store;
    private final ObjectMapper mapper;
    private FileChannel lockFile;
    private FileLock lock;
    private boolean recovered;
    private boolean unavailable;
    private long nextStagingSweep;

    @PostConstruct
    void acquireIndexVolume() throws IOException {
        if (!store.configured() || !worker.configured()) {
            throw new IllegalStateException("请配置普通 RAG 服务的索引目录和 Python 运行环境");
        }
        Files.createDirectories(store.directory());
        lockFile = FileChannel.open(store.directory().resolve(".rag-worker.lock"),
            StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        lock = lockFile.tryLock();
        if (lock == null) {
            lockFile.close();
            throw new IllegalStateException("这个索引目录已有普通 RAG 服务正在使用");
        }
    }

    @PreDestroy
    void releaseIndexVolume() throws IOException {
        if (lock != null) {
            lock.release();
        }
        if (lockFile != null) {
            lockFile.close();
        }
    }

    @Scheduled(initialDelay = 1000, fixedDelay = 1000)
    void consume() {
        try {
            if (!recovered) {
                jobs.recoverInterrupted();
                recovered = true;
            }
            long now = System.nanoTime();
            if (nextStagingSweep == 0 || now - nextStagingSweep >= 0) {
                // A Python child of a forcibly stopped worker may leave its staging file late.
                store.purgeStaging();
                nextStagingSweep = now + TimeUnit.SECONDS.toNanos(30);
            }
            store.purge();
            try (var channel = broker.open()) {
                var delivery = channel.basicGet(broker.queue(), false);
                if (delivery != null) {
                    process(delivery.getBody());
                    channel.basicAck(delivery.getEnvelope().getDeliveryTag(), false);
                }
            }
            if (unavailable) {
                log.info("索引任务消费已恢复");
            }
            unavailable = false;
        } catch (IOException | TimeoutException | RuntimeException e) {
            if (!unavailable) {
                log.warn("索引服务暂时无法领取任务，等待恢复");
            }
            unavailable = true;
        }
    }

    private void process(byte[] payload) throws IOException {
        if (payload.length > 1024) {
            return;
        }
        TrainingRagJobs.Message message;
        try {
            message = mapper.readValue(payload, TrainingRagJobs.Message.class);
        } catch (JsonProcessingException e) {
            log.warn("已忽略格式错误的索引消息");
            return;
        }
        if (message == null || message.documentId() == null
            || !message.documentId().matches("[0-9a-f-]{36}") || message.version() < 1
            || !("build".equals(message.type())
                && (message.documentId() + ":" + message.version()).equals(message.jobId()))) {
            log.warn("已忽略字段无效的索引消息");
            return;
        }
        var job = jobs.claim(message);
        if (job != null) {
            build(job);
        }
    }

    private void build(TrainingRagJobs.Job job) {
        long started = System.nanoTime();
        try {
            String error = buildStagingIndex(job);
            if (!Thread.currentThread().isInterrupted()) {
                jobs.finish(job, error, () -> store.publish(job));
                var result = jobs.find(job.id());
                if (result != null) {
                    log.info("索引任务 {} 完成第 {} 次处理，状态 {}，耗时 {} ms", job.id(),
                        job.attempts(), result.state(), (System.nanoTime() - started) / 1_000_000);
                }
            }
        } finally {
            store.discard(job);
        }
    }

    private String buildStagingIndex(TrainingRagJobs.Job job) {
        var source = jobs.source(job);
        if (source == null) {
            return "资料已删除或替换";
        }
        try {
            worker.run(
                mapper.createObjectNode().put("op", "index").put("documentId", job.documentId())
                    .put("version", job.version()).put("fileName", source.name())
                    .put("file", source.content()).put("stagingToken", job.token()),
                900);
            return null;
        } catch (RuntimeException e) {
            return "索引构建失败，请检查资料和本地模型后重试";
        }
    }
}
