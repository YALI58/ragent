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

import java.util.List;

/**
 * 一场 A/B 评测的完整报告
 *
 * @param goldenSetPath 金标集路径
 * @param topK          检索截断数
 * @param cases         用例数
 * @param scenarios     各场景结果（同序于请求）
 * @param reportFile    JSONL 明细落盘路径（null 表示未落盘）
 */
public record EvalBatchReport(String goldenSetPath,
                              int topK,
                              int cases,
                              List<ScenarioResult> scenarios,
                              String reportFile) {

    /**
     * 单场景结果：聚合指标 + 逐例明细
     * 字段名 scenario 与 LabReport.ScenarioResult 对齐——测试台两面板共用一套渲染逻辑
     */
    public record ScenarioResult(String scenario,
                                 MetricCalculator.AggMetrics agg,
                                 List<MetricCalculator.CaseMetrics> perCase) {
    }
}
