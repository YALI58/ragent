/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.nageoffer.ai.ragent.rag.lab;

import com.nageoffer.ai.ragent.framework.convention.RetrievedChunk;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Spring AI 编排实验场景
 * <p>
 * 指标路径走 Spring AI 的 VectorStore 语义（SearchRequest 含 query + topK），
 * 经 {@link SpringAIRagAdapter} 进入共享双路检索——框架接口形状本身参与实验
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ragent.lab", name = "enabled", havingValue = "true")
public class SpringAILabRetrieval implements LabRetrieval {

    private final SpringAIRagAdapter ragAdapter;

    @Override
    public String scenario() {
        return LabScenario.SPRING_AI.code();
    }

    @Override
    public List<RetrievedChunk> retrieve(String question, int topK) {
        SearchRequest request = SearchRequest.builder()
                .query(question)
                .topK(topK)
                .similarityThresholdAll()
                .build();
        List<Document> documents = ragAdapter.similaritySearch(request);
        return documents.stream()
                .map(doc -> RetrievedChunk.builder()
                        .id(doc.getId())
                        .text(doc.getText())
                        .collectionName((String) doc.getMetadata().get("collection_name"))
                        .score(doc.getScore() == null ? null : doc.getScore().floatValue())
                        .build())
                .toList();
    }
}
