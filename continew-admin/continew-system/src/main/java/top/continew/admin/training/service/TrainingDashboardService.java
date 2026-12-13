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
import lombok.RequiredArgsConstructor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.OutputStream;

/**
 * 按租户与账号聚合资料看板，复用相同统计结果生成 Excel。
 *
 * @author xiaoxu-mygoing
 * @since 4.2.0
 */
@Service
@RequiredArgsConstructor
public class TrainingDashboardService {

    // MySQL can prefer the narrower owner index and fetch each row from the table.
    // PostgreSQL treats the MySQL optimizer hint as a comment.
    private static final String STATISTICS = """
        SELECT /*+ INDEX(training_document idx_training_document_dashboard) */
            COUNT(*) AS document_count, COALESCE(SUM(file_size), 0) AS total_bytes,
            SUM(CASE WHEN index_state = 'ready' THEN 1 ELSE 0 END) AS rag_ready,
            SUM(CASE WHEN index_state = 'pending' THEN 1 ELSE 0 END) AS rag_pending,
            SUM(CASE WHEN index_state = 'failed' THEN 1 ELSE 0 END) AS rag_failed,
            SUM(CASE WHEN graph_state = 'ready' THEN 1 ELSE 0 END) AS graph_ready,
            SUM(CASE WHEN graph_state = 'pending' THEN 1 ELSE 0 END) AS graph_pending,
            SUM(CASE WHEN graph_state = 'failed' THEN 1 ELSE 0 END) AS graph_failed,
            SUM(CASE WHEN LOWER(file_name) LIKE '%.txt' THEN 1 ELSE 0 END) AS txt,
            SUM(CASE WHEN LOWER(file_name) LIKE '%.pdf' THEN 1 ELSE 0 END) AS pdf,
            SUM(CASE WHEN LOWER(file_name) LIKE '%.docx' THEN 1 ELSE 0 END) AS docx
        FROM training_document WHERE tenant_id = ? AND owner_id = ?
        """;

    private final JdbcTemplate jdbc;

    public record IndexCounts(long ready, long pending, long failed, long disabled) {
    }

    public record FileTypes(long txt, long pdf, long docx, long other) {
    }

    public record Snapshot(long documentCount, long totalBytes, IndexCounts rag, IndexCounts graph,
        FileTypes fileTypes) {
    }

    public record Update(Snapshot snapshot, long observedAt) {
    }

    record Scope(long tenant, long owner) {
    }

    /**
     * 查询当前账号的看板数据。
     *
     * @return 看板统计及读取时间
     */
    public Update current() {
        return new Update(snapshot(new Scope(TrainingDocumentService.tenantId(),
            StpUtil.getLoginIdAsLong())), System.currentTimeMillis());
    }

    Snapshot snapshot(Scope scope) {
        return jdbc.queryForObject(STATISTICS, (row, index) -> {
            long count = row.getLong("document_count");
            long txt = row.getLong("txt");
            long pdf = row.getLong("pdf");
            long docx = row.getLong("docx");
            return new Snapshot(count, row.getLong("total_bytes"),
                counts(count, row.getLong("rag_ready"), row.getLong("rag_pending"),
                    row.getLong("rag_failed")),
                counts(count, row.getLong("graph_ready"), row.getLong("graph_pending"),
                    row.getLong("graph_failed")),
                new FileTypes(txt, pdf, docx, count - txt - pdf - docx));
        }, scope.tenant(), scope.owner());
    }

    /**
     * 将当前账号的聚合数值写入 Excel。
     *
     * @param output Excel 输出流
     * @throws IOException 写入失败
     */
    public void export(OutputStream output) throws IOException {
        Snapshot snapshot = current().snapshot();
        try (var book = new XSSFWorkbook()) {
            var sheet = book.createSheet("资料看板");
            String[] labels = {"资料总数", "总字节数", "RAG 可问答", "RAG 建立中", "RAG 失败", "RAG 未启用",
                "GraphRAG 可问答", "GraphRAG 建立中", "GraphRAG 失败", "GraphRAG 未启用",
                "TXT", "PDF", "DOCX", "其他"};
            var rag = snapshot.rag();
            var graph = snapshot.graph();
            var types = snapshot.fileTypes();
            long[] values =
                {snapshot.documentCount(), snapshot.totalBytes(), rag.ready(), rag.pending(),
                    rag.failed(), rag.disabled(), graph.ready(), graph.pending(), graph.failed(),
                    graph.disabled(),
                    types.txt(), types.pdf(), types.docx(), types.other()};
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("指标");
            header.createCell(1).setCellValue("数值");
            sheet.setColumnWidth(0, 24 * 256);
            sheet.setColumnWidth(1, 15 * 256);
            for (int i = 0; i < labels.length; i++) {
                var row = sheet.createRow(i + 1);
                row.createCell(0).setCellValue(labels[i]);
                row.createCell(1).setCellValue(values[i]);
            }
            book.write(output);
        }
    }

    private static IndexCounts counts(long total, long ready, long pending, long failed) {
        return new IndexCounts(ready, pending, failed, total - ready - pending - failed);
    }
}
