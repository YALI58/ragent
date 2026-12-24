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
import com.nageoffer.ai.ragent.rag.core.keyword.KeywordRetrieverService;
import com.nageoffer.ai.ragent.rag.core.vector.VectorRetrieverService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 公平性载体测试：RRF 融合公式与生产 FusionPostProcessor 同参（k=20），
 * 这里钉死精确分数——实验数字与生产归因日志的可互证性靠它保证
 */
class SharedHybridRetrievalTest {

    // 分数在 1e-2 量级；双路求和的浮点加法顺序会造成 ~1e-9 级尾数差，1e-6 足以钉死公式又不受舍入噪声干扰
    private static final double DELTA = 1e-6;

    private RetrievedChunk chunk(String id, String text) {
        return RetrievedChunk.builder().id(id).text(text).collectionName("kb").build();
    }

    @Test
    void rrf_sums_scores_across_channels_and_ranks_shared_chunk_first() {
        // chunk-b 双路命中：向量路 rank1 → 1/(20+1+1)=1/22；关键词路 rank0 → 1/(20+0+1)=1/21
        // 合计 1/21+1/22≈0.0931；chunk-a 仅向量 rank0：1/21≈0.0476——双路求和稳居第一
        List<RetrievedChunk> fused = SharedHybridRetrieval.fuseByRrf(
                List.of(chunk("a", "向量独有"), chunk("b", "双路共有")),
                List.of(chunk("b", "双路共有")),
                5);

        assertEquals(2, fused.size());
        assertEquals("b", fused.get(0).getId());
        assertEquals(1.0 / 21 + 1.0 / 22, fused.get(0).getScore(), DELTA);
        assertEquals(1.0 / 21, fused.get(1).getScore(), DELTA);
    }

    @Test
    void single_channel_degrades_to_original_order() {
        List<RetrievedChunk> vectorOnly = List.of(chunk("a", "1"), chunk("b", "2"), chunk("c", "3"));
        List<RetrievedChunk> fused = SharedHybridRetrieval.fuseByRrf(vectorOnly, List.of(), 2);
        assertEquals(2, fused.size());
        assertEquals("a", fused.get(0).getId());
        assertEquals("b", fused.get(1).getId());
    }

    @Test
    void keyword_only_degrades_symmetrically() {
        List<RetrievedChunk> keywordOnly = List.of(chunk("k1", "1"), chunk("k2", "2"));
        List<RetrievedChunk> fused = SharedHybridRetrieval.fuseByRrf(List.of(), keywordOnly, 5);
        assertEquals(2, fused.size());
        assertEquals("k1", fused.get(0).getId());
    }

    @Test
    void fused_result_truncated_to_top_k() {
        List<RetrievedChunk> fused = SharedHybridRetrieval.fuseByRrf(
                List.of(chunk("a", "1"), chunk("b", "2"), chunk("c", "3")),
                List.of(chunk("d", "4"), chunk("e", "5")),
                3);
        assertEquals(3, fused.size());
    }

    @Test
    void instance_without_keyword_bean_falls_back_to_vector_only() {
        VectorRetrieverService vectorRetriever = mock(VectorRetrieverService.class);
        when(vectorRetriever.retrieve(anyString(), anyInt()))
                .thenReturn(List.of(chunk("a", "向量结果")));

        SharedHybridRetrieval retrieval = new SharedHybridRetrieval(
                vectorRetriever, providerOf(null));

        List<RetrievedChunk> result = retrieval.retrieve("问题", 5);
        assertEquals(1, result.size());
        assertEquals("a", result.get(0).getId());
    }

    @Test
    void instance_with_keyword_bean_fuses_both_channels() {
        VectorRetrieverService vectorRetriever = mock(VectorRetrieverService.class);
        when(vectorRetriever.retrieve(anyString(), anyInt()))
                .thenReturn(List.of(chunk("a", "向量"), chunk("b", "共有")));
        KeywordRetrieverService keywordRetriever = mock(KeywordRetrieverService.class);
        when(keywordRetriever.search(anyString(), anyList(), anyInt()))
                .thenReturn(List.of(chunk("b", "共有"), chunk("k", "关键词独有")));

        SharedHybridRetrieval retrieval = new SharedHybridRetrieval(
                vectorRetriever, providerOf(keywordRetriever));

        List<RetrievedChunk> result = retrieval.retrieve("问题", 5);
        assertEquals(3, result.size());
        // b 双路命中应排第一
        assertEquals("b", result.get(0).getId());
        assertTrue(result.get(0).getScore() > result.get(1).getScore());
    }

    @SuppressWarnings("unchecked")
    private ObjectProvider<KeywordRetrieverService> providerOf(KeywordRetrieverService service) {
        ObjectProvider<KeywordRetrieverService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(service);
        return provider;
    }
}
