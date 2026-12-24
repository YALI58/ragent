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

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.nageoffer.ai.ragent.framework.convention.RetrievedChunk;
import com.nageoffer.ai.ragent.knowledge.dao.entity.KnowledgeChunkDO;
import com.nageoffer.ai.ragent.knowledge.dao.entity.KnowledgeDocumentDO;
import com.nageoffer.ai.ragent.knowledge.dao.mapper.KnowledgeChunkMapper;
import com.nageoffer.ai.ragent.knowledge.dao.mapper.KnowledgeDocumentMapper;
import com.nageoffer.ai.ragent.rag.config.SearchChannelProperties;
import com.nageoffer.ai.ragent.rag.core.intent.IntentResolver;
import com.nageoffer.ai.ragent.rag.core.retrieval.RetrievalEngine;
import com.nageoffer.ai.ragent.rag.core.rewrite.QueryRewriteService;
import com.nageoffer.ai.ragent.rag.core.rewrite.RewriteResult;
import com.nageoffer.ai.ragent.rag.dto.RetrievalContext;
import com.nageoffer.ai.ragent.rag.dto.SubQuestionIntent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 离线检索评测跑批器：同一份金标集在多个检索场景下各跑一遍，产出可对比的指标报告
 * <p>
 * <b>场景切换机制</b>：检索引擎的通道门控读的是 {@link SearchChannelProperties} 内存对象，
 * 跑批期间直接翻转 keyword 通道的 enabled 标志位（单线程串行跑批，跑完 finally 恢复原值），
 * 不改配置不重启——变量被隔离到「关键词通道开/关」本身，其余链路（改写、意图、向量、
 * RRF 融合、Rerank）与生产行为逐字节一致
 * <p>
 * <b>串行而非并发</b>：评测的可复现性优先于速度——开关标志位是进程级共享状态，
 * 并发跑多场景会互相污染；且小规模金标集（几十条）串行耗时秒级，并发无收益
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EvalBatchRunner {

    private static final String SCENARIO_VECTOR_ONLY = "vector_only";
    private static final String SCENARIO_HYBRID = "hybrid";

    private final QueryRewriteService queryRewriteService;
    private final IntentResolver intentResolver;
    private final RetrievalEngine retrievalEngine;
    private final SearchChannelProperties searchChannelProperties;
    private final GoldenSetLoader goldenSetLoader;
    private final KnowledgeChunkMapper knowledgeChunkMapper;
    private final KnowledgeDocumentMapper knowledgeDocumentMapper;

    /**
     * 执行一轮 A/B 评测
     *
     * @param goldenSetPath 金标集 JSONL 路径
     * @param topK          检索截断数
     * @param scenarios     场景名列表，支持 vector_only / hybrid
     * @param reportDir     明细落盘目录（null 则不落盘）
     */
    public EvalBatchReport run(String goldenSetPath, int topK, List<String> scenarios, String reportDir) {
        List<GoldenCase> cases = goldenSetLoader.load(goldenSetPath);
        List<String> validScenarios = normalizeScenarios(scenarios);
        int effectiveTopK = topK > 0 ? topK : 5;

        boolean originalEnabled = searchChannelProperties.getChannels().getKeyword().isEnabled();
        List<EvalBatchReport.ScenarioResult> results = new ArrayList<>(validScenarios.size());
        try {
            for (String scenario : validScenarios) {
                boolean keywordEnabled = SCENARIO_HYBRID.equals(scenario);
                results.add(runScenario(scenario, keywordEnabled, cases, effectiveTopK));
            }
        } finally {
            // 场景切换只动内存标志位，无论跑到哪都要还原，生产流量不被跑批残留状态影响
            searchChannelProperties.getChannels().getKeyword().setEnabled(originalEnabled);
        }

        String reportFile = writeReport(goldenSetPath, effectiveTopK, results, reportDir);
        EvalBatchReport report = new EvalBatchReport(goldenSetPath, effectiveTopK, cases.size(), results, reportFile);
        logReport(report);
        return report;
    }

    /**
     * 单场景：切开关 → 串行跑完所有用例
     */
    private EvalBatchReport.ScenarioResult runScenario(String scenario, boolean keywordEnabled,
                                                       List<GoldenCase> cases, int topK) {
        searchChannelProperties.getChannels().getKeyword().setEnabled(keywordEnabled);
        List<MetricCalculator.CaseMetrics> perCase = new ArrayList<>(cases.size());
        for (GoldenCase goldenCase : cases) {
            perCase.add(runCase(goldenCase, topK));
        }
        return new EvalBatchReport.ScenarioResult(scenario, MetricCalculator.aggregate(perCase), perCase);
    }

    /**
     * 单用例：与 EvalController 完全同链（改写 → 意图 → 检索引擎），
     * 差异只在结尾——不包装 HTTP 响应，直接喂指标计算器
     */
    private MetricCalculator.CaseMetrics runCase(GoldenCase goldenCase, int topK) {
        long start = System.currentTimeMillis();
        List<RetrievedChunk> chunks = Collections.emptyList();
        try {
            RewriteResult rewriteResult = queryRewriteService.rewriteWithSplit(goldenCase.question(), List.of());
            List<SubQuestionIntent> subIntents = intentResolver.resolve(rewriteResult);
            RetrievalContext rc = retrievalEngine.retrieve(subIntents);
            chunks = flattenChunks(rc);
        } catch (Exception e) {
            // 单例失败只记零分，不让一条坏例废掉整场评测
            log.warn("评测用例 [{}] 检索异常: {}", goldenCase.id(), e.getMessage());
        }
        long latency = System.currentTimeMillis() - start;

        MetricCalculator.RetrievalView view = new MetricCalculator.RetrievalView(
                chunks.stream().map(RetrievedChunk::getText).collect(Collectors.toList()),
                resolveContextDocIds(chunks));
        return MetricCalculator.evaluate(view, goldenCase, topK, latency);
    }

    /**
     * 摊平 intentChunks，按 chunk id 去重并保留首次顺序（与 EvalController 同构）
     */
    private List<RetrievedChunk> flattenChunks(RetrievalContext rc) {
        if (rc == null || CollUtil.isEmpty(rc.getIntentChunks())) {
            return Collections.emptyList();
        }
        Set<String> seen = new LinkedHashSet<>();
        return rc.getIntentChunks().values().stream()
                .filter(CollUtil::isNotEmpty)
                .flatMap(List::stream)
                .filter(c -> c != null && StrUtil.isNotBlank(c.getId()))
                .filter(c -> seen.add(c.getId()))
                .collect(Collectors.toList());
    }

    /**
     * chunkId → 雪花 docId → 业务文档码（剥后缀），与 chunks 一一对应（null 占位）
     * <p>
     * 两跳各做一次批量查询，避免逐 chunk 打库
     */
    private List<String> resolveContextDocIds(List<RetrievedChunk> chunks) {
        if (CollUtil.isEmpty(chunks)) {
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
     * 场景名归一：未知名直接拒绝（评测报告里出现拼写错的场景名比报错更糟）
     */
    private List<String> normalizeScenarios(List<String> scenarios) {
        List<String> valid = (scenarios == null || scenarios.isEmpty())
                ? List.of(SCENARIO_VECTOR_ONLY, SCENARIO_HYBRID)
                : scenarios;
        for (String s : valid) {
            if (!SCENARIO_VECTOR_ONLY.equals(s) && !SCENARIO_HYBRID.equals(s)) {
                throw new IllegalArgumentException("未知评测场景: " + s + "（支持 " + SCENARIO_VECTOR_ONLY + " / " + SCENARIO_HYBRID + "）");
            }
        }
        return valid;
    }

    /**
     * JSONL 明细落盘：每行一个 {scenario, caseId, 指标}，末行 summary。
     * 机器可回读（后续画趋势图），比只有控制台日志的评测能沉淀
     */
    private String writeReport(String goldenSetPath, int topK,
                               List<EvalBatchReport.ScenarioResult> results, String reportDir) {
        if (StrUtil.isBlank(reportDir)) {
            return null;
        }
        try {
            File dir = new File(reportDir);
            if (!dir.exists() && !dir.mkdirs()) {
                log.warn("评测报告目录创建失败: {}", reportDir);
                return null;
            }
            String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
            File out = new File(dir, stamp + "-eval.jsonl");
            StringBuilder sb = new StringBuilder();
            for (EvalBatchReport.ScenarioResult scenario : results) {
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
            log.warn("评测报告落盘失败（不影响评测结果）: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 控制台对比表：跑完立刻肉眼可读，不用打开 JSONL
     */
    private void logReport(EvalBatchReport report) {
        StringBuilder sb = new StringBuilder("\n===== 检索评测报告 =====\n");
        sb.append("golden set: ").append(report.goldenSetPath())
                .append("  cases: ").append(report.cases())
                .append("  topK: ").append(report.topK()).append('\n');
        sb.append(String.format("%-14s %8s %8s %8s %10s %9s %12s%n",
                "scenario", "hitRate", "recall", "mrr", "precision", "avgMs", "p95Ms"));
        for (EvalBatchReport.ScenarioResult s : report.scenarios()) {
            MetricCalculator.AggMetrics a = s.agg();
            sb.append(String.format("%-14s %8.3f %8.3f %8.3f %10.3f %9.1f %12.1f%n",
                    s.scenario(), a.hitRate(), a.recall(), a.mrr(), a.precision(), a.avgLatencyMs(), a.p95LatencyMs()));
        }
        log.info("{}", sb);
    }
}
