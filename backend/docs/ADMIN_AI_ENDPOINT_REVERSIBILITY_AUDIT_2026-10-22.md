# 管理端 AI：接口可逆性与执行边界调查

调查日期：2026-10-22。依据当前本地工作区源码，包含尚未提交的修改；不是线上部署状态核验。只做静态调查，未调用业务写接口、未访问生产、未修改业务代码或数据库。

后续设计见[管理端 AI 一期详细设计](ADMIN_AI_PHASE1_DESIGN.md)。用户已确定一期保留导入直接发布，AI 提案采用单人确认且允许发起人本人确认；本调查中的原改造建议以该方案为准，源码事实判断不变。

## 1. 结论

管理端 AI 可以从内容筛选、受控统计和变更提案起步，但现有管理写接口还没有统一的「审批绑定目标版本 → 执行 → 精确回退」能力。当前管理端写操作中，未发现完整的通用精确撤销机制。

1. **岗位发布/下线可做状态补偿，但不等于撤销已经发生的浏览、下载、收藏或投递。**目前没有专用批量发布/下线接口，需要经通用岗位编辑逐条修改 `status`，多次 HTTP 调用没有批次原子性。
2. **管理端删除岗位是回收，内部删除岗位是物理删除。**回收站恢复固定为 `OFFLINE`，不会恢复原发布状态、原推荐值，也会清空回收原因和时间。
3. **Excel 导入即发布。**导入和普通批量创建缺少可供管理变更单使用的逐条创建 ID 返回、业务幂等键及完整操作快照。
4. **问卷题目保存是先物理删旧题再生成新 ID。**重新填入旧文本不能恢复原题目身份；现有答案按 `questionId` 关联，题目替换存在历史解释及导出关联风险。
5. **投递审核没有撤销/更正接口；反馈回复和备注没有撤回接口。**已审核投递具有版本控制，但客户端审批请求不携带预期版本或固定批量对象清单。
6. **GET 不必然只读。**管理端反馈详情会清空全局管理员未读数，不能直接作为无副作用的分析工具。
7. **Python 管理面同时包含内容处理和运维代码执行能力。**工作流、Skill、定时任务及 reload 应与内容管理 AI 隔离；其中 Skill 上传会执行 Python 代码，reload 可能启动调度器。
8. 用户端已有提案、确认、快照、CAS 和三方比较回退，可复用其设计及基础组件；个人空间的归属模型和批次限制不适合直接扩展为管理端操作框架。

## 2. 判定口径

| 标记 | 含义 | 接入时的解释 |
| --- | --- | --- |
| R | 业务数据只读 | 无业务状态需要恢复；仍需控制数据可见范围与输出 |
| C | 已有反向状态操作或可用现有接口补偿 | 不能承诺精确恢复；外部影响和历史事件保留 |
| H | 当前没有撤销入口，或需要事前快照及专门补偿实现 | 不能把「还能再调用一次 update」当作已经支持回退 |
| D | 当前会销毁原始记录/旧配置，且无内建历史恢复 | 没有事前快照/备份时不可恢复；不是说技术上永远不能另做恢复 |
| X | 已产生的信息传播、第三方调用、费用或其他外部影响 | 与上述标签叠加；数据库恢复不能撤销这些影响 |

本文的“精确回退”指恢复指定动作改动的业务字段，并检测后续修改，追加新历史、递增资源版本；不要求抹掉日志或倒退版本号。事务失败回滚只覆盖未提交事务，不等于提交后的业务撤销。下文将“撤回岗位”解释为下线，投递撤回另作区分。

## 3. Java 管理端完整清单：36 个路由

路径为 Controller 路径，不包含网关前缀。岗位、问卷、反馈需要 `ADMIN`；用户管理需要 `SUPERADMIN`。SUPERADMIN 同时拥有 ADMIN。

### 3.1 岗位管理：12 个

| 方法与路径 | 实际行为 | 当前可逆性 / 管理 AI 接入条件 |
| --- | --- | --- |
| `GET /admin/job-post/list` | 含管理字段的分页筛选 | R；按岗位范围和字段授权，返回筛选依据 |
| `GET /admin/job-post/{id}` | 管理岗位详情 | R；含非公开信息，不能复用学生端字段权限假设 |
| `GET /admin/job-post/import-template` | 生成模板文件 | R |
| `GET /admin/job-post/structure-pending` | 转发 Python 查询积压与任务状态 | R；读取会打开 CrawlStore，不作为内容变更 |
| `POST /admin/job-post/structure` | 算法提取字段，强制 `PLATFORM + OFFLINE`，清除人工标签及预期版本，不落岗位库 | R + X；模型调用成本和原文传输已发生 |
| `POST /admin/job-post` | 创建岗位，未强制草稿；带人工标签时另走标签审计 | C，若发布则 + X；须强制草稿、记录已返回的资源 ID、保存创建快照及幂等键 |
| `POST /admin/job-post/batch` | 一事务批量创建，不接受人工标签，返回空结果 | C，若发布则 + X；需逐项 ID 和批次标识，不能通过模糊查询猜测本批创建对象 |
| `POST /admin/job-post/import` | Excel 行统一置 `PUBLISHED` 后批量创建，只返回数量 | C + X；接入前改为解析预览/草稿入库/单独发布审批 |
| `PUT /admin/job-post/{id}` | 通用编辑，含内容、推荐、状态及内部字段 | H；状态切换部分可 C，发布后 + X；一般编辑的 `expectedUpdatedAt` 可选，无完整 before/after 历史 |
| `DELETE /admin/job-post/{id}` | `RECYCLED`、取消推荐、写回收原因/时间 | C；保留实体，但没有保存原状态/推荐值；请求没有预期版本 |
| `PUT /admin/job-post/{id}/restore` | 回收记录恢复到 `OFFLINE`，清空回收原因/时间；去重副本禁止恢复 | C；不是上一个操作的精确逆操作；请求没有预期版本 |
| `POST /admin/job-post/structure-pending` | 启动清理全部结构化积压，后续可能创建/合并岗位并更新 SQLite | H + X；需要持久化任务、固定范围、逐项结果及补偿，不能当成只生成建议 |

实现依据：[管理路由](../fusioncareer-biz/src/main/java/com/fusioncareer/controller/admin/AdminJobPostController.java#L45)、[创建事务](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/JobPostServiceImpl.java#L98)、[导入强制发布](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/JobPostExcelServiceImpl.java#L103)、[通用编辑](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/JobPostServiceImpl.java#L252)、[回收与恢复](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/JobPostServiceImpl.java#L360)。数据库岗位 `status` 默认值为发布状态，不能假定省略状态就会生成草稿。

特别注意：通用 PUT 直接接收 `status`，没有统一状态迁移校验，且不经过专用回收/恢复流程。AI 应调用明确的发布、下线、回收、恢复命令；领域服务要统一校验状态和附属字段，避免留下不一致的推荐值、回收原因和时间。

### 3.2 问卷与投递：8 个

| 方法与路径 | 实际行为 | 当前可逆性 / 管理 AI 接入条件 |
| --- | --- | --- |
| `GET /admin/questionnaire/questions/{jobPostId}` | 读当前题目，必要时补虚拟简历题 `id=0` | R；返回的是当前题目，不是历史版本 |
| `POST /admin/questionnaire/questions/batch/{jobPostId}` | 一事务物理删除旧题，再插入新题及新 ID | D；须引入模板版本、保留题目身份及答案对应模板，才可可靠回退 |
| `DELETE /admin/questionnaire/questions/{jobPostId}` | 物理删除该岗位题目 | D；无软删除、版本或题目恢复 API |
| `GET /admin/questionnaire/answers/job/{jobPostId}` | 分页读取岗位投递 | R；含学生数据，需岗位范围和字段限制 |
| `GET /admin/questionnaire/answers/{id}` | 读取投递详情 | R；不能把跨学生答案任意拼接为分析上下文 |
| `PUT /admin/questionnaire/answers/{id}/review` | 仅 `SUBMITTED → REVIEWED`，写审核人、结果、意见、时间 | H，结果被读取/导出后 + X；已审核不能再次审核，无更正/撤销 API |
| `PUT /admin/questionnaire/answers/job/{jobPostId}/review-batch` | 在执行时查询该岗位所有待审核记录，单事务逐条审核 | H + 可能 X；无审批时固定 ID 清单，可能把审批后新增投递也纳入 |
| `GET /admin/questionnaire/answers/job/{jobPostId}/export` | 导出 CSV/ZIP，可含资料、简历及文件 | R + X；下载内容不能收回，应独立授权和留痕 |

依据：[问卷管理路由](../fusioncareer-biz/src/main/java/com/fusioncareer/controller/admin/AdminQuestionnaireController.java#L36)、[题目整组替换/删除](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/JobPostQuestionServiceImpl.java#L38)、[答案按题目 ID 校验](../fusioncareer-biz/src/main/java/com/fusioncareer/util/QuestionnaireAnswerValidator.java#L43)、[导出按当前题目关联文件](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/QuestionnaireExportServiceImpl.java#L262)、[审核实现](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/QuestionnaireAnswerServiceImpl.java#L497)。

审核实体有 `@Version`，MyBatis 已启用乐观锁；可以阻止服务读取之后的并发覆盖。但 [QuestionnaireReviewRequest](../fusioncareer-api/src/main/java/com/fusioncareer/dto/req/QuestionnaireReviewRequest.java#L9) 只有 passed/comments，不能证明人工审核时看到的版本仍与执行对象一致。学生端对已审核提交做回退时采用 `WITHDRAWN` 并保留审核信息，这是投递撤回补偿，不是管理员审核撤销。

### 3.3 用户管理：8 个

| 方法与路径 | 实际行为 | 当前可逆性 / 管理 AI 接入条件 |
| --- | --- | --- |
| `GET /admin/user/list` | 用户分页筛选 | R；SUPERADMIN，默认应只返回统计所需字段 |
| `GET /admin/user/{id}` | 账号信息 | R；SUPERADMIN |
| `GET /admin/user/{id}/profile` | 指定用户资料 | R；SUPERADMIN，独立敏感字段授权 |
| `GET /admin/user/{id}/resume` | 简历正文 | R；SUPERADMIN，独立敏感内容授权 |
| `GET /admin/user/{id}/resume/file/list` | 简历文件元数据 | R；SUPERADMIN |
| `GET /admin/user/{id}/resume/file/{fileId}/download` | 校验文件归属后下载 | R + X；下载副本不能收回 |
| `GET /admin/user/export` | 账号、资料、简历正文 Excel | R + X；不能因为是 GET 就归为低风险分析 |
| `PUT /admin/user/{id}/role` | 更新角色，阻止超级管理员自降级 | H + X；旧角色未存历史、无 CAS/审批；能改回角色不代表能撤销授权期间已做的操作 |

依据：[用户管理控制器](../fusioncareer-biz/src/main/java/com/fusioncareer/controller/admin/AdminUserController.java#L38)、[角色更新](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/UserServiceImpl.java#L95)。用户实体没有版本字段。角色与权限管理应保留在独立人工管理流程中。

### 3.4 用户反馈：8 个

| 方法与路径 | 实际行为 | 当前可逆性 / 管理 AI 接入条件 |
| --- | --- | --- |
| `GET /admin/feedback/list` | 反馈筛选列表 | R；注意 `onlyMine` 当前筛的是提交者 userId，不是 assigneeUserId，不可用作权限范围 |
| `GET /admin/feedback/unread-count` | 管理员未读数 | R |
| `GET /admin/feedback/{id}` | 读取详情并将该反馈 `admin_unread_count` 置 0 | H；隐式写入且不递增业务 version；分析工具需新增纯读路径 |
| `PUT /admin/feedback/{id}/claim` | 领取；可能 `PENDING → PROCESSING`；写事件 | H；强制 expectedVersion，但无取消领取/转派 API |
| `PUT /admin/feedback/{id}/status` | 按状态机修改状态/优先级及结束时间，写事件和未读变化 | C/H；部分状态可重新转 PROCESSING，不能恢复任意原状态和原时间；WITHDRAWN 禁止迁移 |
| `POST /admin/feedback/{id}/messages` | 向提交者公开回复，可能改变状态、增加未读并写事件 | H + X；无编辑/撤回，内容已被读取时不能收回 |
| `POST /admin/feedback/{id}/notes` | 追加内部备注和事件 | H；非公开但无编辑/撤回；未来应追加更正而非抹掉审计 |
| `GET /admin/feedback/{id}/attachments/{attachmentId}` | 读取反馈附件 | R + X；下载/模型传输需控制 |

依据：[反馈路由](../fusioncareer-biz/src/main/java/com/fusioncareer/controller/admin/AdminFeedbackController.java#L38)、[列表和详情副作用](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/FeedbackServiceImpl.java#L244)、[领取/状态/回复](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/FeedbackServiceImpl.java#L280)、[版本化更新及清除未读 SQL](../fusioncareer-biz/src/main/java/com/fusioncareer/mapper/UserFeedbackMapper.java#L16)、[状态机](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/FeedbackServiceImpl.java#L671)。

## 4. Java 内部接口：必须单独隔离

`/internal/**` 不经过管理 Controller 角色校验，靠 `X-Internal-Token` 验证服务身份。不能把该共享凭证或任意内部 HTTP 调用工具交给管理 AI，期待它自动继承管理员权限。

| 方法与路径 | 当前行为及可逆性 |
| --- | --- |
| `GET /internal/job-post/list`、`GET /internal/job-post/{id}` | R；管理数据范围，不等同学生可见范围 |
| `POST /internal/job-post`、`POST /internal/job-post/batch`、`PUT /internal/job-post/{id}` | 共用岗位 service；同管理端创建/编辑风险；禁止设置人工标签 |
| `POST /internal/job-post/recycle-batch` | C；一事务排序锁行，全部回收；无客户端预期版本，无原发布/推荐快照 |
| `PUT /internal/job-post/{id}/merge-evidence` | H；强制 expectedUpdatedAt、锁 keeper、保留证据副本；没有回退 API |
| `DELETE /internal/job-post/{id}` | D；实际 `baseMapper.deleteById`，不是回收；已有去重 keeper 等特殊对象有保护，但一般岗位仍可物理删 |
| `POST /internal/questionnaire/questions/batch/{jobPostId}`、`DELETE /internal/questionnaire/questions/{jobPostId}` | D；复用题目物理替换/删除 |
| `PUT /internal/questionnaire/answers/{id}/review`、`PUT /internal/questionnaire/answers/job/{jobPostId}/review-batch` | H；复用审核实现，不具备管理审批绑定 |
| `DELETE /internal/user/{id}`、`DELETE /internal/user-profile/{userId}`、`DELETE /internal/resume/{userId}` | D；Controller 直接调用 removeById，未经过个人空间变更/回退流程；不能视为已有完整账号删除生命周期实现 |
| 内部用户、资料、简历创建/更新/列表及简历文件上传/下载 | 含跨用户资源能力；资料/简历正常保存路径已有个人空间变更记录，仍不意味着获得了管理员授权或人工审批 |
| `POST /internal/agent/tools/{toolName}` | 已有固定个人空间工具白名单，额外验证 AgentContext；不是通用管理调用通道 |

证据合并保存的是首次 `keeper-before` 和 incoming 副本，副本改为 RECYCLED 且清空部分管理字段；不构成每次合并的完整前后历史。restore 明确拒绝这些副本，必须专门实现版本化拆分/补偿。

依据：[内部身份过滤](../fusioncareer-biz/src/main/java/com/fusioncareer/config/InternalTokenFilter.java#L24)、[内部岗位路由](../fusioncareer-biz/src/main/java/com/fusioncareer/controller/internal/InternalJobPostController.java#L27)、[证据合并](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/JobPostServiceImpl.java#L296)、[物理删除](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/JobPostServiceImpl.java#L450)、[内部用户删除](../fusioncareer-biz/src/main/java/com/fusioncareer/controller/internal/InternalUserController.java#L56)、[内部资料删除](../fusioncareer-biz/src/main/java/com/fusioncareer/controller/internal/InternalUserProfileController.java#L54)、[内部简历删除](../fusioncareer-biz/src/main/java/com/fusioncareer/controller/internal/InternalResumeController.java#L54)。

## 5. Python 管理/运维面：22 个管理路由及相邻入口

以下 `/api/admin` 路由统一校验 `X-Agent-Admin-Token`；不绑定当前管理员、对象范围、审批或权限版本。[路由统一依赖](../fusioncareer-agent/app/api/routers/admin.py#L33)、[共享密钥校验](../fusioncareer-agent/app/api/deps/admin_auth.py#L10)。路径为 Python 原生路径，部署时可能再加 `/agent` 网关前缀。

| 方法与路径（完整路径均以 `/api/admin` 开头） | 数量 | 可逆性及边界 |
| --- | --- | --- |
| `GET /algorithm/{workspace}/artifact` | 1 | R + X；受目录及扩展名限制的产物/登录二维码下载 |
| `GET /algorithm/{workspace}/weread-login` | 1 | R；读内存任务状态及二维码是否存在 |
| `POST /algorithm/{workspace}/weread-login` | 1 | H + X；启动第三方登录；需真实扫码，凭证/登录状态不能由业务回滚撤销 |
| `POST /algorithm/prefilter/requeue` | 1 | H/D；按版本重排队并清空尝试次数、重试时间及筛选原因；无恢复旧队列元数据 API |
| `GET /data-classes`、`GET /data-classes/{name}` | 2 | R；运行时类型定义/引用信息 |
| `PUT /data-classes/{name}`、`DELETE /data-classes/{name}` | 2 | H/D；覆盖或删除运行时定义，无历史版本/CAS/回退；有引用锁不等于可撤销 |
| `GET /workflows`、`GET /workflows/{name}` | 2 | R；工作流定义/元数据 |
| `PUT /workflows/{name}`、`DELETE /workflows/{name}` | 2 | H/D；配置覆盖/删除，部分内置项有保护，无一般版本恢复 |
| `GET /skills` | 1 | R；Skill 元数据 |
| `PUT /skills/{name}`、`DELETE /skills/{name}` | 2 | H/D + 可能 X；上传会 compile/exec 源码，删除移除运行时文件；属于代码发布权限 |
| `GET /wechat/structure-pending` | 1 | R；队列计数及内存任务状态 |
| `POST /wechat/structure-pending` | 1 | H + X；跨 SQLite/Java 后台批处理，可部分提交，未提供取消/业务回退 API |
| `POST /wechat/structure-requeue` | 1 | H/D；指定 URL 或全部隔离文章重排队，清空错误和尝试次数；没有反向恢复队列接口 |
| `GET /schedules` | 1 | R；定义和内存中的 last_error |
| `PUT /schedules/{schedule_id}`、`DELETE /schedules/{schedule_id}` | 2 | H/D；修改未来调度，覆盖/删除 JSON，不取消已开始的任务，也不回退其业务写入 |
| `POST /reload` | 1 | H + 可能 X；重载插件、引用索引、工作流、调度器；可能启动原先未运行的调度器 |
| 合计 | 22 | 内容管理 AI 不应直接获得上述共享管理 token |

相邻入口：

| 方法与路径 | 鉴权及可逆性 |
| --- | --- |
| `POST /api/run` | 同管理 token；提交 DAG 执行注册能力，副作用取决于节点，不能笼统标为可逆 |
| `POST /api/workflows/{name}/run` | 同管理 token；运行预设并可覆盖输入，同样可能写业务、文件、外部服务 |
| `GET /api/health`、`GET /api/skills`、`GET /api/workflows` | 源码无登录校验；R，实际公网可达性取决于网关，本次未验证 |
| `GET /api/internal/health` | internal token；R |
| `POST /api/internal/job/structure`、`POST /api/internal/resume/parse` | internal token；当前算法提取流程为 R + X，可能产生运行产物/调用费用；执行的是可编辑工作流，接入时还须固定允许的定义版本与节点能力 |
| `GET /api/internal/job/structure-pending` | internal token；R |
| `POST /api/internal/job/structure-pending` | internal token；与管理入口启动同一后台写流程，H + X |

运行失败不能等同无写入：工作流节点失败可能返回 HTTP 200、`status=failed` 和 `partial_outputs`。结构化批处理及登录任务状态主要在 app.state，进程重启会丢失任务控制状态；不能仅凭对话中的“已取消”或关闭 SSE 判断业务已撤销。

依据：[Python 管理实现](../fusioncareer-agent/app/api/routers/admin.py#L46)、[结构化后台任务](../fusioncareer-agent/app/api/routers/admin.py#L132)、[跨 Java 与 SQLite 的结构化写入](../fusioncareer-agent/app/skills/business/crawlers/structure_articles.py#L270)、[重排队元数据重置](../fusioncareer-agent/app/skills/business/crawlers/store.py#L599)、[代码加载执行](../fusioncareer-agent/app/core/plugin_loader.py#L67)、[工作流配置覆盖/删除](../fusioncareer-agent/app/catalog/workflow_catalog.py#L117)、[reload 启动调度器](../fusioncareer-agent/app/scheduler/service.py#L59)、[调度变更](../fusioncareer-agent/app/scheduler/service.py#L70)、[DAG 入口与部分失败](../fusioncareer-agent/app/main.py#L236)、[内部算法路由](../fusioncareer-agent/app/api/routers/internal.py#L33)。

## 6. 当前权限、版本、审计与人工审核能力

| 方面 | 已有能力 | 管理 AI 缺口 |
| --- | --- | --- |
| 管理身份 | ADMIN/SUPERADMIN，禁用账号查询角色时被排除 | 无细粒度 permission 列表、岗位/组织范围及字段级管理授权 |
| Agent 授权 | HMAC 短期上下文，绑定 user/run/epoch/request/scopes/期限及 session lease | 未绑定 admin audience、管理身份实时重校验、权限版本、目标范围、审批计划 |
| 岗位并发 | 更新/回收/合并有行锁，updatedAt 单调递增；标签和合并要求预期版本 | 一般编辑预期版本可省略；回收/恢复不绑定人工看到的版本；无通用岗位动作历史 |
| 人工标签 | 规则版本、依据、操作者、before/after，与写入同事务 | 仅覆盖标签审计，不等于整个岗位或批次可回退 |
| 投递审核 | 事务、资源 version、记录 reviewedBy | 审核决定缺独立事件历史、客户端版本、固定批量清单、更正/撤销流程 |
| 反馈 | 写入强制 expectedVersion，状态/优先级/回复/备注有事件 | 没有完整撤销；详情 GET 另有未读副作用 |
| 用户 AI 变更 | PENDING、独立确认/拒绝、幂等、加密快照、CAS、三方比较、新 REVERT 记录 | 仅个人空间归属和类型；无审批人与发起人分离及管理批次生命周期 |

关键依据：[权限列表为空及角色继承](../fusioncareer-biz/src/main/java/com/fusioncareer/config/UserRoleProvider.java#L19)、[AgentContext 签发/验证](../fusioncareer-biz/src/main/java/com/fusioncareer/service/AgentContextService.java#L56)、[人工标签审计](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/JobTagManagementServiceImpl.java#L40)、[固定工具白名单](../fusioncareer-biz/src/main/java/com/fusioncareer/service/AgentToolService.java#L68)。

个人空间能力可以复用的部分：

- [UserChangeService](../fusioncareer-biz/src/main/java/com/fusioncareer/service/UserChangeService.java#L159) 已做幂等与参数 hash；[ChangeSnapshotCipher](../fusioncareer-biz/src/main/java/com/fusioncareer/service/ChangeSnapshotCipher.java#L45) 已做快照加密和 keyVersion。
- [登录态确认入口](../fusioncareer-biz/src/main/java/com/fusioncareer/controller/PersonalSpaceController.java#L163) 独立于模型工具；模型工具没有 confirm/reject 能力。
- [PersonalSpaceRevertService](../fusioncareer-biz/src/main/java/com/fusioncareer/service/PersonalSpaceRevertService.java#L267) 在事务内锁定动作、校验版本及旧值，应用后记录 APPLIED；回退用 before/after/current 三方比较并新增 REVERT。

需要独立的部分：[个人动作实体](../fusioncareer-biz/src/main/java/com/fusioncareer/entity/UserChangeActionEntity.java#L25) 只有所属 userId 等信息，缺少 proposer/reviewer/executor、审批计划 hash、目标范围、权限版本、审批期限等；[requireChanges](../fusioncareer-biz/src/main/java/com/fusioncareer/service/UserChangeService.java#L287) 最多 16 Items 且要求同 userId。审计当前由应用追加历史实现，不能描述为数据库级不可篡改。

## 7. 管理端 AI 的建议执行边界（待实现设计）

建议第一阶段读操作自动执行，所有业务写入先形成可审核的管理变更单。模型拥有 read/propose，审核及执行由 Java 受控入口完成。高影响批量发布、审核结果和敏感导出可配置独立审核人；角色变更、物理删除、代码上传、任意 DAG 与运行配置维护保留在独立人工流程。

一次管理变更应包含：固定目标 ID 清单、每项 expectedVersion、字段级 before/after、筛选条件与选中理由、影响数量、风险/可逆等级、审批策略版本和计划 hash。人批准的是这个具体计划；修改目标/字段/版本后审批失效，重新预览。不能在执行时重跑“所有符合条件的记录”并扩大批准范围。

建议使用独立的 `AdminChangeSet / Item / Approval / Event`，复用现有加密、幂等、CAS 和三方比较组件。`proposedBy`、`approvedBy`、`executedBy` 分别留痕；自然语言中的“同意”不能由模型自行转换为批准。审核卡至少显示样本与全部目标清单入口、修改 diff、影响数量、外部副作用及回退限制。

执行时重新检查当前账号状态、细粒度 scope、数据范围、审批有效性、计划 hash 和资源版本；后台执行也要验证原授权没有失效。个人端与管理端使用独立 audience/session/工具集合，服务凭证留在服务端。网页、岗位原文、反馈和文件内容只作为不可信业务数据，不能授予新的工具或权限。

批量执行不能简单循环现有 HTTP PUT 后报告整体成功。先校验全部目标，适量批次用同一数据库事务；较大任务明确分批边界、逐项记录 APPLIED/FAILED/CONFLICT/COMPENSATED。取消只阻止后续项；已提交项需要另建补偿提案。接口超时后先查询持久化执行结果，再用幂等键重试。

回退是新的管理变更：核对 before/after/current，保护后续人工修改；冲突须重新审核。对发布执行下线、对新增执行回收、对回复追加更正等，应明示为补偿。资源版本、动作结构版本、审批策略版本分别维护；回退不递减资源版本。应用镜像回滚也不能代替已提交业务数据的补偿。

## 8. 建议实施顺序与验收重点

| 顺序 | 工作 | 完成标志 |
| --- | --- | --- |
| 1 | 固定只读筛选/统计工具、纯读反馈接口、输出字段限制 | 分析不改未读/业务状态；统计由后端受控聚合完成，返回口径、时间、过滤条件、样本量 |
| 2 | 管理变更单、权限范围、审批与快照基础 | 每项绑定目标版本；审批绑定计划；权限撤销即时阻止后续执行；模型不能批准自己的提案 |
| 3 | 专用发布/下线/回收/恢复命令 | 所有写入口（人工、导入、爬虫、内部工具）统一递增版本及记录变更；批次 ID 固定、幂等可查 |
| 4 | 接入 AI 筛选后的批量发布/下线 | 可预览、拒绝、审批、执行、逐项看结果、发起补偿；外部影响清晰展示 |
| 5 | 再评估问卷版本、审核更正、去重拆分、结构化后台任务 | 各自先补专门领域回退流程，避免承诺通用一键撤销 |

目前管理 Controller 未发现通用业务分析/聚合接口，已有列表及少量计数不足以等同分析服务。建议新增固定指标与维度的聚合工具，区分用户数、投递数、岗位数，明确草稿/撤回/回收、去重副本、日期和时区口径，避免模型翻页拼出不一致的总体结果。个人资料/简历导出是独立权限，不能随统计默认开放。

后续实现至少验证：跨角色/跨范围调用、审批后改计划、审批后对象更新、审批后降权/禁用、重复确认及超时重试、动态筛选新增对象、批次中途失败/取消/重启、回退与后续人工编辑冲突、导入默认草稿、内部路径绕过、非公开字段输出。本文尚未实现或运行这些功能测试。

## 9. 本次覆盖与限制

- 对四个 Java 管理 Controller 做静态路由枚举，共 36 项；逐域追踪主要 service、实体、SQL 与配置。
- 对 Python admin.py 做 AST 路由枚举，共 22 项；补查 DAG 运行入口、内部算法接口、调度和插件执行。
- 内部 Java 表列出与管理 AI 权限及可逆性直接相关的入口，不把所有个人端读取接口当成管理端工具候选。
- 没有连接数据库检查线上触发器、备份、存储保留策略或部署配置；没有触发第三方登录、导出或工作流；没有宣称仅凭仓库即可确认线上可恢复性。
- 本次只新增调查文档；工作区原有未提交修改保持原状。
