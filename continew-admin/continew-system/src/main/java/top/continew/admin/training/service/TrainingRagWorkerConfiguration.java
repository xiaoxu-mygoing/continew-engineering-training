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

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.ws.config.annotation.EnableWs;
import org.springframework.ws.transport.http.MessageDispatcherServlet;
import org.springframework.ws.wsdl.wsdl11.SimpleWsdl11Definition;
import org.springframework.ws.wsdl.wsdl11.Wsdl11Definition;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 仅在独立 RAG 进程装载消费者、内部查询及课程用远程接口。
 *
 * @author 工程实训小组
 * @since 4.2.0
 */
@Configuration(proxyBeanMethods = false)
@EnableWs
@ConditionalOnProperty(name = "training.rag.worker-process", havingValue = "true")
@Import({TrainingRagBroker.class, TrainingRagJobs.class, TrainingRagWorker.class,
    TrainingVectorStore.class, TrainingRagConsumer.class, TrainingRagQueryEndpoint.class,
    TrainingRagTaskEndpoint.class, TrainingRagRmiServer.class})
public class TrainingRagWorkerConfiguration {

    @Bean
    ServletRegistrationBean<MessageDispatcherServlet> trainingRagSoapServlet(
        ApplicationContext context) {
        var servlet = new MessageDispatcherServlet();
        servlet.setApplicationContext(context);
        servlet.setTransformWsdlLocations(true);
        return new ServletRegistrationBean<>(servlet, "/services/*");
    }

    @Bean("training-rag")
    Wsdl11Definition trainingRagWsdl() {
        return new SimpleWsdl11Definition(new ClassPathResource("wsdl/training-rag.wsdl"));
    }

    @Bean
    OncePerRequestFilter trainingRagAccess(Environment environment) {
        String key = environment.getRequiredProperty("TRAINING_RAG_SERVICE_KEY");
        if (key.isBlank()) {
            throw new IllegalArgumentException("请配置 TRAINING_RAG_SERVICE_KEY");
        }
        byte[] expected = key.getBytes(StandardCharsets.UTF_8);
        return new OncePerRequestFilter() {

            @Override
            protected void doFilterInternal(HttpServletRequest request,
                HttpServletResponse response,
                FilterChain chain) throws ServletException, IOException {
                String supplied = request.getHeader(TrainingRagRemote.SERVICE_KEY);
                if (supplied == null
                    || !MessageDigest.isEqual(expected,
                        supplied.getBytes(StandardCharsets.UTF_8))) {
                    response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
                    return;
                }
                chain.doFilter(request, response);
            }
        };
    }
}
