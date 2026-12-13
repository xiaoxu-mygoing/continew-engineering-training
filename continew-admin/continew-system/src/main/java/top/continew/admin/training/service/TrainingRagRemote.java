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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import top.continew.starter.core.exception.BusinessException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * 从主应用调用独立部署的普通 RAG 服务。
 *
 * @author 工程实训小组
 * @since 4.2.0
 */
@Component
@RequiredArgsConstructor
class TrainingRagRemote {

    static final String SERVICE_KEY = "X-Training-Rag-Key";
    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper mapper;
    private final TrainingRagWorker local;
    @Value("${training.rag.async:false}")
    private boolean enabled;
    @Value("${TRAINING_RAG_SERVICE_URL:}")
    private String endpoint;
    @Value("${TRAINING_RAG_SERVICE_KEY:}")
    private String key;

    JsonNode run(JsonNode data, int timeout) {
        if (!enabled) {
            return local.run(data, timeout);
        }
        if (endpoint.isBlank() || key.isBlank()) {
            throw new BusinessException("普通 RAG 服务地址或访问凭据未配置");
        }
        try {
            HttpRequest request =
                HttpRequest.newBuilder(URI.create(endpoint).resolve("/internal/rag/query"))
                    .timeout(Duration.ofSeconds(timeout + 5L))
                    .header(SERVICE_KEY, key).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(data)))
                    .build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() == 200) {
                return mapper.readTree(response.body());
            }
            if (response.statusCode() == 429) {
                throw new BusinessException("普通 RAG 正在处理其他问题，请稍后重试");
            }
            throw new BusinessException("普通 RAG 处理失败，请稍后重试");
        } catch (IOException e) {
            throw new BusinessException("普通 RAG 服务暂时不可用");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException("问答处理已中断");
        }
    }
}
