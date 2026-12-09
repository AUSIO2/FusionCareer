# 2026-10-13/14 上游更新整合与上线准备

状态：2026-10-14 已将新功能和调用限制统一发布至正式环境，Java、Python、前端及正式 HTTPS 验收通过。

## 固定来源与边界

| 来源 | 本次固定版本 | 新内容 |
| --- | --- | --- |
| chenxin1209/FusionCareer-Algorithm main | `216e4054acb68ea5b2e7b8b3c82219109912319e`，10 月 11 日 | 岗位定向简历建议契约、Markdown 近重复去重 |
| daixintongtt-code/FusionCareer-View-1 main | `7a3103e4d16d7e72c79ea2149529d14cd41dc874`，10 月 9 日 | 简历来源/文件选择呈现、建议排版、管理员草稿分类列 |
| 正式 Backend | `d80971c` 基础提交及本地整合补丁 | 继续使用正式 Java、Python、登录、存储、单 Agent 与提案状态机 |
| 正式 View | `03602aa` 基础提交及本地整合补丁 | 只吸收上游视觉，不替换鉴权、接口、Session 或投递协议 |

2026-10-14 再次读取两个上游 main 的远端 SHA，仍为以上版本。Algorithm 的 101 个文件保持上游原字节，PROVENANCE 逐文件校验；功能安全适配在 vendor 目录之外。

保留既有新闻学院建筑背景、中央毛玻璃、复旦红及正式页面文案；不引入上游独立 Agent、临时上传 API 或新登录逻辑。保留 10/07 已上线的卡片决策状态、草稿全文搜索、UIS 姓名修复及 10/10 长文章结构化。

## 新能力与数据保护

### 1. 岗位定向简历建议

- 作为当前 Agent 的固定只读 `advise_resume` Tool，岗位取自本轮页面绑定，模型不能指定用户或任意岗位。
- 支持在线简历、本人文件库中的选定文件、使用正式上传接口新增文件。新上传文件仍进入文件库，`updateProfile=false`，不覆盖在线简历。
- Java 检查当前用户、epoch/run、本轮附件和岗位可见性，仅传必要的脱敏简历证据。姓名、联系方式、基础身份字段和鉴权信息不进入顾问输入。
- 结构化呈现岗位要求对照、修改顺序、条件化示例、待核实问题，不编造用户经历或量化成果，不创建修改提案。
- `resume_advice` SSE 事件经 Java 严格字段/长度/数量/版本校验再保存，历史消息恢复相同结果；已变更资源标为历史建议，岗位下线后不提供有效岗位链接。
- 建议与原岗位卡、操作引用共存。失败/取消的运行不将半成品卡片恢复为完成结果。

### 2. 正文近重复去重

- 原生 `native_job_structure` 使用三字 shingle、MinHash128、LSH 0.6 候选召回、exact Jaccard 0.85 最终判定。相似度和摘要均有审计信息。
- 只有非空岗位批次成功写入正式 Java 后，才在同一 SQLite 事务完成文章并建立 canonical；失败、取消和空结果不进入 canonical。
- 只允许与已成功文章直接比较，不将被跳过的“相似邻居”扩展成传递性去重。
- 每组最多 64 篇懒认领，heartbeat 续租；所有终态更新有 claim CAS 和有效租约约束，模型调用及 Java 写前复核原文摘要。
- 现有文章状态不清空，不自动重跑积压。被去重的文章可通过管理员显式重新入队，获得一次 bypass；不启用额外采集计划或全量 drain。
- 旧 `algorithm_job_batch / algorithm_job_pipeline` 关闭 vendor 的抽取前落盘去重，避免一次失败导致下一次永久跳过；新的安全去重能力由正式原生工作流提供。
- 固定 `datasketch>=1.6,<2`，已验证上游历史写入/重载兼容。LSH 阈值高于最终 Jaccard 阈值会在启动配置校验时拒绝。

### 3. 前端增量

- 文件选择、只读建议面板、长内容列表与表格排版；管理员草稿箱增加分类和子分类，保留全文搜索和分页。
- 手机岗位详情改为单列并限制导航间距，320px 至桌面无整页横向溢出。
- 岗位详情切换 ID 时清理旧数据，迟到的岗位、问卷、投递、上传回调不得覆盖新岗位或关闭新表单。
- 正式 API、投递答卷格式和原有确认流程不变。

## 配置与超时预算

新增开关和超时都是环境配置，不在页面写死；命名 Tool 超时覆盖原分类默认值。

| 配置 | 发布建议 |
| --- | --- |
| `AI_CHAT_RESUME_ADVICE_ENABLED`（Java 与 Python） | `true`，可单独回滚关闭入口 |
| `AI_CHAT_RESUME_ADVICE_TIMEOUT_SECONDS` | `150` |
| `AI_CHAT_RESUME_ADVICE_LLM_TIMEOUT_SECONDS` | `45`，首次及一次格式修复共享预算 |
| `AI_CHAT_TOOL_TIMEOUTS` | 合并原配置，保留 recommend110/search8/parse90/analyze90，增加 advise150 |
| `AI_CHAT_RUN_TIMEOUT_SECONDS`（Python） | `180` |
| `AI_CHAT_TOPIC_TIMEOUT_SECONDS`（Python） | `6`，含 SDK 重试；超时与异常结果放行 |
| `AI_CHAT_DAILY_MESSAGE_LIMIT`（Java） | `100`，上海自然日；幂等重放不重复计数 |
| `AI_CHAT_UPSTREAM_TIMEOUT_SECONDS`（Java） | `210` |
| `AI_CHAT_STREAM_TIMEOUT_MS`（Java） | `230000` |
| `AI_CHAT_RUN_LEASE_SECONDS`（Java） | `270` |
| `AGENT_CONTEXT_TTL_SECONDS` | 保留 `300` 或更长，不缩短既有期限 |
| `ARTICLE_DEDUP_ENABLED` | `true`，有异常可独立设 false |
| `ARTICLE_DEDUP_NGRAM / NUM_PERM` | `3 / 128` |
| `ARTICLE_DEDUP_LSH_THRESHOLD / JACCARD_THRESHOLD` | `0.6 / 0.85` |

网关现有 SSE 超时必须大于 Java 230 秒；发布前读取线上绑定文件确认，不用仓库模板覆盖 Nginx。`BACKEND_BASE_URL` 继续走反向隧道 `127.0.0.1:19100`。

## 调用额度与主题限制

本次统一发布每日 100 次额度、低成本主题判定和临时封禁。主题判定使用 `deepseek-v4-flash`、关闭思考、最多 80 tokens；不相关消息停止后续 Tool 和主模型调用。第 3 次不相关起封禁 1 小时，随后倍增，最长 7 天。

每日计数和封禁由 Java 的用户 Session 行锁保护。清空或重置聊天不清除计数、违规次数或封禁；重置递增 epoch 并让旧 AgentContext 失效。存在的 session 重置后返回 `exists=true` 和新 epoch，前端仍按接口返回刷新会话。

主题判定已增加独立可配置的 6 秒总超时，覆盖 SDK 重试；超时、模型故障、缺字段或非布尔分类结果均放行，用户取消正常传播。新 Java 启动前必须增量迁移四个 guard 字段；回滚应用不删除字段或使用量数据。

## 发布顺序与回滚

1. 读取当前生产 Agent/Java 镜像 ID、Compose 完整文件链、启动参数、网络、挂载、工作流来源及公开配置。此前部署记录仅供对照，不等于本次现场核验。
2. 为两端旧镜像留独立回滚标签，保存权限 600 的私有环境备份和 inspect 信息；通过 SQLite backup API 备份文章数据库，保存前端 index 及旧资源。
3. 使用仓库外唯一目录冻结含本地补丁的源码，校验 vendor 和逐文件 hash；捕获期间源变化则中止，不能将 HEAD 当作整包代码来源。构建 `linux/amd64` Java 和 Agent，验证非 root、依赖、只读 Tool、长文章与去重迁移。
4. 合并新增配置，保留所有旧密钥、隧道、volume 和 host Compose 链。只重建需要的应用服务，不动 MySQL、Nginx、隧道，不用 `--remove-orphans`。
5. 先上兼容的新 Java 桥接，再切换 Python Agent；只读简历功能两端都健康后再发布前端。新增列如确需迁移，应先执行并验证，禁止直接用完整 schema.sql 初始化生产。
6. 前端先复制全部新 assets，保留旧 hash 资源，最后原子切换 index；不重启 Nginx，不更名已绑定的配置文件。
7. 验收正式 TLS 入口、登录、健康检查、SSE、三种简历来源、消息刷新恢复、已拒绝卡片状态、草稿全文搜索、长文尾部岗位和重复正文的小样本。测试使用专用样本，去重 smoke 不自动处理线上积压。
8. 发生异常先关闭新功能开关，或用保存的完整 Compose 链及旧镜像恢复应用；前端回切旧 index。保留兼容 SQLite/MySQL 新字段，只有确认一致性受损才恢复备份，避免抹去发布后的真实用户数据。

## 验收与工件

- Python：最新全量 `326 passed`，无失败、无跳过；包含主题检查的独立超时、错误形状放行和取消回归，2 个依赖弃用警告。
- 前端：`25 passed`；构建成功；简历交互及 5 个宽度、岗位路由迟到响应浏览器验收通过。
- Java：独立测试库、每类独立 JVM 全量 `200 passed`，无失败、无跳过。包含建议桥接、真实 SSE、持久化/历史、岗位与简历版本、权限、拒绝提案、全文搜索及清空/重置不能绕过限制。
- Java 普通复用 JVM 全量会出现测试 Batch 事务污染；岗位查询独跑 `26/26` 通过、独立 JVM 全量全部通过。不通过清空共享测试库掩盖问题，不改生产查询来迁就测试污染。
- Java 验收日志：`/tmp/fusioncareer-quota-reset-release-oct14.log`；测试库 `fusioncareer_quota_reset_oct14_release`。
- 前端本次入口：`assets/index-Ddo4u_jj.js`；index SHA-256 `d6dcd0eb0e955baa52ad8a185d91dc92f43bd429503f76f59197f9dce2e58ff5`。
- 生产切换：Java、Python 与前端均已完成，Agent 为 healthy，重启次数 0；MySQL、Nginx 和 SSH 隧道未重建。
- 前端发布目录：`outputs/frontend-release-20261014.xN5l3I/`，含 `frontend-dist.tgz`、包含本地补丁的 `frontend-source.tgz` 及 `RELEASE-MANIFEST.json`。
- 前端 dist 包 SHA-256：`8f4ae9ce099548b35154547519c611ea6c33a60a75d40da060639a4c0c7a53c8`。
- 前端 source 包 SHA-256：`903ae2e65d24b6ebd46a853817c1526f721c1d68b23b50195d38044e59dc7cdf`。

## 正式发布版本与验收

- 发布标签：`combined-20261014-216e405-r2`，两端均为 `linux/amd64`。
- Java 镜像 ID：`sha256:c3e2e6c67c11e107706e9a5ecfb58338b355a63f4cb2328f1d921882528f5216`。
- Java JAR SHA-256：`c72482e802f4166338fd9f6daa79b712a97e3a507343e70fd1eeb1de570e6d35`，本地候选与正式容器一致。
- Agent 镜像 ID：`sha256:7a140231aacc1f985df6f463dea555b12f229c63df1b9ca3f61d48a192f097cd`，非 root 用户运行。
- 本地最终工件：`/tmp/fusioncareer-combined-20261014-216e405-r2.zl3Mhj`，包含冻结源码、来源清单、两个镜像包、配置参考及 SHA256SUMS。
- 冻结源码 599 文件、159 个 Python 源文件；源码包 SHA-256 `2d911d074e75fdb7471b4ee4a8f78657636274516375b44ae691ab5dcdaea022`。捕获一致性及全部必需源码 hash 校验通过。
- Java 镜像包 SHA-256 `bcd8b3877cf08c15914bb3e2800b1eb9990ce31e23bb5215266db193edb6e619`；Agent 镜像包 SHA-256 `49921a645afc6e2c0f1d9b26c50df231d44fbda07242f50ae9508a993ad8e2c7`，两台服务器加载前校验通过。

首次候选因打包过滤误排除了 `app/runtime`，在镜像内验收被拦截，未切换生产。修正版保留该源码包，增加完整 Python 源码清单门禁，并确认 QA 加载的是 Uvicorn 实际使用的 `/app/app`。

上线验收结果：

- 本地及生产机候选镜像的 7 组隔离 QA 通过：完整来源/hash、依赖、长文覆盖、临时 SQLite claim/去重/重排、建议契约、主题超时及合成 SSE。没有真实用户数据、网络、LLM 或业务写入。
- 真实模型 smoke 使用合成岗位/简历：主题分类响应来自 `deepseek-v4-flash`；只读建议生成 5 项要求对照、4 项建议，未修改简历、未写 Java。
- Python 原生工作流仍为 builtin `input_json_obj → native_job_structure`；状态 IDLE。SQLite integrity_check 为 ok，审计表与去重字段齐全。
- 发布后的文章状态：16,162 COMPLETED、728 SKIPPED、3 QUARANTINED、3 RETRY_WAIT；当时 pendingCount 为 3。本次未自动启动积压 drain 或新增采集任务。
- Java 四个额度/封禁字段增量迁移并核对类型、空值和默认值，聊天数据保留。
- 应用环境、启动参数、CPU/内存、网络和持久挂载与部署前逐项核验；仅增加批准的新配置，原有凭据不进入源码包。
- 正式 HTTPS Java/Agent health 通过；22 个前端文件与冻结包全部 SHA 匹配，TLS 正常验证；统一认证跳转 HTTP 302 至 `id.fudan.edu.cn`。
- 匿名 Assistant 为 401，外部 Java/Python 内部接口为 404。
- 正式静态包的简历建议、岗位路由、原助手、提案拒绝及草稿全文搜索浏览器回归通过。所有 API 都使用隔离测试响应，没有真实写入。

Java 重启后原登录会话可能失效，请刷新并重新登录。聊天历史、个人资料、简历和文件库保留。

现有页面的懒加载 CSS 仍引用外部图标样式；CDN 故障可能影响该页面加载。这不是本次新增逻辑，本次未扩大修改范围；浏览器测试为外部样式提供隔离响应，避免测试主动中止 CSS 导致假失败。

## 生产备份与回滚位置

- Java：`/data/fusioncareer/releases/20261014-combined-pklwnN`，含完整 MySQL 私有备份、旧容器/环境快照及 `rollback-backend.sh`。
- Python/前端：`/home/vmadmin/fusioncareer/releases/20261014-combined-pklwnN`，含 SQLite 备份、旧静态目录、环境快照、`rollback-agent.sh` 和 `rollback-frontend.sh`。
- 旧镜像分别保留 `fusioncareer-backend:rollback-combined-20261014` 与 `fusioncareer-agent:rollback-combined-20261014` 标签。
- 配置/数据库备份仅保存在服务器受限目录。回滚只恢复应用与旧 index，保留数据库新增列、使用量和发布后的用户数据；先回滚前端，再按需回滚 Agent/Java，不重建 MySQL、Nginx 或隧道。

## 20:00 Agent 健康热修

19:30 官网定时抓取在 AsyncIO Skill 中直接执行同步 `requests` 重试，阻塞单 Uvicorn 事件循环并造成 health timeout。抓取数据未损坏；重启中止该轮阻塞任务后，已将官网抓取、公众号 daily 和公众号 bootstrap 三个同步入口改为 `asyncio.to_thread()`。

- 热修镜像：`fusioncareer-agent:combined-20261014-216e405-r3-healthfix`
- 镜像 ID：`sha256:79062f264a32893331e52f7ab906dcf93a000c5d34fc43e306b91214deb0f772`
- 发布目录：`/home/vmadmin/fusioncareer/releases/20261014-agent-healthfix-TdzXSD`
- 回滚标签：`fusioncareer-agent:rollback-healthfix-20261014`
- 验收：容器 healthy、重启次数 0、连续 5 次本机 health 通过、正式 HTTPS Java/Agent health 通过；算法提交仍为 `216e4054acb68ea5b2e7b8b3c82219109912319e`，主题检查保持启用。
