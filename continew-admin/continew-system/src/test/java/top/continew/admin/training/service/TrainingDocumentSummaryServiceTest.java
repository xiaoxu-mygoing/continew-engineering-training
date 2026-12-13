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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.redisson.client.codec.StringCodec;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import top.continew.admin.training.service.TrainingDocumentSummaryService.Summary;

import java.time.Duration;

/**
 * 资料统计缓存的回退和事务行为。
 *
 * @author 工程实训小组
 * @since 4.2.0
 */
class TrainingDocumentSummaryServiceTest {

    private final RedissonClient redis = mock(RedissonClient.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final TrainingDocumentSummaryService service =
        new TrainingDocumentSummaryService(new TrainingDocumentSummaryQuery(jdbc, "", "", ""),
            new ObjectMapper(), redis);

    @Test
    void fallsBackToDatabaseWhenCacheIsUnavailable() {
        when(redis.getBucket(anyString(), eq(StringCodec.INSTANCE)))
            .thenThrow(new RedisException("测试连接失败"));
        Summary expected = new Summary(2, 120);
        when(jdbc.queryForObject(anyString(), ArgumentMatchers.<RowMapper<Summary>>any(),
            eq(8L), eq(5L)))
            .thenReturn(expected);

        assertEquals(expected, service.get(8L, 5L));
    }

    @Test
    @SuppressWarnings("unchecked")
    void invalidatesTheCorrectAccountOnlyAfterCommit() {
        RBucket<String> bucket = mock(RBucket.class);
        when(redis.<String>getBucket("training:document:summary:8:5", StringCodec.INSTANCE))
            .thenReturn(bucket);
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.invalidateAfterCommit(8L, 5L);
            verifyNoInteractions(redis);
            TransactionSynchronizationManager.getSynchronizations()
                .forEach(TransactionSynchronization::afterCommit);
            verify(bucket)
                .set(argThat(marker -> marker.startsWith("!")), eq(Duration.ofSeconds(30)));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
