# BLUEPRINT — 双框架 RAG 实验室（ragent 魔改 C）

> 批准时间：2026-12-23 · 决策点 A/B/C/D 全按推荐执行
> 变更记录：见文末「实现漂移记录」

## §1 成功判据
- SC1 `POST /api/ragent/rag/lab/run` 以同一 golden set 跑多场景（native / spring_ai / langchain4j），返回三栏指标表（HitRate/Recall/MRR/Precision/avg/p95）
- SC2 spring_ai 链路：Spring AI 自有 ChatModel + Advisor（NIM + Ollama），存储适配我们的 PG+Lucene 双路
- SC3 langchain4j 链路：其自有 AiServices + ContentRetriever，存储适配同一套基建
- SC4 报告 JSONL 落盘 `./data/lab/reports/`
- SC5 `mvn -o package` 过；现有 chat E2E 与评测回归不破

## §2 设计原则
- 适配不重造：检索组件（VectorRetrieverService / KeywordRetrieverService / RRF）复用现有 bean
- 实验隔离：lab bean 全部挂 `ragent.lab.enabled=true`
- 公平性：三场景共享同一向量/关键词/RRF 原语（k=20 与生产 rrf-k 对齐）；变量隔离在框架编排层
- 单例容错：某场景失败记零分不炸整场

## §3 流程全图
| 阶段 | 输入 | 输出 | 失败路径 |
|---|---|---|---|
| 加载金标 | JSONL | GoldenCase[] | 缺失 → 400 |
| 场景循环 | scenario × case | List<RetrievedChunk> | 单例异常 → 零分继续 |
| 指标计算 | RetrievalView | CaseMetrics | 纯函数，无失败路径 |
| 报告 | metrics | 三栏表 + JSONL | 落盘失败 → 告警不阻断 |

## §4 文件清单（全部新增，零上游文件改动）
```
rag/pom.xml                                       + spring-ai 2.1.1 / langchain4j 1.25.0（BOM）
rag/src/main/java/.../rag/lab/
├── BLUEPRINT.md / SIGNATURE.md（本文件与签名文件，repo 根）
├── LabProperties.java        ragent.lab 配置
├── LabScenario.java          枚举 native / spring_ai / langchain4j
├── LabRetrieval.java         统一检索出口接口
├── NativeLabRetrieval.java   原生链路 baseline
├── SharedHybridRetrieval.java 双路+RRF 组合原语（三场景共享，公平性载体）
├── SpringAIRagAdapter.java   实现 Spring AI VectorStore（只读），similaritySearch→双路+RRF
├── SpringAILabRetrieval.java LabRetrieval 实现 + ChatClient/Advisor 冒烟链
├── LangChain4jRagAdapter.java 实现 LangChain4j ContentRetriever，retrieve→双路+RRF
├── LangChain4jLabRetrieval.java LabRetrieval 实现 + AiServices 冒烟链
├── LabReport.java / LabRunner.java / LabController.java
bootstrap/src/main/resources/application.yaml     + ragent.lab 配置块
```

## §5 批次
1. 骨架跑通：LabProperties/Scenario/接口/Native/Runner/Controller → native 场景出报告 ✅（已验收：8 用例全指标输出）
2. Spring AI 通道：依赖 + VectorStore 适配 + LabRetrieval → spring_ai 栏
3. LangChain4j 通道 + 冒烟：ContentRetriever 适配 + AiServices + 生成链冒烟 + 三栏报告

## §6 验收
- 批1：`{"scenarios":["native"]}` → 三指标非空 ✅
- 批2：+`"spring_ai"` → 日志见 Spring AI 客户端调用；指标输出
- 批3：+`"langchain4j"` → 三栏齐；JSONL 末行 summary；chat 冒烟正常
- 终验：`mvn -o -q package` 零错 + `/rag/eval/batch` 仍通

## §7 范围锁
- 不做生成质量评测（LLM-as-judge）；不做流式 SSE 对比；不做 UI；不建新向量库组件；不改现有 agent/chat/评测链路

## §8 决策点（已答）
- A 检索阶段为主 + 批3 生成冒烟 ✔
- B Spring AI 2.1.1（Boot 4.x 适配线；1.x 不兼容故走蓝图容错路径）+ LangChain4j 1.25.0 ✔
- C rag 模块内 `rag/lab/` ✔
- D `ragent.lab.enabled` 条件装配 ✔

## 实现漂移记录（spec-to-repo 漂移规则）
1. **LangChain4j 适配层从 EmbeddingStore 改为 ContentRetriever**：
   EmbeddingSearchRequest 只携带 query 向量不携带文本，关键词通道在存储层无从实现；
   ContentRetriever.retrieve(Query) 携带原始文本，双路混合检索才有落点。
   这也构成一个实验发现：Spring AI 的 VectorStore 语义是「文本驱动」（SearchRequest.query），
   天然支持混合检索；LangChain4j 的 EmbeddingStore 是「向量驱动」，文本编排在更高层。
2. **Spring AI RAG advisor 用 RetrievalAugmentationAdvisor**（spring-ai-rag），
   而非蓝图所写 QuestionAnswerAdvisor：2.x 已移除后者。
3. **Spring AI 依赖从 starter 改为模型模块**（spring-ai-openai / spring-ai-ollama）：
   starter 的 autoconfigure 会在 Boot 4.1 主上下文强装配框架 bean，破坏实验隔离原则。
