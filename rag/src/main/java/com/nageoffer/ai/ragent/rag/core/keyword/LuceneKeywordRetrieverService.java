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

package com.nageoffer.ai.ragent.rag.core.keyword;

import com.nageoffer.ai.ragent.framework.convention.RetrievedChunk;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 基于 Lucene 的关键词检索服务，{@code rag.keyword.type=lucene} 时才装配
 * <p>
 * 与 ES 检索服务同构：在共享索引上做 BM25 全文匹配，collection_name 过滤限定知识库范围，
 * 命中 chunk_id 即向量库主键 chunkId，映射为与向量结果同构的 {@link RetrievedChunk}；
 * 实际检索委托 {@link LuceneKeywordIndexService}
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "rag.keyword", name = "type", havingValue = "lucene")
public class LuceneKeywordRetrieverService implements KeywordRetrieverService {

    private final LuceneKeywordIndexService keywordIndexService;

    @Override
    public List<RetrievedChunk> search(String query, List<String> collectionNames, int topK) {
        return keywordIndexService.search(query, collectionNames, topK);
    }
}
