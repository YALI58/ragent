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
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.query.Query;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * LangChain4j 编排实验场景
 * <p>
 * 指标路径走 LangChain4j 的 ContentRetriever 语义（Query 文本入参、topK 在框架接口外），
 * 经 {@link LangChain4jRagAdapter} 进入共享双路检索
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ragent.lab", name = "enabled", havingValue = "true")
public class LangChain4jLabRetrieval implements LabRetrieval {

    private final LangChain4jRagAdapter ragAdapter;
    private final LabProperties labProperties;

    @Override
    public String scenario() {
        return LabScenario.LANGCHAIN4J.code();
    }

    @Override
    public List<RetrievedChunk> retrieve(String question, int topK) {
        // ContentRetriever 接口无 topK 形参（见适配器类注）；请求级 topK 与配置取小者，
        // 既有实验可复现性（配置侧），也尊重调用方预算（请求侧）
        int effectiveTopK = Math.min(topK, Math.max(1, labProperties.getTopK()));
        List<Content> contents = ragAdapter.retrieve(Query.from(question));
        return contents.stream()
                .limit(effectiveTopK)
                .map(content -> {
                    var segment = content.textSegment();
                    return RetrievedChunk.builder()
                            .id(segment.metadata().getString("chunk_id"))
                            .text(segment.text())
                            .collectionName(segment.metadata().getString("collection_name"))
                            .build();
                })
                .toList();
    }
}
