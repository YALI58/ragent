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
import com.nageoffer.ai.ragent.framework.convention.Result;
import com.nageoffer.ai.ragent.framework.web.Results;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 双框架 RAG 实验室接口
 * <p>
 * 回答的问题：「同一套存储基建，Spring AI / LangChain4j / 原生链路的检索编排，指标差多少」
 * 与 /rag/eval/batch 的分工：那个在同链路内做通道开关 A/B，这个做框架编排对比
 */
@RestController
@RequestMapping("/rag/lab")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ragent.lab", name = "enabled", havingValue = "true")
public class LabController {

    private final LabRunner labRunner;
    private final LabSmokeService labSmokeService;

    /**
     * 跑一轮多场景对比
     */
    @PostMapping("/run")
    public Result<LabReport> run(@RequestBody LabRunRequest request) {
        if (request == null || StrUtil.isBlank(request.goldenSetPath())) {
            throw new IllegalArgumentException("goldenSetPath 不能为空");
        }
        LabReport report = labRunner.run(request.goldenSetPath(),
                request.topK() == null ? 0 : request.topK(),
                request.scenarios());
        return Results.success(report);
    }

    /**
     * 生成链冒烟：指定场景 + 一条问题，验证该框架的完整编排（检索→增强→生成）真的通
     */
    @PostMapping("/smoke")
    public Result<String> smoke(@RequestBody LabSmokeRequest request) {
        if (request == null || request.scenario() == null || StrUtil.isBlank(request.question())) {
            throw new IllegalArgumentException("scenario 与 question 不能为空");
        }
        LabScenario scenario = LabScenario.fromCode(request.scenario());
        return Results.success(labSmokeService.smoke(scenario, request.question()));
    }

    /**
     * 冒烟请求体
     *
     * @param scenario 场景名（spring_ai / langchain4j）
     * @param question 冒烟问题
     */
    public record LabSmokeRequest(String scenario, String question) {
    }

    /**
     * 跑批请求体
     *
     * @param goldenSetPath 金标集 JSONL 路径（必填）
     * @param topK          检索截断数，缺省取 ragent.lab.top-k
     * @param scenarios     场景列表，缺省全部已装配场景；支持 native / spring_ai / langchain4j
     */
    public record LabRunRequest(String goldenSetPath,
                                Integer topK,
                                List<String> scenarios) {
    }
}
