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

/**
 * 实验场景：同一存储基建（PG pgvector + Lucene + RRF）之上的三种检索编排
 * <ul>
 *   <li>NATIVE —— ragent 原生链路（改写 → 意图 → 多通道引擎），baseline</li>
 *   <li>SPRING_AI —— Spring AI 的 ChatClient + QuestionAnswerAdvisor + 自适配 VectorStore</li>
 *   <li>LANGCHAIN4J —— LangChain4j 的 AiServices + EmbeddingStoreContentRetriever + 自适配 EmbeddingStore</li>
 * </ul>
 * 对比变量是「框架的检索编排策略」，存储与 embedding 客户端两侧共享
 */
public enum LabScenario {

    NATIVE("native"),
    SPRING_AI("spring_ai"),
    LANGCHAIN4J("langchain4j");

    private final String code;

    LabScenario(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    /**
     * @param code 请求体里的场景名；未知名直接拒绝——报告里出现拼写错的场景名比报错更糟
     */
    public static LabScenario fromCode(String code) {
        for (LabScenario scenario : values()) {
            if (scenario.code.equalsIgnoreCase(code == null ? "" : code.trim())) {
                return scenario;
            }
        }
        throw new IllegalArgumentException("未知实验场景: " + code
                + "（支持 native / spring_ai / langchain4j）");
    }
}
