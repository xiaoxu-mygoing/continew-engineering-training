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

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URISyntaxException;
import java.security.KeyManagementException;
import java.security.NoSuchAlgorithmException;
import java.util.concurrent.TimeoutException;

/**
 * 专用 RabbitMQ 连接和索引队列。
 *
 * @author 工程实训小组
 * @since 4.2.0
 */
@Component
@ConditionalOnProperty(name = "training.rag.async", havingValue = "true")
class TrainingRagBroker {

    private final ConnectionFactory factory = new ConnectionFactory();
    private final String queue;
    private Connection connection;

    TrainingRagBroker(@Value("${TRAINING_RAG_BROKER_URI}") String address,
        @Value("${TRAINING_RAG_QUEUE:continew.training.rag}") String queue)
        throws URISyntaxException, KeyManagementException, NoSuchAlgorithmException {
        factory.setUri(address);
        factory.setConnectionTimeout(3000);
        factory.setAutomaticRecoveryEnabled(false);
        this.queue = queue;
    }

    synchronized Channel open() throws IOException, TimeoutException {
        if (connection == null || !connection.isOpen()) {
            connection = factory.newConnection("continew-training-rag");
        }
        Channel channel = connection.createChannel();
        try {
            channel.queueDeclare(queue, true, false, false, null);
            return channel;
        } catch (IOException | RuntimeException e) {
            channel.abort();
            throw e;
        }
    }

    String queue() {
        return queue;
    }

    @PreDestroy
    synchronized void close() {
        if (connection != null) {
            connection.abort();
        }
    }
}
