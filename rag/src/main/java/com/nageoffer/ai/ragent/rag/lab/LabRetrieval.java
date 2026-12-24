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

import com.nageoffer.ai.ragent.framework.convention.RetrievedChunk;

import java.util.List;

/**
 * 实验室检索实现的统一出口
 * <p>
 * 三种编排（原生 / Spring AI / LangChain4j）各自封装自己的框架抽象，
 * 出口统一收敛为与原生向量结果同构的 {@link RetrievedChunk} 列表（rank 序），
 * 指标计算器因此对三种实现零感知——公平性由「同进同出」保证
 */
public interface LabRetrieval {

    /**
     * @return 场景名（与 {@link LabScenario#code()} 对齐，用作报告列名）
     */
    String scenario();

    /**
     * 检索 topK 个 chunk（rank 序）
     */
    List<RetrievedChunk> retrieve(String question, int topK);
}
