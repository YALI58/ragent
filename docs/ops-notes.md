# ragent 魔改环境踩坑手记

> 本机开发环境调试中踩过的真实故障与修法，按诊断价值排序。

## 1. RocketMQ consumer 注册成功但一条消息都不消费

**症状**：`DefaultRocketMQListenerContainer running` 日志正常、broker 侧 `consumerConnection` 能看到订阅，
但 `consumerProgress` 的 Diff 永远卡死、Consume TPS=0、`Inflight=0`。

**诊断抓手**（按顺序）：
1. `mqadmin consumerProgress -g <cg> -n <namesrv>` —— Diff 不动即消费停摆；
2. `jstack <pid> | grep ConsumeMessageThread` —— **消费线程池一个线程都没有**，
   说明 client 侧 rebalance 从未生成 pullRequest（PullMessageService 在 `pullRequestQueue.take()` 空等）；
3. broker 日志里 consumer 注册正常 → 排除网络/订阅问题，锁定 client-broker 版本兼容。

**根因**：broker 镜像 5.2.0 + client 5.3.2（rocketmq-spring 2.3.6 自带）组合，
rebalance 链路不兼容。

**修法**：broker 升到与 client 同版 `apache/rocketmq:5.3.2`，重建容器后立即恢复。

## 2. NIM API 400 Invalid request（模型明明活着）

**症状**：chat 链路 645ms 即 `BadRequestException: OpenAI API error in streaming response: Invalid request`，
但 curl 直连同一模型（流式/非流式）都 200。

**根因**：`agent.chat.reasoning-effort: max` 使 agentscope 在请求体里发 `reasoning_effort`
（OpenAI o 系参数），NIM 只认 `chat_template_kwargs.enable_thinking` 方言。

**修法**：删掉该配置。curl 对照验证：带 `reasoning_effort` → 400；带 `chat_template_kwargs` → 200。

## 3. pkill -f 自杀陷阱

**症状**：`pkill -f "bootstrap-0.0.1-SNAPSHOT.jar"` 执行后当前命令整体超时无输出，
新进程也没起来。

**根因**：shell 工具以 `bash -c '...'` 执行，命令行里含同样的 jar 字符串，
`pkill -f` 把正在执行的 shell 自己杀了——连带还没完成 setsid 脱离的新进程。

**修法**：杀服务进程用 `pkill -x java`（配合 pgrep 先确认）或按 PID 杀；
启动服务的命令后面必须跟 `sleep`（让 setsid 完成脱离），不能以 `exit 0` 收尾。

## 4. docker 容器运行时配置随宿主机重启丢失

**症状**：redis `requirepass` 是用 `config set` 运行时设的，宿主机重启容器重建后密码消失，
应用报 `ERR AUTH called without any password configured`。

**假象**：`redis-cli -a 123456 ping` 返回 PONG 会让人以为密码还在——
无密码时 `-a` 的 AUTH 被拒但 PING 照常成功，stderr 必须保留才能看到真相。

**修法**：容器重启后重新 `config set requirepass`；验证时不要丢 stderr。
同理：`/tmp` 下的脚本、日志、mnemo 记忆服务都会随宿主机重启消失，重要产物放项目目录。

## 5. Lucene 关键词后端接入时的三个 API 坑（9.12.0）

- `QueryBuilder` 在 `org.apache.lucene.util`（不在 search/queryparser 包）；
- `CJKBigramFilter` 构造器是 `(TokenStream)` / `(TokenStream, int flags)`，无 `Mode` 枚举；
- 文档计数用 `writer.getDocStats().numDocs`（public 字段，不是方法）。

## 6. 检索归因验证法

问答链路是否真的走了关键词通道，看日志三连：
```
通道 KeywordSearch 完成 ✓ - 检索到 N 个 Chunk，耗时：Xms
RRF 融合完成 - 通道数: 2
检索归因 - 融合池按通道: 向量=N 关键词=N
```
设计问题测试时，文档里放精确错误码（如 ERR-7731-A），关键词通道的命中即其价值证据。

## 7. 离线评测使用法（魔改 B）

```bash
# 登录拿 token，然后：
curl -X POST /api/ragent/rag/eval/batch \
  -d '{"goldenSetPath":"/abs/path/golden.jsonl","topK":5}'
```

- 场景切换：跑批时翻转内存里的通道开关（finally 恢复），不改配置不重启，
  A/B 变量隔离到「关键词通道开/关」本身
- golden set 判定与 chunkId 解耦（mustContain 子串锚点 + docName 业务码），
  换 embedding 模型重建库评测集不用动
- 指标：HitRate / Recall / MRR / Precision + 延迟（avg/p95）；
  nDCG 刻意不做——子串锚点没有分级相关度，硬凑的数字没有解释力
- 区分度前提：语料要够大（几十 chunk 级），demo 集 4 chunks 条条 top1 命中，
  指标全满分属正常，扩语料后才看得出 A/B 差异
- 延迟瓶颈在 rewrite + intent 的 LLM 调用（秒级），检索本身毫秒级——
  读延迟指标时先分层

## 8. 双框架实验室使用法（魔改 C）

```bash
# 三栏检索对比（native / spring_ai / langchain4j）
curl -X POST /api/ragent/rag/lab/run \
  -d '{"goldenSetPath":"/abs/path/golden.jsonl","topK":5}'
# 生成链冒烟（单场景一条真实问答）
curl -X POST /api/ragent/rag/lab/smoke \
  -d '{"scenario":"spring_ai","question":"..."}'
```

- 版本组合：Spring AI 2.1.1（Boot 4.x 线；1.x 不兼容）+ LangChain4j 1.25.0；
  openai-java 4.101.0（okhttp 客户端实现需显式引，spring-ai-openai 只传 core）
- 2.x 三个 API 变动：QuestionAnswerAdvisor 移除（改用 spring-ai-rag 的
  RetrievalAugmentationAdvisor）；连接信息（baseUrl/apiKey）进 ChatOptions 而非
  OpenAiApi builder；starter 的 autoconfigure 会在 Boot 4.1 强装配——只引模型模块
- 框架抽象不对称（实验发现）：Spring AI VectorStore 是文本驱动（SearchRequest.query），
  天然容纳混合检索；LangChain4j 的 EmbeddingStore 是向量驱动（EmbeddingSearchRequest
  无文本），混合检索只能上移到 ContentRetriever 层，且 retrieve(Query) 无 topK 形参
- openai-java 官方 SDK 拼路径不带 /v1，NIM/OpenAI 兼容端点 baseUrl 必须补全 /v1
- 公平性载体：rag/lab/SharedHybridRetrieval 是三场景唯一的双路+RRF 组合点（k=20
  与生产 rrf-k 对齐），适配器零检索裁量

## 9. 运行中的 fat jar 被重打包 → 嵌套类加载错乱

**症状**：应用运行中执行 `mvn package`（回归验证）后，已加载过的接口正常、
未加载过的类全部 `NoClassDefFoundError`——且类明明在 fat jar 里
（`unzip -l` 可见）、同 jar 其他类加载正常，报错类还是
「Spring 7 / Tomcat 11 已删除的旧 API」（极易误判成依赖冲突）。

**根因**：Spring Boot loader 对嵌套 jar 的偏移量缓存在进程内；
fat jar 被重写后偏移全部失效，懒加载按旧偏移读新文件必然错位。

**修法**：重启进程。规则：**重打包前先杀运行中的 java**；
诊断时先核对「日志里的类到底在不在 fat jar」再怀疑依赖冲突。

## 10. 测试抓过的真 bug 备忘

- 指标计算器空结果 precision = 0/0 = NaN，会沿均值聚合污染整场报告
  ——分母为 0 时记 0（MetricCalculatorTest.empty_result_scores_zero 钉住）
- RRF 断言的浮点尾数：双路求和顺序不同产生 ~1e-9 尾数差，断言 DELTA 用 1e-6
- 尾随空格的场景名 trim 后合法——「拒绝未知名」测试别把 trim 语义也拒了

## 11. 图形化测试台与识图验收（/rag/lab/console）

- 界面是断线会话的半成品与本会话 API 的互补拼图：壳（LabConsoleController +
  lab-console.html + SaTokenConfig 白名单）在上次会话已就位，端点（lab/run /
  eval/batch / lab/smoke）在本会话补齐——合流时发现字段名契约不一致
  （eval 的 ScenarioResult.name vs lab 的 .scenario，测试台共用渲染逻辑读后者，
  eval 图会静默渲染成空），统一为 scenario
- 识图验收 = puppeteer-core + DOM/几何断言，不看不截屏（tests/e2e/，
  `npm run test:e2e`）：无横向溢出（390/1280 双视口）、elementFromPoint 命中、
  面板 bounding box 无重叠、数据渲染结构一致
- 检查器三个语义坑：
  1. input 的 scrollWidth>clientWidth 是文本内部滚动，合法，别算溢出；
  2. elementFromPoint 只测视口内坐标，视口外按钮先 scrollIntoView 再测，
     否则误报「covered by null」；
  3. 跨跑批数值精确对照不可行——Ollama embedding 浮点非确定性会让临界排序
     翻转（连无 LLM 的 spring_ai/langchain4j 通道两次跑批的 precision 都会漂），
     断言降级为「场景集合一致 + 数值域合法」
