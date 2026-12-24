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

import com.nageoffer.ai.ragent.framework.convention.Result;
import com.nageoffer.ai.ragent.framework.web.Results;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 离线评测跑批接口
 * <p>
 * 与单例调试接口 {@code GET /rag/eval} 的分工：那个看「一条 query 检索出了什么」，
 * 这个回答「换配置后检索质量变没变」——金标集 + 指标 + 场景对比，
 * 是检索调优的量化依据（比如给关键词通道的增益出数字）
 * <p>
 * 鉴权沿用 ragent.eval.enabled 总开关：评测面只该在评测环境打开
 */
@RestController
@RequestMapping("/rag/eval")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ragent.eval", name = "enabled", havingValue = "true")
public class EvalBatchController {

    private final EvalBatchRunner evalBatchRunner;

    /**
     * 跑一轮 A/B 评测
     *
     * @param request 金标集路径必填；topK / scenarios / reportDir 可选
     */
    @PostMapping("/batch")
    public Result<EvalBatchReport> batch(@RequestBody EvalBatchRequest request) {
        if (request == null || request.goldenSetPath() == null || request.goldenSetPath().isBlank()) {
            throw new IllegalArgumentException("goldenSetPath 不能为空");
        }
        EvalBatchReport report = evalBatchRunner.run(
                request.goldenSetPath(),
                request.topK(),
                request.scenarios(),
                request.reportDir());
        return Results.success(report);
    }

    /**
     * 跑批请求体
     *
     * @param goldenSetPath 金标集 JSONL 路径
     * @param topK          检索截断数，缺省 5
     * @param scenarios     场景列表，缺省 [vector_only, hybrid]；支持 vector_only / hybrid
     * @param reportDir     明细 JSONL 落盘目录，缺省 ./data/eval/reports
     */
    public record EvalBatchRequest(String goldenSetPath,
                                   Integer topK,
                                   List<String> scenarios,
                                   String reportDir) {
    }
}
