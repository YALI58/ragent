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

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 双框架 RAG 实验室配置
 * <p>
 * 实验面与评测面同构：生产环境默认关闭（零 bean 零开销），实验环境显式打开
 */
@Data
@Component
@ConfigurationProperties(prefix = "ragent.lab")
public class LabProperties {

    /**
     * 是否启用实验室（false 时不注册任何 lab bean）
     */
    private boolean enabled = false;

    /**
     * 默认检索截断数
     */
    private int topK = 5;

    /**
     * 报告 JSONL 落盘目录
     */
    private String reportDir = "./data/lab/reports";
}
