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
import com.rabbitmq.client.MessageProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.concurrent.TimeoutException;

/**
 * 将已提交的索引任务可靠投递到 RabbitMQ。
 *
 * @author 工程实训小组
 * @since 4.2.0
 */
@Component
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name = "training.rag.async", havingValue = "true")
class TrainingRagPublisher {

    private final TrainingRagJobs jobs;
    private final TrainingRagBroker broker;
    private final ObjectMapper mapper;
    private boolean unavailable;

    @Scheduled(initialDelay = 2000, fixedDelay = 2000)
    void publish() {
        try {
            jobs.seedPending();
            var pending = jobs.due();
            if (pending.isEmpty()) {
                return;
            }
            try (var channel = broker.open()) {
                channel.confirmSelect();
                for (var job : pending) {
                    channel.basicPublish("", broker.queue(),
                        MessageProperties.PERSISTENT_TEXT_PLAIN,
                        mapper.writeValueAsBytes(job.message()));
                    channel.waitForConfirmsOrDie(3000);
                    jobs.sent(job);
                }
                if (unavailable) {
                    log.info("索引队列投递已恢复");
                }
                unavailable = false;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | TimeoutException | RuntimeException e) {
            if (!unavailable) {
                log.warn("索引任务暂时无法投递，已保存在数据库");
            }
            unavailable = true;
        }
    }
}
