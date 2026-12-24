# SIGNATURE.md — what makes this repo not-a-template

**Persona:** 校招 Java 后端候选人，简历上要有一个别人复制不走的 RAG 实验模块——
不是「我调过 LangChain4j」，而是「我在同一套存储基建上量化对比过两个框架的编排策略」。

**Complaint (verbatim):** "框架 RAG 教程全是 hello world，同一个知识库换框架到底指标差多少，
没人给数字。"

**Design DNA（后端实验模块，无 UI——技术参数代行视觉参数职责）:**
- 对比公平性常量：RRF k=20，与生产 `rag.fusion.rrf-k` 严格对齐，不许实验侧私调
- 三场景同进同出：`LabRetrieval` 接口统一出口 `List<RetrievedChunk>`（rank 序），
  指标计算器对框架零感知
- 报告格式与魔改 B 逐字段同构（scenario/caseId/hit/recall/mrr/precision/latencyMs + summary 行）

**Signature Move:** 「公平性载体类」——`SharedHybridRetrieval` 是三种编排唯一的
向量+关键词+RRF 组合点，Spring AI 适配器与 LangChain4j 适配器都注入它，
任何一侧私改检索行为都会在 diff 里现形。

**Signature lands at:**
1. `SpringAIRagAdapter.similaritySearch` —— 委托 SharedHybridRetrieval
2. `LangChain4jRagAdapter.retrieve` —— 委托 SharedHybridRetrieval
3. `NativeLabRetrieval`（经生产引擎）的报告与两者指标同表呈现，k=20 同源

**Excluded defaults:** 拒绝「hello-world 框架 demo」（InMemoryVectorStore + 演示密钥）、
拒绝在实验代码里硬编码模型名/密钥（全部走配置）、拒绝实验 bean 泄漏进生产链路
（ragent.lab.enabled 条件装配 + starter autoconfigure 排除）。
