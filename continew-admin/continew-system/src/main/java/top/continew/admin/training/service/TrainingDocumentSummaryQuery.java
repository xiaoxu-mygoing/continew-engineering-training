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

import com.zaxxer.hikari.HikariDataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import top.continew.admin.training.service.TrainingDocumentSummaryService.Summary;

import jakarta.annotation.PreDestroy;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * 在 MySQL 从库追上主库后读取资料统计。
 *
 * @author xiaoxu-mygoing
 * @since 4.2.0
 */
@Component
@Slf4j
class TrainingDocumentSummaryQuery {

    private static final String SUMMARY_SQL = "SELECT COUNT(*), COALESCE(SUM(file_size), 0)"
        + " FROM training_document WHERE tenant_id = ? AND owner_id = ?";
    private static final String SOURCE_GTIDS_SQL =
        "SELECT IF(@@GLOBAL.gtid_mode = 'ON' AND @@GLOBAL.log_bin, @@GLOBAL.gtid_executed, '')";
    private static final String REPLICA_CAUGHT_UP_SQL = "SELECT @@GLOBAL.super_read_only"
        + " AND @@GLOBAL.gtid_mode = 'ON' AND GTID_SUBSET(?, @@GLOBAL.gtid_executed)";

    private final JdbcTemplate primary;
    private final HikariDataSource replicaPool;
    private final JdbcTemplate replica;

    TrainingDocumentSummaryQuery(JdbcTemplate primary,
        @Value("${training.read-replica.url:}") String url,
        @Value("${training.read-replica.username:}") String username,
        @Value("${training.read-replica.password:}") String password) {
        this.primary = primary;
        if (url.isBlank()) {
            replicaPool = null;
            replica = null;
            return;
        }
        replicaPool = new HikariDataSource();
        replicaPool.setPoolName("training-summary-replica");
        replicaPool.setJdbcUrl(url);
        replicaPool.setUsername(username);
        replicaPool.setPassword(password);
        replicaPool.setReadOnly(true);
        replicaPool.setMinimumIdle(0);
        replicaPool.setMaximumPoolSize(4);
        replicaPool.setConnectionTimeout(1000);
        replicaPool.setValidationTimeout(500);
        replicaPool.setInitializationFailTimeout(-1);
        replicaPool.addDataSourceProperty("connectTimeout", 800);
        replicaPool.addDataSourceProperty("socketTimeout", 1500);
        replica = new JdbcTemplate(replicaPool);
    }

    Summary get(long tenant, long owner) {
        if (replica != null && !TransactionSynchronizationManager.isActualTransactionActive()) {
            try {
                String gtids = primary.queryForObject(SOURCE_GTIDS_SQL, String.class);
                if (gtids != null && !gtids.isBlank()) {
                    Summary summary = replica.execute(
                        (ConnectionCallback<Summary>) connection -> readIfCaughtUp(connection,
                            gtids, tenant, owner));
                    if (summary != null) {
                        return summary;
                    }
                }
            } catch (DataAccessException e) {
                log.debug("从库不可用，使用主库查询资料统计", e);
            }
        }
        return primary.queryForObject(SUMMARY_SQL,
            (row, n) -> new Summary(row.getLong(1), row.getLong(2)), tenant, owner);
    }

    private Summary readIfCaughtUp(Connection connection, String gtids, long tenant, long owner)
        throws SQLException {
        try (var statement = connection.prepareStatement(REPLICA_CAUGHT_UP_SQL)) {
            statement.setString(1, gtids);
            try (var result = statement.executeQuery()) {
                if (!result.next() || !result.getBoolean(1)) {
                    return null;
                }
            }
        }
        try (var statement = connection.prepareStatement(SUMMARY_SQL)) {
            statement.setLong(1, tenant);
            statement.setLong(2, owner);
            try (var result = statement.executeQuery()) {
                result.next();
                return new Summary(result.getLong(1), result.getLong(2));
            }
        }
    }

    @PreDestroy
    void closeReplica() {
        if (replicaPool != null) {
            replicaPool.close();
        }
    }
}
