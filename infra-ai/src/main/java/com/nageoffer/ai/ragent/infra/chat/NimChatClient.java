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

package com.nageoffer.ai.ragent.infra.chat;

import com.google.gson.JsonObject;
import com.nageoffer.ai.ragent.framework.convention.ChatRequest;
import com.nageoffer.ai.ragent.framework.trace.RagTraceNode;
import com.nageoffer.ai.ragent.infra.enums.ModelProvider;
import com.nageoffer.ai.ragent.infra.model.ModelTarget;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * NVIDIA NIM 托管推理 ChatClient（OpenAI 兼容）
 * <p>
 * 思考方言是 vLLM 系的 chat_template_kwargs.enable_thinking 布尔：
 * 顶层 enable_thinking 会被 NIM 网关的内容审核拒绝，必须走 chat_template_kwargs
 */
@Slf4j
@Service
public class NimChatClient extends AbstractOpenAIStyleChatClient {

    @Override
    public String provider() {
        return ModelProvider.NIM.getId();
    }

    @Override
    protected boolean supportsEnableThinkingParam() {
        return false;
    }

    @Override
    protected void customizeRequestBody(JsonObject body, ChatRequest request) {
        JsonObject templateKwargs = new JsonObject();
        templateKwargs.addProperty("enable_thinking", Boolean.TRUE.equals(request.getThinking()));
        body.add("chat_template_kwargs", templateKwargs);
    }

    @Override
    @RagTraceNode(name = "nim-chat", type = "LLM_PROVIDER")
    public String chat(ChatRequest request, ModelTarget target) {
        return doChat(request, target);
    }

    @Override
    public StreamCancellationHandle streamChat(ChatRequest request, StreamCallback callback, ModelTarget target) {
        return doStreamChat(request, callback, target);
    }
}
