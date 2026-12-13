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
import org.redisson.api.RBucket;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.redisson.client.codec.StringCodec;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * 缓存个人资料数量与原文件体积。
 *
 * @author 工程实训小组
 * @since 4.2.0
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class TrainingDocumentSummaryService {

    private static final Duration TTL = Duration.ofSeconds(30);
    private static final String STORE_IF_CURRENT = """
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            redis.call('SET', KEYS[1], ARGV[2], 'EX', ARGV[3])
            return 1
        """;

    private final TrainingDocumentSummaryQuery summaryQuery;
    private final ObjectMapper mapper;
    private final RedissonClient redis;

    public record Summary(long documentCount, long totalBytes) {
    }

    Summary get(long tenant, long owner) {
        String key = key(tenant, owner);
        String observed;
        try {
            RBucket<String> bucket = redis.getBucket(key, StringCodec.INSTANCE);
            observed = bucket.get();
            if (observed != null && !observed.startsWith("!")) {
                return mapper.readValue(observed, Summary.class);
            }
            if (observed == null) {
                observed = marker();
                if (!bucket.setIfAbsent(observed, TTL)) {
                    return summaryQuery.get(tenant, owner);
                }
            }
        } catch (RedisException | JsonProcessingException e) {
            log.debug("读取资料统计缓存失败，查询数据库", e);
            return summaryQuery.get(tenant, owner);
        }
        Summary summary = summaryQuery.get(tenant, owner);
        try {
            // A committed write installs a new marker, so an older query cannot refill the cache.
            redis.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_WRITE, STORE_IF_CURRENT,
                RScript.ReturnType.INTEGER, List.of(key), observed,
                mapper.writeValueAsString(summary),
                Long.toString(TTL.toSeconds()));
        } catch (RedisException | JsonProcessingException e) {
            log.debug("保存资料统计缓存失败", e);
        }
        return summary;
    }

    void invalidateAfterCommit(long tenant, long owner) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {

            @Override
            public void afterCommit() {
                try {
                    redis.getBucket(key(tenant, owner), StringCodec.INSTANCE).set(marker(), TTL);
                } catch (RedisException e) {
                    log.warn("更新资料统计缓存失败，旧统计将自动过期");
                }
            }
        });
    }

    private static String key(long tenant, long owner) {
        return "training:document:summary:" + tenant + ":" + owner;
    }

    private static String marker() {
        return "!" + UUID.randomUUID();
    }
}
