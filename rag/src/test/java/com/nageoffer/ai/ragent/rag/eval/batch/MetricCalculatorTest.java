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

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 指标计算器纯函数测试：指标是三场景对比的度量衡，算错一格整场实验作废，
 * 所以每个指标的边界（空结果 / rank 位移 / 锚点部分覆盖 / docName 判定）都有钉子
 */
class MetricCalculatorTest {

    private GoldenCase golden(String... anchors) {
        return new GoldenCase("t1", "q", List.of(anchors), null, List.of());
    }

    private MetricCalculator.RetrievalView view(String... texts) {
        return new MetricCalculator.RetrievalView(List.of(texts), List.of());
    }

    @Test
    void recall_counts_partial_anchor_coverage() {
        // 2 个锚点只有 1 个被覆盖 → recall=0.5；hit 仍为 1（有相关 chunk）
        var m = MetricCalculator.evaluate(view("含锚点A的内容"), golden("锚点A", "锚点B"), 5, 10);
        assertEquals(1, m.hit());
        assertEquals(0.5, m.recall());
        assertEquals(1.0, m.mrr());
    }

    @Test
    void mrr_respects_rank() {
        // 相关 chunk 在 rank2 → MRR=0.5；rank1 无关不加分
        var m = MetricCalculator.evaluate(view("无关内容", "包含锚点X"), golden("锚点X"), 5, 10);
        assertEquals(0.5, m.mrr());
        assertEquals(0.5, m.precision());
    }

    @Test
    void empty_result_scores_zero() {
        var m = MetricCalculator.evaluate(view(), golden("锚点Z"), 5, 10);
        assertEquals(0, m.hit());
        assertEquals(0.0, m.recall());
        assertEquals(0.0, m.mrr());
        assertEquals(0.0, m.precision());
    }

    @Test
    void precision_denominator_caps_at_top_k() {
        // 4 条 chunk、1 条相关、topK=5 → 分母取 4（不是 5）
        var m = MetricCalculator.evaluate(
                view("噪音1", "噪音2", "噪音3", "命中锚点Q"), golden("锚点Q"), 5, 10);
        assertEquals(0.25, m.precision());
    }

    @Test
    void anchor_match_is_case_insensitive() {
        var m = MetricCalculator.evaluate(view("CONTAINS error-code-7731 inside"), golden("Error-Code-7731"), 5, 10);
        assertEquals(1, m.hit());
        assertEquals(1.0, m.recall());
    }

    @Test
    void doc_name_alone_makes_case_relevant() {
        var golden = new GoldenCase("t2", "q", List.of(), "doc-http", List.of());
        var view = new MetricCalculator.RetrievalView(List.of("任意正文"), List.of("doc-http"));
        var m = MetricCalculator.evaluate(view, golden, 5, 10);
        assertEquals(1, m.hit());
        assertEquals(1.0, m.recall());
    }

    @Test
    void aggregate_picks_p95_latency() {
        // 10 个用例延迟 1..10ms，p95 取第 10 个（ceil(10*0.95)-1 = 9）
        var metrics = IntStream.rangeClosed(1, 10)
                .mapToObj(i -> new MetricCalculator.CaseMetrics("c" + i, 1, 1.0, 1.0, 1.0, i * 10L, 1, 1, 5))
                .toList();
        var agg = MetricCalculator.aggregate(metrics);
        assertEquals(10, agg.cases());
        assertEquals(1.0, agg.hitRate());
        assertEquals(100.0, agg.p95LatencyMs());
        assertTrue(agg.avgLatencyMs() > 0);
    }

    @Test
    void empty_aggregate_is_zeroed_not_exception() {
        var agg = MetricCalculator.aggregate(List.of());
        assertEquals(0, agg.cases());
        assertEquals(0.0, agg.hitRate());
    }
}
