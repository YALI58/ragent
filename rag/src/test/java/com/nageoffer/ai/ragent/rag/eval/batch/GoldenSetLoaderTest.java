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
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 金标集加载器测试：坏行跳过、注释过滤、判定基准校验——
 * 评测集是持续追加的活数据，加载器容错直接决定「一条手误废掉整场评测」会不会发生
 */
class GoldenSetLoaderTest {

    private final GoldenSetLoader loader = new GoldenSetLoader();

    @TempDir
    Path tmp;

    @Test
    void loads_cases_and_skips_comments_and_blank_lines() throws Exception {
        Path file = tmp.resolve("golden.jsonl");
        Files.writeString(file, """
                # 注释行
                {"id":"a","question":"q1","mustContain":["锚点1"]}
                
                {"id":"b","question":"q2","mustContain":["锚点2"],"docName":"doc-x","tags":["semantic"]}
                """);
        List<GoldenCase> cases = loader.load(file.toString());
        assertEquals(2, cases.size());
        assertEquals("a", cases.get(0).id());
        assertEquals("doc-x", cases.get(1).docName());
        assertEquals(List.of("semantic"), cases.get(1).tags());
    }

    @Test
    void skips_malformed_and_anchorless_lines() throws Exception {
        Path file = tmp.resolve("broken.jsonl");
        Files.writeString(file, """
                {"id":"ok","question":"q","mustContain":["锚点"]}
                这不是 JSON
                {"id":"empty","question":"q"}
                """);
        List<GoldenCase> cases = loader.load(file.toString());
        assertEquals(1, cases.size());
        assertEquals("ok", cases.get(0).id());
    }

    @Test
    void missing_file_fails_fast() {
        assertThrows(IllegalArgumentException.class, () -> loader.load(tmp.resolve("nope.jsonl").toString()));
    }

    @Test
    void all_invalid_file_fails_fast() throws Exception {
        Path file = tmp.resolve("all-bad.jsonl");
        Files.writeString(file, "# 只有注释\n");
        assertThrows(IllegalArgumentException.class, () -> loader.load(file.toString()));
    }

    @Test
    void doc_name_only_case_is_judgeable() {
        assertTrue(new GoldenCase("t", "q", null, "doc-x", null).judgeable());
    }
}
