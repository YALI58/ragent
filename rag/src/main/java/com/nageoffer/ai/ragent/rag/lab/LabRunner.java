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

import cn.hutool.core.util.StrUtil;
import com.nageoffer.ai.ragent.framework.convention.RetrievedChunk;
import com.nageoffer.ai.ragent.knowledge.dao.entity.KnowledgeChunkDO;
import com.nageoffer.ai.ragent.knowledge.dao.entity.KnowledgeDocumentDO;
import com.nageoffer.ai.ragent.knowledge.dao.mapper.KnowledgeChunkMapper;
import com.nageoffer.ai.ragent.knowledge.dao.mapper.KnowledgeDocumentMapper;
import com.nageoffer.ai.ragent.rag.eval.batch.GoldenCase;
import com.nageoffer.ai.ragent.rag.eval.batch.GoldenSetLoader;
import com.nageoffer.ai.ragent.rag.eval.batch.MetricCalculator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 双框架 RAG 实验室跑批器
 * <p>
 * 同一份金标集在多个检索编排场景下各跑一遍，产出可对比的多栏指标报告。
 * 与 EvalBatchRunner 的分工：那个用「场景开关」在**同一条链路内**做 A/B，
 * 这个用「不同 LabRetrieval 实现」在**框架编排维度**做对比——
 * 三种实现共享同一存储基建与 embedding 客户端，变量被隔离到框架编排策略本身
 * <p>
 * LabRetrieval 实现经 ObjectProvider 注入：框架适配 bean（spring_ai / langchain4j）
 * 未装配时对应场景自动缺席，报告只出可用栏——依赖未引也不炸实验
 */
@Slf4j
@Service
public class LabRunner {

    private final GoldenSetLoader goldenSetLoader;
    private final LabProperties labProperties;
    private final KnowledgeChunkMapper knowledgeChunkMapper;
    private final KnowledgeDocumentMapper knowledgeDocumentMapper;
    private final Map<String, LabRetrieval> retrievalsByScenario;

    public LabRunner(GoldenSetLoader goldenSetLoader,
                     LabProperties labProperties,
                     KnowledgeChunkMapper knowledgeChunkMapper,
                     KnowledgeDocumentMapper knowledgeDocumentMapper,
                     ObjectProvider<LabRetrieval> retrievals) {
        this.goldenSetLoader = goldenSetLoader;
        this.labProperties = labProperties;
        this.knowledgeChunkMapper = knowledgeChunkMapper;
        this.knowledgeDocumentMapper = knowledgeDocumentMapper;
        Map<String, LabRetrieval> map = new HashMap<>();
        for (LabRetrieval retrieval : retrievals.orderedStream().toList()) {
            map.put(retrieval.scenario(), retrieval);
        }
        this.retrievalsByScenario = Map.copyOf(map);
    }

    /**
     * 执行一轮多场景对比
     *
     * @param goldenSetPath 金标集 JSONL 路径
     * @param topK          检索截断数（<=0 取配置默认）
     * @param scenarios     场景名列表（空则跑全部已装配场景）
     */
    public LabReport run(String goldenSetPath, int topK, List<String> scenarios) {
        List<GoldenCase> cases = goldenSetLoader.load(goldenSetPath);
        int effectiveTopK = topK > 0 ? topK : labProperties.getTopK();
        List<LabScenario> requested = resolveScenarios(scenarios);

        List<LabReport.ScenarioResult> results = new ArrayList<>(requested.size());
        for (LabScenario scenario : requested) {
            LabRetrieval retrieval = retrievalsByScenario.get(scenario.code());
            if (retrieval == null) {
                // 场景 bean 未装配（依赖未引入）→ 该栏缺席而非报错，实验继续
                log.warn("场景 [{}] 的检索实现未装配（依赖未引入或未启用），报告跳过该栏", scenario.code());
                continue;
            }
            results.add(runScenario(retrieval, cases, effectiveTopK));
        }
        if (results.isEmpty()) {
            throw new IllegalStateException("无任何可用实验场景（检查 ragent.lab.enabled 与框架依赖）");
        }

        String reportFile = writeReport(goldenSetPath, effectiveTopK, results);
        LabReport report = new LabReport(goldenSetPath, effectiveTopK, cases.size(), results, reportFile);
        logReport(report);
        return report;
    }

    private LabReport.ScenarioResult runScenario(LabRetrieval retrieval, List<GoldenCase> cases, int topK) {
        List<MetricCalculator.CaseMetrics> perCase = new ArrayList<>(cases.size());
        for (GoldenCase goldenCase : cases) {
            perCase.add(runCase(retrieval, goldenCase, topK));
        }
        return new LabReport.ScenarioResult(retrieval.scenario(), MetricCalculator.aggregate(perCase), perCase);
    }

    /**
     * 单用例：检索 → 视图 → 指标；单例失败记零分，不让一条坏例废掉整场
     */
    private MetricCalculator.CaseMetrics runCase(LabRetrieval retrieval, GoldenCase goldenCase, int topK) {
        long start = System.currentTimeMillis();
        List<RetrievedChunk> chunks = Collections.emptyList();
        try {
            chunks = retrieval.retrieve(goldenCase.question(), topK);
        } catch (Exception e) {
            log.warn("实验用例 [{}] 场景 [{}] 检索异常: {}",
                    goldenCase.id(), retrieval.scenario(), e.getMessage());
        }
        long latency = System.currentTimeMillis() - start;

        MetricCalculator.RetrievalView view = new MetricCalculator.RetrievalView(
                chunks.stream().map(RetrievedChunk::getText).collect(Collectors.toList()),
                resolveContextDocIds(chunks));
        return MetricCalculator.evaluate(view, goldenCase, topK, latency);
    }

    /**
     * 场景名归一：空则全部已装配场景；未知名拒绝
     */
    private List<LabScenario> resolveScenarios(List<String> scenarios) {
        if (scenarios == null || scenarios.isEmpty()) {
            return retrievalsByScenario.keySet().stream()
                    .map(LabScenario::fromCode)
                    .sorted()
                    .toList();
        }
        return scenarios.stream().map(LabScenario::fromCode).toList();
    }

    /**
     * chunkId → 雪花 docId → 业务文档码（剥后缀），与 chunks 一一对应（null 占位）
     * 三场景统一在此解析，保证 docName 判定口径一致
     */
    private List<String> resolveContextDocIds(List<RetrievedChunk> chunks) {
        if (chunks.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> chunkIds = chunks.stream()
                .map(RetrievedChunk::getId)
                .filter(StrUtil::isNotBlank)
                .distinct()
                .toList();
        if (chunkIds.isEmpty()) {
            return new ArrayList<>(Collections.nCopies(chunks.size(), null));
        }
        Map<String, String> chunkToDoc = knowledgeChunkMapper.selectByIds(chunkIds).stream()
                .filter(c -> StrUtil.isNotBlank(c.getId()) && StrUtil.isNotBlank(c.getDocId()))
                .collect(Collectors.toMap(KnowledgeChunkDO::getId, KnowledgeChunkDO::getDocId, (a, b) -> a));
        Map<String, String> docToBizName = chunkToDoc.values().stream().distinct()
                .map(knowledgeDocumentMapper::selectById)
                .filter(d -> d != null && StrUtil.isNotBlank(d.getId()) && StrUtil.isNotBlank(d.getDocName()))
                .collect(Collectors.toMap(KnowledgeDocumentDO::getId,
                        d -> stripExtension(d.getDocName()), (a, b) -> a));
        return chunks.stream()
                .map(c -> {
                    if (StrUtil.isBlank(c.getId())) {
                        return null;
                    }
                    String internal = chunkToDoc.get(c.getId());
                    return StrUtil.isBlank(internal) ? null : docToBizName.get(internal);
                })
                .collect(Collectors.toCollection(ArrayList::new));
    }

    private static String stripExtension(String docName) {
        int dot = docName.lastIndexOf('.');
        return (dot > 0 && dot < docName.length() - 1) ? docName.substring(0, dot) : docName;
    }

    /**
     * JSONL 明细落盘：每行 {scenario, caseId, 指标}，末行 summary——与 eval 报告同构，机器可回读
     */
    private String writeReport(String goldenSetPath, int topK, List<LabReport.ScenarioResult> results) {
        String reportDir = labProperties.getReportDir();
        try {
            File dir = new File(reportDir);
            if (!dir.exists() && !dir.mkdirs()) {
                log.warn("实验室报告目录创建失败: {}", reportDir);
                return null;
            }
            String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
            File out = new File(dir, stamp + "-lab.jsonl");
            StringBuilder sb = new StringBuilder();
            for (LabReport.ScenarioResult scenario : results) {
                for (MetricCalculator.CaseMetrics m : scenario.perCase()) {
                    sb.append("{\"scenario\":\"").append(scenario.scenario()).append('"')
                            .append(",\"caseId\":\"").append(m.caseId()).append('"')
                            .append(",\"hit\":").append(m.hit())
                            .append(",\"recall\":").append(m.recall())
                            .append(",\"mrr\":").append(m.mrr())
                            .append(",\"precision\":").append(m.precision())
                            .append(",\"latencyMs\":").append(m.latencyMs())
                            .append("}\n");
                }
                MetricCalculator.AggMetrics agg = scenario.agg();
                sb.append("{\"scenario\":\"").append(scenario.scenario()).append('"')
                        .append(",\"summary\":true,\"cases\":").append(agg.cases())
                        .append(",\"hitRate\":").append(agg.hitRate())
                        .append(",\"recall\":").append(agg.recall())
                        .append(",\"mrr\":").append(agg.mrr())
                        .append(",\"precision\":").append(agg.precision())
                        .append(",\"avgLatencyMs\":").append(agg.avgLatencyMs())
                        .append(",\"p95LatencyMs\":").append(agg.p95LatencyMs())
                        .append(",\"topK\":").append(topK)
                        .append("}\n");
            }
            Files.writeString(out.toPath(), sb.toString(), StandardCharsets.UTF_8);
            return out.getPath();
        } catch (Exception e) {
            log.warn("实验室报告落盘失败（不影响评测结果）: {}", e.getMessage());
            return null;
        }
    }

    private void logReport(LabReport report) {
        StringBuilder sb = new StringBuilder("\n===== 双框架 RAG 实验报告 =====\n");
        sb.append("golden set: ").append(report.goldenSetPath())
                .append("  cases: ").append(report.cases())
                .append("  topK: ").append(report.topK()).append('\n');
        sb.append(String.format("%-12s %8s %8s %8s %10s %9s %12s%n",
                "scenario", "hitRate", "recall", "mrr", "precision", "avgMs", "p95Ms"));
        for (LabReport.ScenarioResult s : report.scenarios()) {
            MetricCalculator.AggMetrics a = s.agg();
            sb.append(String.format("%-12s %8.3f %8.3f %8.3f %10.3f %9.1f %12.1f%n",
                    s.scenario(), a.hitRate(), a.recall(), a.mrr(), a.precision(), a.avgLatencyMs(), a.p95LatencyMs()));
        }
        log.info("{}", sb);
    }
}
