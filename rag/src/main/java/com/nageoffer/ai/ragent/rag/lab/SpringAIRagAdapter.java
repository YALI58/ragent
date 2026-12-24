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
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Spring AI 侧存储适配：实现 {@link VectorStore}，把 Spring AI 的检索语义
 * 接到 ragent 的双路混合检索上
 * <p>
 * 只读适配器：add/delete 一律不支持——实验室不做写入，向量与关键词的写路径
 * 仍由生产装饰器统一维护；检索委托 {@link SharedHybridRetrieval}（公平性载体），
 * 本类对检索行为零裁量，才能充当「Spring AI 编排 vs 其他编排」的对照面
 * <p>
 * 框架抽象发现（实验素材）：Spring AI 的 VectorStore.similaritySearch 以文本入参，
 * 是文本驱动语义，天然容纳混合检索；对照 LangChain4j 的 EmbeddingStore 向量驱动语义，
 * 混合检索只能上移到 ContentRetriever 层——这一不对称正是两条链路编排差异的来源之一
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ragent.lab", name = "enabled", havingValue = "true")
public class SpringAIRagAdapter implements VectorStore {

    private final SharedHybridRetrieval sharedHybridRetrieval;

    @Override
    public List<Document> similaritySearch(SearchRequest request) {
        List<RetrievedChunk> chunks = sharedHybridRetrieval.retrieve(request.getQuery(), request.getTopK());
        return chunks.stream().map(SpringAIRagAdapter::toDocument).toList();
    }

    private static Document toDocument(RetrievedChunk chunk) {
        Map<String, Object> metadata = new HashMap<>(4);
        if (chunk.getCollectionName() != null) {
            metadata.put("collection_name", chunk.getCollectionName());
        }
        return Document.builder()
                .id(chunk.getId())
                .text(chunk.getText())
                .metadata(metadata)
                .score(chunk.getScore() == null ? null : chunk.getScore().doubleValue())
                .build();
    }

    @Override
    public void add(List<Document> documents) {
        throw new UnsupportedOperationException("实验室 VectorStore 只读：写入走生产双写装饰器");
    }

    @Override
    public void delete(List<String> idList) {
        throw new UnsupportedOperationException("实验室 VectorStore 只读：删除走生产链路");
    }

    @Override
    public void delete(Filter.Expression filterExpression) {
        throw new UnsupportedOperationException("实验室 VectorStore 只读：删除走生产链路");
    }
}
