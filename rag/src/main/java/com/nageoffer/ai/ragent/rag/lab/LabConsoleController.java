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

import cn.hutool.core.io.IoUtil;
import com.nageoffer.ai.ragent.framework.convention.Result;
import com.nageoffer.ai.ragent.framework.web.Results;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

/**
 * 图形化测试台：单文件 HTML（零外部依赖、离线可开），
 * 在浏览器里完成三场验收——三场景质量对比、通道 A/B、双框架生成链冒烟
 * <p>
 * 页面自身放行（sa-token exclude），凭据由页面调 /auth/login 现取、仅存内存，
 * 所有写操作仍走鉴权头——测试台不引入免鉴权的数据通路
 */
@Slf4j
@RestController
@RequestMapping("/rag/lab")
@ConditionalOnProperty(prefix = "ragent.lab", name = "enabled", havingValue = "true")
public class LabConsoleController {

    private static final String CONSOLE_HTML = "lab/lab-console.html";

    @GetMapping(value = "/console", produces = MediaType.TEXT_HTML_VALUE)
    public String console() {
        try {
            return IoUtil.read(new ClassPathResource(CONSOLE_HTML).getInputStream(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.error("测试台页面读取失败: {}", e.getMessage());
            return "<pre>lab console resource missing: " + CONSOLE_HTML + "</pre>";
        }
    }

    /**
     * 健康探针：登录前页面 JS 可用它判断服务在线（不需要 token）
     */
    @GetMapping(value = "/ping", produces = MediaType.APPLICATION_JSON_VALUE)
    public Result<String> ping() {
        return Results.success("lab-console-ready");
    }
}
