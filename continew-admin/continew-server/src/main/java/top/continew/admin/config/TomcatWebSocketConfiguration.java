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

package top.continew.admin.config;

import org.apache.tomcat.websocket.server.WsSci;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.websocket.servlet.TomcatWebSocketServletWebServerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 在 Tomcat 和 Undertow 依赖共存时，为主应用注册 Tomcat 的 WebSocket 初始化器。
 *
 * @author xiaoxu-mygoing
 * @since 4.2.0
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(WsSci.class)
@ConditionalOnProperty(prefix = "continew-starter.messaging.websocket", name = "enabled",
    havingValue = "true")
class TomcatWebSocketConfiguration {

    @Bean
    TomcatWebSocketServletWebServerCustomizer websocketServletWebServerCustomizer() {
        return new TomcatWebSocketServletWebServerCustomizer();
    }
}
