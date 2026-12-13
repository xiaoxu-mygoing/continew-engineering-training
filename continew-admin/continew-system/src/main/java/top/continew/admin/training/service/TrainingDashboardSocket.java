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

import cn.dev33.satoken.stp.StpUtil;
import cn.hutool.core.convert.Convert;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.SubProtocolCapable;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import top.continew.admin.training.service.TrainingDashboardService.Scope;
import top.continew.admin.training.service.TrainingDashboardService.Snapshot;
import top.continew.admin.training.service.TrainingDashboardService.Update;
import top.continew.starter.auth.refresh.token.api.AccessSessionValidator;
import top.continew.starter.auth.refresh.token.support.AccessTokenClaimsReader;
import top.continew.starter.extension.tenant.context.TenantContextHolder;
import top.continew.starter.messaging.websocket.autoconfigure.WebSocketProperties;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 为已登录的看板订阅者推送当前账号的聚合变化。
 *
 * @author xiaoxu-mygoing
 * @since 4.2.0
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "continew-starter.messaging.websocket", name = "enabled",
    havingValue = "true")
class TrainingDashboardSocket implements WebSocketConfigurer {

    private static final String PROTOCOL = "training-dashboard";
    private static final String CREDENTIAL = "training-dashboard-credential";
    private final WebSocketProperties properties;
    private final AccessSessionValidator sessions;
    private final TrainingDashboardService dashboard;
    private final ObjectMapper mapper;
    private final Map<String, Subscriber> subscribers = new ConcurrentHashMap<>();

    private record Credential(String token, Scope scope) {
    }

    @RequiredArgsConstructor
    private static class Subscriber {

        private final WebSocketSession socket;
        private final Credential credential;
        private Snapshot previous;
        private int quietTicks;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(new DashboardHandler(), "/websocket/training-dashboard")
            .addInterceptors(new AccessHandshake())
            .setAllowedOrigins(properties.getAllowedOrigins().toArray(String[]::new));
    }

    @Scheduled(fixedDelay = 3000)
    void pushChanges() {
        Map<Scope, Snapshot> snapshots = new HashMap<>();
        for (Subscriber subscriber : subscribers.values()) {
            try {
                if (sessions.isInvalid(subscriber.credential.token())) {
                    close(subscriber.socket, CloseStatus.POLICY_VIOLATION);
                    continue;
                }
                Snapshot snapshot = snapshots.computeIfAbsent(subscriber.credential.scope(),
                    dashboard::snapshot);
                // Browsers hide protocol pings. Repeat the snapshot so a stalled feed is detectable.
                if (!snapshot.equals(subscriber.previous) || ++subscriber.quietTicks >= 10) {
                    var update = new Update(snapshot, System.currentTimeMillis());
                    subscriber.socket
                        .sendMessage(new TextMessage(mapper.writeValueAsString(update)));
                    subscriber.previous = snapshot;
                    subscriber.quietTicks = 0;
                }
            } catch (IOException | RuntimeException e) {
                log.debug("看板推送失败，客户端可重新连接");
                close(subscriber.socket, CloseStatus.SERVER_ERROR);
            }
        }
    }

    private void close(WebSocketSession socket, CloseStatus status) {
        subscribers.remove(socket.getId());
        try {
            socket.close(status);
        } catch (IOException e) {
            log.debug("看板连接关闭失败");
        }
    }

    private class DashboardHandler extends TextWebSocketHandler implements SubProtocolCapable {

        @Override
        public List<String> getSubProtocols() {
            return List.of(PROTOCOL);
        }

        @Override
        public void afterConnectionEstablished(WebSocketSession socket) {
            if (socket.getAttributes().remove(CREDENTIAL) instanceof Credential credential) {
                subscribers.put(socket.getId(), new Subscriber(socket, credential));
            } else {
                close(socket, CloseStatus.POLICY_VIOLATION);
            }
        }

        @Override
        public void afterConnectionClosed(WebSocketSession socket, CloseStatus status) {
            subscribers.remove(socket.getId());
        }

        @Override
        public void handleTransportError(WebSocketSession socket, Throwable error) {
            close(socket, CloseStatus.SERVER_ERROR);
        }
    }

    private class AccessHandshake implements HandshakeInterceptor {

        @Override
        public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
            WebSocketHandler handler, Map<String, Object> attributes) {
            // The browser offers its access token separately from the selected protocol and the URL.
            String header = request.getHeaders().getFirst("Sec-WebSocket-Protocol");
            String[] offered = header == null ? new String[0] : header.split(",", -1);
            if (offered.length == 2 && PROTOCOL.equals(offered[0].trim())) {
                String token = offered[1].trim();
                if (!token.isEmpty() && !sessions.isInvalid(token)) {
                    Long owner = AccessTokenClaimsReader.resolveLoginIdQuietly(token);
                    Long tenant = TenantContextHolder.isTenantEnabled()
                        ? Convert.toLong(StpUtil.getExtra(token, "tenantId")) : Long.valueOf(0);
                    if (owner != null && tenant != null) {
                        attributes.put(CREDENTIAL, new Credential(token, new Scope(tenant, owner)));
                        return true;
                    }
                }
            }
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }

        @Override
        public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
            WebSocketHandler handler, Exception error) {
            // No subscription is stored until the upgrade succeeds.
        }
    }
}
