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

import cn.hutool.core.collection.CollUtil;
import com.nageoffer.ai.ragent.framework.convention.RetrievedChunk;
import com.nageoffer.ai.ragent.rag.core.keyword.KeywordRetrieverService;
import com.nageoffer.ai.ragent.rag.core.vector.VectorRetrieverService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 双路混合检索组合原语：实验室三种编排共享的唯一「向量 + 关键词 + RRF」实现
 * <p>
 * 存在的理由是公平性：Spring AI 适配器与 LangChain4j 适配器都委托本类做底层检索，
 * 谁也不能在自己的适配层里私调召回行为——两个框架对比的变量被钉死在编排层，
 * 指标差异只能来自框架的查询改写 / 文档装配 / 提示词组装策略
 * <p>
 * RRF 常量与生产 FusionPostProcessor 严格同参（k=20，对齐 rag.fusion.rrf-k），
 * 实验数字与生产归因日志才可互相印证
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "ragent.lab", name = "enabled", havingValue = "true")
public class SharedHybridRetrieval {

    /**
     * 与生产 rag.fusion.rrf-k 对齐；改这里必须同步改生产配置，反之亦然
     */
    static final int RRF_K = 20;

    private final VectorRetrieverService vectorRetrieverService;
    private final KeywordRetrieverService keywordRetrieverService;

    public SharedHybridRetrieval(VectorRetrieverService vectorRetrieverService,
                                 ObjectProvider<KeywordRetrieverService> keywordRetriever) {
        this.vectorRetrieverService = vectorRetrieverService;
        // rag.keyword.type=none 时无关键词 bean，实验室自动退化为纯向量路（与生产行为一致）
        this.keywordRetrieverService = keywordRetriever.getIfAvailable();
    }

    /**
     * 双路 + RRF 融合检索
     *
     * @param query 查询文本
     * @param topK  每路召回数与融合后截断数
     */
    public List<RetrievedChunk> retrieve(String query, int topK) {
        List<RetrievedChunk> vectorHits = vectorRetrieverService.retrieve(query, topK);

        List<RetrievedChunk> keywordHits = List.of();
        if (keywordRetrieverService != null) {
            try {
                // 空库列表 = 全局（与生产通道语义一致）
                keywordHits = keywordRetrieverService.search(query, List.of(), topK);
            } catch (Exception e) {
                log.warn("实验室关键词路检索失败，仅损失该路: {}", e.getMessage());
            }
        }
        return fuseByRrf(vectorHits, keywordHits, topK);
    }

    /**
     * RRF 融合：score(d) = Σ 1/(k + rank_i(d))，同 chunkId 跨路求和后按分排序截断
     * 与生产 fuseByRrf 同式；实现独立于此处保持零依赖（lab 不 import 生产后处理器）
     */
    static List<RetrievedChunk> fuseByRrf(List<RetrievedChunk> vectorHits,
                                          List<RetrievedChunk> keywordHits,
                                          int topK) {
        if (CollUtil.isEmpty(vectorHits)) {
            return keywordHits.size() > topK ? keywordHits.subList(0, topK) : keywordHits;
        }
        if (CollUtil.isEmpty(keywordHits)) {
            return vectorHits.size() > topK ? vectorHits.subList(0, topK) : vectorHits;
        }
        Map<String, Double> scores = new LinkedHashMap<>();
        Map<String, RetrievedChunk> byId = new LinkedHashMap<>();
        accumulate(vectorHits, scores, byId);
        accumulate(keywordHits, scores, byId);

        List<Map.Entry<String, Double>> ranked = new ArrayList<>(scores.entrySet());
        ranked.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));

        List<RetrievedChunk> fused = new ArrayList<>(Math.min(topK, ranked.size()));
        for (int i = 0; i < ranked.size() && fused.size() < topK; i++) {
            RetrievedChunk chunk = byId.get(ranked.get(i).getKey());
            fused.add(RetrievedChunk.builder()
                    .id(chunk.getId())
                    .text(chunk.getText())
                    .collectionName(chunk.getCollectionName())
                    .score(ranked.get(i).getValue().floatValue())
                    .build());
        }
        return fused;
    }

    private static void accumulate(List<RetrievedChunk> hits,
                                   Map<String, Double> scores,
                                   Map<String, RetrievedChunk> byId) {
        for (int rank = 0; rank < hits.size(); rank++) {
            RetrievedChunk chunk = hits.get(rank);
            if (chunk == null || chunk.getId() == null) {
                continue;
            }
            scores.merge(chunk.getId(), 1.0 / (RRF_K + rank + 1), Double::sum);
            byId.putIfAbsent(chunk.getId(), chunk);
        }
    }
}
