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

package com.nageoffer.ai.ragent.rag.core.keyword;

import lombok.extern.slf4j.Slf4j;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.cjk.CJKBigramFilter;
import org.apache.lucene.analysis.core.LowerCaseFilter;
import org.apache.lucene.analysis.standard.StandardTokenizer;

/**
 * Lucene 关键词后端的分析器工厂
 * <p>
 * bigram：StandardTokenizer 切出 ASCII 词/数字（报错码 ERR-4021 → err/4021），
 * CJKBigramFilter 把连续汉字压成二元组（「内存泄漏」→ 内存/存泄/泄漏），
 * 再统一小写。写读两侧必须共用同一实例，否则同一段文本索引态与查询态分词不一致，召回直接失明
 */
@Slf4j
public final class LuceneKeywordAnalyzer {

    private LuceneKeywordAnalyzer() {
    }

    /**
     * @param type 配置值，当前仅支持 bigram，未知值回退 bigram 并告警
     */
    public static Analyzer create(String type) {
        if (type != null && !type.isBlank() && !"bigram".equalsIgnoreCase(type.trim())) {
            log.warn("未知的 lucene 分词器配置: {}，回退 bigram", type);
        }
        return new BigramAnalyzer();
    }

    /**
     * 中英混合二元分词分析器；Analyzer 线程安全，索引与检索共用一个实例
     */
    private static final class BigramAnalyzer extends Analyzer {

        @Override
        protected TokenStreamComponents createComponents(String fieldName) {
            StandardTokenizer tokenizer = new StandardTokenizer();
            // 单参构造即对 Han/平假名/片假名/谚文 全部做二元切分，ASCII 词项原样透传
            return new TokenStreamComponents(tokenizer,
                    new LowerCaseFilter(new CJKBigramFilter(tokenizer)));
        }
    }
}
