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

package top.continew.admin.training.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import lombok.RequiredArgsConstructor;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import top.continew.admin.training.service.TrainingDashboardService;
import top.continew.admin.training.service.TrainingDashboardService.Update;
import top.continew.starter.log.annotation.Log;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 当前账号的资料看板和统计表下载接口。
 *
 * @author xiaoxu-mygoing
 * @since 4.2.0
 */
@SaCheckLogin
@Log(ignore = true)
@RestController
@RequiredArgsConstructor
@RequestMapping("/training/dashboard")
public class TrainingDashboardController {

    private static final Logger LOGGER = LogManager.getLogger(TrainingDashboardController.class);
    private static final Pattern REQUEST_ID = Pattern.compile("[0-9a-f]{32}");
    private static final long SLOW_SNAPSHOT_MILLIS = 250;
    private final TrainingDashboardService dashboard;

    /**
     * 返回用于首次加载和断线回退的统计。
     *
     * @param request HTTP 请求
     * @param response HTTP 响应
     * @return 看板统计及读取时间
     */
    @GetMapping
    public Update snapshot(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
        long started = System.nanoTime();
        try {
            return dashboard.current();
        } finally {
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            if (elapsed >= SLOW_SNAPSHOT_MILLIS) {
                String header = request.getHeader("X-Request-Id");
                String requestId =
                    header != null && REQUEST_ID.matcher(header).matches() ? header : "-";
                LOGGER.warn("training_dashboard_slow request_id={} elapsed_ms={}", requestId,
                    elapsed);
            }
        }
    }

    /**
     * 导出当前账号的资料统计。
     *
     * @param response 下载响应
     * @throws IOException 写入失败
     */
    @GetMapping("/export")
    public void export(HttpServletResponse response) throws IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
            .filename("training-dashboard.xlsx").build().toString());
        response
            .setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        dashboard.export(response.getOutputStream());
        LOGGER.info("已导出资料看板统计");
    }
}
