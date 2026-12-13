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

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.ws.server.endpoint.annotation.Endpoint;
import org.springframework.ws.server.endpoint.annotation.PayloadRoot;
import org.springframework.ws.server.endpoint.annotation.RequestPayload;
import org.springframework.ws.server.endpoint.annotation.ResponsePayload;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.dom.DOMSource;

/**
 * Web Service 查询索引任务状态。
 *
 * @author 工程实训小组
 * @since 4.2.0
 */
@Endpoint
@RequiredArgsConstructor
@ConditionalOnProperty(name = "training.rag.worker-process", havingValue = "true")
class TrainingRagTaskEndpoint {

    static final String NAMESPACE = "urn:continew:training:rag";
    private final TrainingRagJobs jobs;

    @PayloadRoot(namespace = NAMESPACE, localPart = "GetIndexJobRequest")
    @ResponsePayload
    DOMSource status(@RequestPayload Element request) throws ParserConfigurationException {
        var ids = request.getElementsByTagNameNS(NAMESPACE, "jobId");
        String id = ids.getLength() == 1 ? ids.item(0).getTextContent().trim() : "";
        var job = id.matches("[0-9a-f-]{36}:[1-9][0-9]{0,9}") ? jobs.find(id) : null;
        var xml = DocumentBuilderFactory.newDefaultInstance().newDocumentBuilder().newDocument();
        Element response = xml.createElementNS(NAMESPACE, "GetIndexJobResponse");
        xml.appendChild(response);
        value(xml, response, "status", job == null ? "not_found" : job.state());
        if (job != null) {
            value(xml, response, "version", String.valueOf(job.version()));
            value(xml, response, "attempts", String.valueOf(job.attempts()));
            if (job.error() != null) {
                value(xml, response, "error", job.error());
            }
        }
        return new DOMSource(response);
    }

    private static void value(Document xml, Element parent, String name, String text) {
        Element node = xml.createElementNS(NAMESPACE, name);
        node.setTextContent(text);
        parent.appendChild(node);
    }
}
