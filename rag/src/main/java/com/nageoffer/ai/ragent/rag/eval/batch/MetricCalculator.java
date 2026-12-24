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

package com.nageoffer.ai.ragent.rag.eval.batch;

import cn.hutool.core.util.StrUtil;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 检索指标计算：纯函数、零依赖、可单测
 * <p>
 * 指标体系（二元相关性 + 锚点覆盖两种视角）：
 * <ul>
 *   <li>HitRate@k —— top-k 内至少一个相关 chunk（工程上最硬的「找没找到」）</li>
 *   <li>Recall —— 期望锚点被覆盖的比例（多要点问题问「找全没有」）</li>
 *   <li>MRR —— 第一个相关结果的倒数排名（问「相关结果排多前」）</li>
 *   <li>Precision@k —— top-k 中相关占比（问「噪声多不多」）</li>
 * </ul>
 * nDCG 刻意不做：golden set 的锚点判定是子串匹配，没有可靠的分级相关度，
 * 硬凑 graded relevance 出来的数字没有解释力，指标诚实比指标花哨值钱
 */
public final class MetricCalculator {

    private MetricCalculator() {
    }

    /**
     * 单条用例的检索视图：contexts 与 contextDocIds 按 rank 一一对应（允许 null 占位）
     */
    public record RetrievalView(List<String> contexts, List<String> contextDocIds) {
    }

    /**
     * 单条用例指标
     */
    public record CaseMetrics(String caseId,
                              int hit,
                              double recall,
                              double mrr,
                              double precision,
                              long latencyMs,
                              int coveredAnchors,
                              int totalAnchors,
                              int topK) {
    }

    /**
     * 场景聚合指标（对全部用例取均值；延迟另给 p95）
     */
    public record AggMetrics(int cases,
                             double hitRate,
                             double recall,
                             double mrr,
                             double precision,
                             double avgLatencyMs,
                             double p95LatencyMs) {
    }

    /**
     * 计算单条用例指标
     *
     * @param view   检索结果（rank 序）
     * @param golden 金标用例
     * @param topK   本轮评测截断数
     * @param latencyMs 该用例检索耗时（runner 采集）
     */
    public static CaseMetrics evaluate(RetrievalView view, GoldenCase golden, int topK, long latencyMs) {
        List<String> contexts = view.contexts();
        List<String> docIds = view.contextDocIds();

        Set<String> coveredAnchors = new LinkedHashSet<>();
        int firstRelevantRank = 0;
        int relevantCount = 0;

        for (int i = 0; i < contexts.size() && i < topK; i++) {
            boolean relevant = isRelevant(contexts.get(i), docIds.size() > i ? docIds.get(i) : null, golden);
            if (relevant) {
                relevantCount++;
                if (firstRelevantRank == 0) {
                    firstRelevantRank = i + 1;
                }
            }
        }
        // 锚点覆盖按「任一 chunk 覆盖」统计——锚点本质是事实片段，同片段出现在多个 chunk 里只记一次
        for (String anchor : anchors(golden)) {
            for (int i = 0; i < contexts.size() && i < topK; i++) {
                if (containsIgnoreCase(contexts.get(i), anchor)) {
                    coveredAnchors.add(anchor);
                    break;
                }
            }
        }

        int totalAnchors = anchors(golden).size();
        double recall;
        if (totalAnchors > 0) {
            recall = (double) coveredAnchors.size() / totalAnchors;
        } else {
            // 只有 docName 判定的用例：命中即全覆盖
            boolean docHit = docIds.stream().limit(topK).anyMatch(d -> docEquals(d, golden.docName()));
            recall = docHit ? 1.0 : 0.0;
        }
        boolean hit = relevantCount > 0;

        int precisionDenominator = Math.min(topK, contexts.size());
        return new CaseMetrics(golden.id(), hit ? 1 : 0, recall,
                firstRelevantRank > 0 ? 1.0 / firstRelevantRank : 0.0,
                // 空结果分母为 0：precision 记 0 而不是 NaN——NaN 会沿着均值聚合污染整场报告
                precisionDenominator > 0 ? (double) relevantCount / precisionDenominator : 0.0,
                latencyMs, coveredAnchors.size(), totalAnchors, topK);
    }

    /**
     * 单个 chunk 是否相关：正文覆盖任一锚点，或归属期望文档
     */
    static boolean isRelevant(String context, String contextDocId, GoldenCase golden) {
        if (golden.docName() != null && docEquals(contextDocId, golden.docName())) {
            return true;
        }
        for (String anchor : anchors(golden)) {
            if (containsIgnoreCase(context, anchor)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 场景聚合：均值 + p95 延迟
     */
    public static AggMetrics aggregate(List<CaseMetrics> metrics) {
        if (metrics.isEmpty()) {
            return new AggMetrics(0, 0, 0, 0, 0, 0, 0);
        }
        int n = metrics.size();
        double hitRate = metrics.stream().mapToInt(CaseMetrics::hit).average().orElse(0);
        double recall = metrics.stream().mapToDouble(CaseMetrics::recall).average().orElse(0);
        double mrr = metrics.stream().mapToDouble(CaseMetrics::mrr).average().orElse(0);
        double precision = metrics.stream().mapToDouble(CaseMetrics::precision).average().orElse(0);
        double avgLatency = metrics.stream().mapToLong(CaseMetrics::latencyMs).average().orElse(0);
        List<Long> sortedLatency = metrics.stream().map(CaseMetrics::latencyMs).sorted().toList();
        int p95Idx = Math.max(0, (int) Math.ceil(n * 0.95) - 1);
        return new AggMetrics(n, hitRate, recall, mrr, precision, avgLatency, sortedLatency.get(p95Idx));
    }

    private static List<String> anchors(GoldenCase golden) {
        return golden.mustContain() == null ? List.of() : golden.mustContain();
    }

    private static boolean containsIgnoreCase(String text, String anchor) {
        if (StrUtil.isBlank(text) || StrUtil.isBlank(anchor)) {
            return false;
        }
        return text.toLowerCase(Locale.ROOT).contains(anchor.toLowerCase(Locale.ROOT));
    }

    private static boolean docEquals(String docId, String expected) {
        return docId != null && expected != null && docId.trim().equalsIgnoreCase(expected.trim());
    }
}
