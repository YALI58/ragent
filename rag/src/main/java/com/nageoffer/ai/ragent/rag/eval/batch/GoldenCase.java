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

import java.util.List;

/**
 * 金标评测集中的一条用例
 * <p>
 * 判定基准刻意与 chunkId 解耦：chunkId 是雪花号，换 embedding 模型重建库后全部漂移，
 * golden set 就废了。改用内容锚点 {@code mustContain}（期望出现在相关 chunk 正文中的片段）
 * 与可选的 {@code docName}（业务文档码，对齐 EvalController 的 reference_doc_ids 语义），
 * 库怎么重建评测集都不用动
 *
 * @param id          用例标识（报告回显、失败定位）
 * @param question    评测问题（原样进入检索链路）
 * @param mustContain 内容锚点列表：任一被检索 chunk 命中即记该锚点覆盖；全部锚点用于 Recall 计算
 * @param docName     期望命中的业务文档码（剥后缀文件名），可空；提供时任意 chunk 归属该文档即整案命中
 * @param tags        自由标签（如 exact-code / semantic），便于分组归因
 */
public record GoldenCase(String id,
                         String question,
                         List<String> mustContain,
                         String docName,
                         List<String> tags) {

    /**
     * 该用例是否具备可计算的判定基准（至少有一个内容锚点或文档码）
     */
    public boolean judgeable() {
        return (mustContain != null && !mustContain.isEmpty()) || (docName != null && !docName.isBlank());
    }
}
