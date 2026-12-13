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

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Consumer;

/**
 * 发布必须在持有当前任务的事务中完成。
 *
 * @author 工程实训小组
 * @since 4.2.0
 */
class TrainingGraphIndexServiceTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final TrainingGraphIndexService service =
        new TrainingGraphIndexService(jdbc, new ObjectMapper(), mock(TrainingGraphWorker.class),
            transactions);
    private final TrainingGraphIndexService.Job job =
        new TrainingGraphIndexService.Job("doc", 2, 1, "token");

    private void prepare(int updated) {
        doAnswer(call -> {
            Consumer<TransactionStatus> action = call.getArgument(0);
            action.accept(mock(TransactionStatus.class));
            return null;
        }).when(transactions).executeWithoutResult(any());
        when(jdbc.update(contains("graph_token = ? AND graph_due_at > CURRENT_TIMESTAMP"),
            eq("doc"), eq(2), eq("token"))).thenReturn(updated);
    }

    @Test
    void staleWorkerCannotWriteOrEnqueueCleanup() {
        prepare(0);
        Runnable publish = mock(Runnable.class);
        service.publish(job, publish);
        verifyNoInteractions(publish);
        verify(jdbc).update(contains("version = ?"), eq("doc"), eq(2), eq("token"));
        org.mockito.Mockito.verifyNoMoreInteractions(jdbc);
    }

    @Test
    void publishesOnlyAfterClaimCheck() {
        prepare(1);
        Runnable publish = mock(Runnable.class);
        service.publish(job, publish);
        verify(publish).run();
    }

    @Test
    void propagatesWriteFailureToRollBackReady() {
        prepare(1);
        assertThrows(IllegalStateException.class, () -> service.publish(job, () -> {
            throw new IllegalStateException("offline");
        }));
    }
}
