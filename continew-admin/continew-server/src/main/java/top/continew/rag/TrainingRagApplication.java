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

package top.continew.rag;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import top.continew.admin.training.service.TrainingRagStatistics;
import top.continew.admin.training.service.TrainingRagWorkerConfiguration;

import java.util.Arrays;
import java.util.Map;

/**
 * 使用同一发行包运行独立的 RAG 服务和 RMI 演示客户端。
 *
 * @author 工程实训小组
 * @since 4.2.0
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@Import(TrainingRagWorkerConfiguration.class)
@ImportAutoConfiguration({JacksonAutoConfiguration.class, DataSourceAutoConfiguration.class,
    DataSourceTransactionManagerAutoConfiguration.class, JdbcTemplateAutoConfiguration.class,
    TransactionAutoConfiguration.class, ServletWebServerFactoryAutoConfiguration.class,
    DispatcherServletAutoConfiguration.class, WebMvcAutoConfiguration.class})
public class TrainingRagApplication {

    /**
     * 根据显式启动参数运行独立服务或远程统计客户端。
     *
     * @param args 应用原始参数
     * @return 是否已处理启动
     */
    public static boolean launch(String[] args) {
        if (args.length == 0) {
            return false;
        }
        if ("--training-rag-worker".equals(args[0])) {
            var application = new SpringApplication(TrainingRagApplication.class);
            application.setDefaultProperties(Map.of("spring.config.name", "rag-worker",
                "training.rag.async", "true", "training.rag.worker-process", "true"));
            application.run(Arrays.copyOfRange(args, 1, args.length));
            return true;
        }
        if ("--training-rag-stats".equals(args[0])) {
            printRemoteStats(args);
            return true;
        }
        return false;
    }

    private static void printRemoteStats(String[] args) {
        if (args.length != 3) {
            throw new IllegalArgumentException("用法 --training-rag-stats <host> <port>");
        }
        try {
            long[] counts = TrainingRagStatistics.fetch(args[1], Integer.parseInt(args[2]));
            System.out.printf("pending=%d running=%d failed=%d%n", counts[0], counts[1], counts[2]);
        } catch (Exception e) {
            throw new IllegalStateException("RMI 索引统计调用失败", e);
        }
    }
}
