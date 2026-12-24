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

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 场景名归一测试：报告里出现拼写错的场景名比直接报错更糟（读报告的人信了错栏）
 */
class LabScenarioTest {

    @Test
    void parses_all_registered_codes_case_insensitively() {
        assertEquals(LabScenario.NATIVE, LabScenario.fromCode("native"));
        assertEquals(LabScenario.SPRING_AI, LabScenario.fromCode("Spring_AI"));
        assertEquals(LabScenario.LANGCHAIN4J, LabScenario.fromCode("LANGCHAIN4J"));
    }

    @Test
    void rejects_unknown_and_blank_codes() {
        assertThrows(IllegalArgumentException.class, () -> LabScenario.fromCode("spring-ai"));
        // 尾随空格被 trim 后命中合法 code，属正常解析而非拒绝
        assertEquals(LabScenario.LANGCHAIN4J, LabScenario.fromCode("langchain4j "));
        assertThrows(IllegalArgumentException.class, () -> LabScenario.fromCode(""));
        assertThrows(IllegalArgumentException.class, () -> LabScenario.fromCode(null));
    }
}
