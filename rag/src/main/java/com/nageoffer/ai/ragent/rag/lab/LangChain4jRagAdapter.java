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

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * LangChain4j 侧检索适配：实现 {@link ContentRetriever}，把框架的检索抽象
 * 接到 ragent 的双路混合检索上
 * <p>
 * 实现层选 ContentRetriever 而非 EmbeddingStore（蓝图漂移 #1）：
 * EmbeddingSearchRequest 只带 query 向量不带文本，关键词通道在存储层无从实现；
 * ContentRetriever.retrieve(Query) 携带原始文本，双路混合才有落点。
 * 检索同样委托 {@link SharedHybridRetrieval}，与 Spring AI 适配器同源同参
 * <p>
 * 框架抽象发现（实验素材）：{@link ContentRetriever#retrieve(Query)} 无 topK 形参——
 * LangChain4j 把召回数量安排在更上层的组件（如 EmbeddingStoreContentRetriever builder）
 * 而非检索接口本身；对照 Spring AI 的 SearchRequest.topK，两条链路的编排差异
 * 从接口形状就开始了。本适配的 topK 从实验室配置读取，语义即「框架接口外的召回预算」
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ragent.lab", name = "enabled", havingValue = "true")
public class LangChain4jRagAdapter implements ContentRetriever {

    private final SharedHybridRetrieval sharedHybridRetrieval;
    private final LabProperties labProperties;

    @Override
    public List<Content> retrieve(Query query) {
        int topK = Math.max(1, labProperties.getTopK());
        return sharedHybridRetrieval.retrieve(query.text(), topK).stream()
                .map(chunk -> {
                    // LangChain4j 的 Content 无独立 id 字段：chunkId 放 metadata 随行，
                    // 下游指标计算靠它回查业务文档码（docName 判定依赖）
                    Metadata metadata = new Metadata();
                    metadata.put("chunk_id", chunk.getId());
                    if (chunk.getCollectionName() != null) {
                        metadata.put("collection_name", chunk.getCollectionName());
                    }
                    return Content.from(TextSegment.from(chunk.getText(), metadata));
                })
                .toList();
    }
}
