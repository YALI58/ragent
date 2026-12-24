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
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 生成链冒烟：两个框架各用「自己的编排」完成一次真实问答
 * <p>
 * 指标跑批只测检索（LLM 会话不稳定且慢，掺进指标会淹没检索差异），
 * 但「框架编排链路真的通」需要证据——本服务按场景各发一条请求，
 * Spring AI 走 ChatClient + RetrievalAugmentationAdvisor，
 * LangChain4j 走 AiServices + ContentRetriever，返回框架生成的一句话答案
 * <p>
 * 两个框架的 chat 客户端都指 NIM（OpenAI 兼容端点），且都不发 reasoning_effort
 * ——NIM 方言只认 chat_template_kwargs（见 ops-notes #2），框架默认请求体恰好干净
 */
@Slf4j
@Service
@ConditionalOnProperty(prefix = "ragent.lab", name = "enabled", havingValue = "true")
public class LabSmokeService {

    private final SpringAIRagAdapter springAIRagAdapter;
    private final LangChain4jRagAdapter langChain4jRagAdapter;
    private final LabProperties labProperties;

    @Value("${ai.providers.nim.url}")
    private String nimBaseUrl;

    @Value("${ai.providers.nim.api-key}")
    private String nimApiKey;

    @Value("${agent.chat.model}")
    private String chatModelName;

    public LabSmokeService(SpringAIRagAdapter springAIRagAdapter,
                           ObjectProvider<LangChain4jRagAdapter> langChain4jRagAdapter,
                           LabProperties labProperties) {
        this.springAIRagAdapter = springAIRagAdapter;
        // langchain4j 依赖未引入时该 bean 缺席，spring_ai 场景仍可冒烟
        this.langChain4jRagAdapter = langChain4jRagAdapter.getIfAvailable();
        this.labProperties = labProperties;
    }

    /**
     * @return 框架生成的答案（截断防刷屏）
     */
    public String smoke(LabScenario scenario, String question) {
        return switch (scenario) {
            case SPRING_AI -> smokeSpringAi(question);
            case LANGCHAIN4J -> smokeLangChain4j(question);
            case NATIVE -> throw new IllegalArgumentException("native 链路的冒烟走 /agent/v1/chat，不在实验室");
        };
    }

    /**
     * Spring AI 编排：ChatClient + RetrievalAugmentationAdvisor
     * advisor 内部 = VectorStoreDocumentRetriever（我们的适配 VectorStore）→ 查询增强 → 答案生成
     */
    private String smokeSpringAi(String question) {
        // 2.x 连接信息（baseUrl/apiKey）直接放 options，由 OpenAiSetup 内部建 sync+async 双客户端
        // openai-java 官方 SDK 拼路径 /chat/completions，NIM 端点带 /v1 前缀，baseUrl 必须补全
        var chatModel = org.springframework.ai.openai.OpenAiChatModel.builder()
                .options(org.springframework.ai.openai.OpenAiChatOptions.builder()
                        .baseUrl(nimBaseUrl + "/v1")
                        .apiKey(nimApiKey)
                        .model(chatModelName)
                        .build())
                .build();
        var advisor = org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor.builder()
                .documentRetriever(org.springframework.ai.rag.retrieval.search.VectorStoreDocumentRetriever.builder()
                        .vectorStore(springAIRagAdapter)
                        .topK(labProperties.getTopK())
                        .build())
                .build();
        String answer = org.springframework.ai.chat.client.ChatClient.create(chatModel)
                .mutate()
                .defaultAdvisors(advisor)
                .build()
                .prompt().user(question).call().content();
        log.info("[实验室冒烟][spring_ai] question={} answer={}", question, abbreviate(answer));
        return answer;
    }

    /**
     * LangChain4j 编排：AiServices 声明式助手 + ContentRetriever 自动 RAG 增强
     */
    private String smokeLangChain4j(String question) {
        if (langChain4jRagAdapter == null) {
            throw new IllegalStateException("langchain4j 依赖未引入，无法冒烟");
        }
        ChatModel chatModel = OpenAiChatModel.builder()
                .baseUrl(nimBaseUrl + "/v1")
                .apiKey(nimApiKey)
                .modelName(chatModelName)
                .build();
        LabAssistant assistant = AiServices.builder(LabAssistant.class)
                .chatModel(chatModel)
                .contentRetriever(langChain4jRagAdapter)
                .build();
        String answer = assistant.answer(question);
        log.info("[实验室冒烟][langchain4j] question={} answer={}", question, abbreviate(answer));
        return answer;
    }

    private static String abbreviate(String answer) {
        if (answer == null) {
            return "null";
        }
        return answer.length() <= 160 ? answer : answer.substring(0, 160) + "...";
    }

    /**
     * 检索证据回显：冒烟后顺手打印两框架各自拿到的 chunk id 序列，编排差异肉眼可见
     */
    public List<RetrievedChunk> springAiDocuments(String question, int topK) {
        return springAIRagAdapter.similaritySearch(
                org.springframework.ai.vectorstore.SearchRequest.builder()
                        .query(question).topK(topK).similarityThresholdAll().build())
                .stream()
                .map(doc -> RetrievedChunk.builder()
                        .id(doc.getId()).text(doc.getText()).build())
                .toList();
    }
}
