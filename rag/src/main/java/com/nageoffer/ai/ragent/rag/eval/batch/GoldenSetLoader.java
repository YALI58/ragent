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

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 金标评测集加载器：JSONL（每行一条 GoldenCase，# 开头的行视作注释跳过）
 * <p>
 * 选 JSONL 而不是整块 JSON：评测集是持续追加的数据（跑一次补几条坏例），
 * 行粒度的追加与 diff 才顺手；坏行跳过并告警，不让一条手误废掉整场评测
 */
@Slf4j
@Component
public class GoldenSetLoader {

    /**
     * @param path JSONL 文件路径（相对运行目录或绝对路径）
     * @return 用例列表（过滤掉不可判定的行）
     */
    public List<GoldenCase> load(String path) {
        File file = FileUtil.file(path);
        if (!file.exists()) {
            throw new IllegalArgumentException("评测集文件不存在: " + path);
        }
        List<String> lines = FileUtil.readLines(file, StandardCharsets.UTF_8);
        List<GoldenCase> cases = new ArrayList<>();
        int lineNo = 0;
        for (String line : lines) {
            lineNo++;
            String trimmed = StrUtil.trim(line);
            if (StrUtil.isBlank(trimmed) || trimmed.startsWith("#")) {
                continue;
            }
            try {
                GoldenCase goldenCase = parseLine(trimmed);
                if (goldenCase.judgeable()) {
                    cases.add(goldenCase);
                } else {
                    log.warn("评测集第 {} 行缺少判定基准（mustContain 与 docName 均为空），跳过", lineNo);
                }
            } catch (Exception e) {
                log.warn("评测集第 {} 行解析失败: {}，跳过", lineNo, e.getMessage());
            }
        }
        if (cases.isEmpty()) {
            throw new IllegalArgumentException("评测集无有效用例: " + path);
        }
        return cases;
    }

    private GoldenCase parseLine(String line) {
        JSONObject json = JSONUtil.parseObj(line);
        return new GoldenCase(
                json.getStr("id", "case-" + System.nanoTime()),
                json.getStr("question"),
                json.getBeanList("mustContain", String.class),
                json.getStr("docName"),
                json.getBeanList("tags", String.class));
    }
}
