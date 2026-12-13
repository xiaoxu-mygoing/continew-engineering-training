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
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import top.continew.starter.core.exception.BusinessException;

import java.util.concurrent.Semaphore;

/**
 * 独立 RAG 服务的内部检索入口。
 *
 * @author 工程实训小组
 * @since 4.2.0
 */
@RestController
@RequiredArgsConstructor
@ConditionalOnProperty(name = "training.rag.worker-process", havingValue = "true")
class TrainingRagQueryEndpoint {

    private final TrainingRagWorker worker;
    private final Semaphore slot = new Semaphore(1);

    @PostMapping("/internal/rag/query")
    ResponseEntity<JsonNode> query(@RequestBody JsonNode request) {
        String operation = request.path("op").asText();
        if (!"ask".equals(operation) && !"search".equals(operation)) {
            return ResponseEntity.badRequest().build();
        }
        if (!slot.tryAcquire()) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        }
        try {
            int timeout = "search".equals(operation) ? 75 : 255;
            return ResponseEntity.ok(worker.run(request, timeout));
        } catch (BusinessException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        } finally {
            slot.release();
        }
    }
}
