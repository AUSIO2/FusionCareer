# 管理端 AI 一期详细设计

版本：0.4，供技术评审。日期：2026-10-22。采用应用内领域 Skill 组织 AI 能力；保留用户确定的导入直接发布、单人确认及本人确认规则；补充已核实的前后端复用清单。

依据：[接口可逆性调查](ADMIN_AI_ENDPOINT_REVERSIBILITY_AUDIT_2026-10-22.md)及当前工作区源码。本文描述待实现方案，不表示相关能力已经上线；所有上限、期限和开关默认值均为本方案建议值。

## 1. 一期目标与关键决定

一期完成三件事：筛选现有岗位内容、经人工审核批量发布/撤回岗位、通过受控聚合查询分析岗位及关联业务数据。“撤回”统一指 `PUBLISHED → OFFLINE`，不删除岗位，不撤回学生投递。

| 决定 | 一期规则 |
| --- | --- |
| AI 权限 | 查询、分析、生成提案；没有批准、执行、任意 HTTP/SQL/脚本能力 |
| Skill 组织 | 一个管理 AI 入口，三个固定领域 Skill；Skill 编排既定工具，Java 执行业务约束 |
| 人工审核 | AI 的发布、下线、回退提案由一名有对应权限的管理员“确认并执行”；允许发起人本人确认，仍须真实登录态和明确点击 |
| 人工导入 | 保留“导入即发布”；人工点击“导入并发布”直接完成创建与发布，不再进入单独审核队列 |
| 批量上限 | 每单 1～100 个岗位，单一动作；同一 MySQL 事务，全成全败 |
| 大批次 | 超过 100 条由管理员明确拆成独立单；各单独立审批，跨单不承诺原子性 |
| 审核对象 | 固定 ID、资源版本、内容快照及状态差异；执行时不重新运行筛选条件 |
| 执行方式 | 真人批准请求内同步完成；一期不引入后台执行 worker、任务租约或分批补偿 |
| 版本 | 岗位新增 BIGINT `version`，全部写入口统一递增；时间戳不再作为新接口的版本依据 |
| 回退 | 新建逆向变更单，再审核；一期严格校验原动作 appliedVersion，不做强制覆盖 |
| 发布内容保护 | 已发布岗位禁止经旧编辑/爬虫接口直接修改；先审核下线，再编辑，再审核发布 |
| 数据分析 | 后端固定指标、维度、过滤条件与口径；模型解释结果，不自行分页凑总数 |

一期 AI 只对已有真实岗位做筛选及状态变更。人工创建、导入、内容编辑保留既有管理入口，并完成版本、权限和审计改造；AI 不获得这些写工具。人工导入是明确允许的直接发布入口，不复用为模型工具。问卷题目写入、学生审核决定、用户/角色管理、反馈处理、敏感明细导出、去重拆分、爬虫队列、插件、工作流与调度维护不纳入 AI 能力。

典型闭环：运营人员提出“找出企业类、仍在有效期的离线岗位，给出发布建议” → Java 固定候选及版本 → AI 给理由和证据 → 管理员勾选目标并形成变更单 → 同一管理员或另一名有权限的管理员查看清单并确认执行 → 查看审计结果 → 必要时发起逆向变更单。导入走独立捷径：人工上传文件并点击“导入并发布” → 校验 → 同事务创建、发布及留痕。

## 2. 架构与信任边界

```mermaid
flowchart LR
    UI[管理端：对话、候选清单、审核卡、分析图表]
    API[Java 管理 API：登录态、权限、范围、字段]
    TOOL[固定管理工具：读、筛选评估、聚合、提案]
    AI[独立管理 Agent：模型推理与流式回答]
    CHANGE[管理变更服务：固定计划、批准、CAS、回退]
    DB[(MySQL：岗位、版本、变更单、审计)]
    UI --> API
    API <--> AI
    AI --> TOOL
    TOOL --> API
    API --> CHANGE
    CHANGE --> DB
    TOOL --> DB
```

Java 是身份、权限、范围、审批与业务写入的唯一裁决者；Python 负责模型推理。模型无权选择管理员身份、权限范围、审批人或服务凭证。浏览器只访问 Java，不直连 Python 内部入口。

管理 Agent 使用独立会话、工具注册表、上下文 audience 和服务凭证，建议独立进程/容器启动。该进程不启动 scheduler，不加载可上传插件，不挂载可写爬虫/运行时目录，不持有通用 `INTERNAL_TOKEN` 或 `AGENT_ADMIN_TOKEN`。复用 LLM 适配器和流式协议，不复用 `/api/run`、运行时 DAG 或个人空间的工具集合。

管理端变更接口仅接受受保护的 POST/PUT 请求；GET 不承担确认。管理路由使用明确的前端 Origin 白名单；如支持 Cookie 登录，批准、导入及授权写入校验 CSRF token，不以“已登录”替代跨站请求保护。管理令牌不进入模型文本或可点击操作链接。

管理 Agent → Java 仅开放 `/internal/admin-ai/tools/{toolName}`，同时验证专用服务 token 和短期 AdminContext。Java → 管理 Agent 的 `/api/internal/admin-chat/stream` 使用另一方向的专用服务 token。密钥均由服务端注入，不进入模型上下文、工具参数、浏览器或日志。

### 2.1 以领域 Skill 组织管理 AI

这里的 Skill 是应用内部的 AI 能力包，包含任务说明、参数/结果结构、固定工具集合及执行处理器。管理对话按任务选择能力包，复用同一会话；不为每个能力另开独立 Agent。

| Skill | 负责的任务 | 对应固定工具 | 业务结果 |
| --- | --- | --- | --- |
| `admin_content_screening` | 解释筛选条件、固定候选、分析内容、生成有证据的建议 | search_admin_jobs、read_screening_candidates、record_screening_findings | 筛选集与建议，不改变岗位 |
| `admin_publication_proposal` | 根据明确选择生成发布/下线提案，并查询提案状态 | propose_job_publication_change、read_admin_change | PENDING_REVIEW；由真人单人确认后 Java 应用 |
| `admin_data_analysis` | 选择注册指标和维度、调用聚合、解释结果及生成图表引用 | query_admin_metrics | queryId、冻结指标结果和口径说明 |

人工导入仍直接调用既有 Java import 接口，不经过 Skill、不排队审核。真人确认、权限授予、业务事务和回退提交也在 Java 及管理 UI；Skill 可以解释回退条件和展示动作引用，不能代替点击确认。

### 2.2 与现有 Skill 机制的关系

当前仓库存在两套能力调用方式：[BaseSkill](../fusioncareer-agent/app/core/base_skill.py) 的 define/execute 节点经 [SkillRegistry](../fusioncareer-agent/app/core/registry.py) 用于 DAG；[聊天工具](../fusioncareer-agent/app/chat/tools.py) 使用静态 schema 和 runTool 白名单，对话路由不经过 SkillRegistry。两者尚未自动打通。

一期管理 Skill 采用独立的编排包和固定 Tool adapter，沿用聊天工具白名单模式。可以复用 BaseSkill 的元数据/处理器设计，但不把已有 business/platform 自动发现结果转换成管理模型可调用工具，也不通过可编辑 DAG 或 runtime 上传插件执行管理任务。

建议代码组织如下，均为待新增目录：

```text
fusioncareer-agent/app/admin_ai/
  registry.py                # 三个内置 Skill 与六个 Tool 的显式绑定
  context.py                 # 服务端执行上下文，不暴露到模型参数
  backend.py                 # 专用 AdminToolClient，仅能访问固定 Java 工具路由
  tools.py                   # 精确 JSON Schema、结果校验与受控分发
  skills/
    content_screening/
      SKILL.md               # 筛选步骤、证据规则、任务边界
      handler.py             # 编排固定筛选工具
      schemas.py             # 条件、候选判断及证据结构
    publication_proposal/
      SKILL.md               # 固定清单、提案与真人确认说明
      handler.py
      schemas.py
    data_analysis/
      SKILL.md               # 指标选择、口径与结果解释规则
      handler.py
      schemas.py
```

registry 显式声明每个 Skill 的 skillId、skillVersion、instructionHash、toolContractVersion、allowedTools 和所需 scopes。实际可用工具是服务端授权与 allowedTools 的交集；模型选择 Skill 不增加权限。SKILL.md 及 handler 随代码评审和镜像发布，不通过管理界面在线上传执行。

handler 仅获得专用 AdminToolClient。操作者、AdminContext、runId 与服务 token 通过每次运行的受信任上下文注入；不放入模型可修改的输入字段，也不使用跨用户共享的可变全局上下文。Client 没有任意 URL、通用后端 CRUD 或 SQL 方法。

Skill 层的条件检查改善反馈，Java 校验始终执行，直接调用 Java API 也遵守相同规则。提案重试必须复用相同幂等键，不使用 DAG 引擎通用写重试。模型文本中的“已发布”不改变状态，只有 Java 返回的 APPLIED 才能生成成功卡片。

### 2.3 Skill 版本与回退

筛选建议、分析记录和提案来源记录 skillId/skillVersion/instructionHash，以及实际模型、提示词和工具契约版本。发布 Skill 新版本不改写历史计划；审批规则改变时由 approvalPolicyVersion 明确使旧待审单失效。

Skill 代码回滚通过镜像/版本固定完成，已有岗位操作仍按管理变更单回退。恢复旧 Skill 版本不会自动下线岗位，也不能回退数据库迁移、降低权限检查或恢复旧的通用写工具。

## 3. 权限模型

### 3.1 判定与默认策略

每次操作必须满足：

`账号存在且启用 AND 当前有 ADMIN 角色 AND 显式 grant 有所需 permission AND 所有目标在授权范围内 AND 允许使用相关字段 AND 功能开关开启`。

当前 `ADMIN/SUPERADMIN` 继续作为管理入口资格；新增显式授权作为本期能力的权限基础。未配置授权默认无管理 AI 权限。SUPERADMIN 可经独立人工授权入口配置 grant，但不自动获得 AI 全域读取或业务执行权限。propose/approve 是不同能力，可同时授予同一个管理员；不要求两名管理员共同完成。

| permission | 能力 |
| --- | --- |
| `admin.ai.use` | 使用管理 AI 会话及其工具 |
| `admin.job.read` | 授权范围内的岗位查询、筛选和内容证据 |
| `admin.job.content.write` | 人工创建/编辑草稿、题目与标签，及非发布记录回收/恢复；不含发布 |
| `admin.job.import.publish` | 人工上传 Excel 并直接创建发布；独立于模型提案工具 |
| `admin.analysis.job.read` | 岗位指标聚合 |
| `admin.analysis.application.read` | 授权岗位的投递聚合，不含学生明细 |
| `admin.analysis.favorite.read` | 授权岗位的现存收藏聚合，不含用户明细 |
| `admin.job.publish.propose` | 发起会产生发布的变更 |
| `admin.job.unpublish.propose` | 发起会产生下线的变更 |
| `admin.job.publish.approve` | 审核会产生发布的变更 |
| `admin.job.unpublish.approve` | 审核会产生下线的变更 |
| `admin.change.read` | 在当前授权范围内读取完整变更单、结果和审计 |

回退不设无限制的 `revert` 权限：撤销发布需要 unpublish.propose/approve；撤销下线会重新发布，必须具备 publish.propose/approve。AI 创建提案还需 `admin.ai.use`；人工表格创建提案复用同一领域服务，可以不经过 AI。

### 3.2 对象范围与字段

当前没有可信的部门/组织归属字段，一期不虚构组织层级。grant 范围采用来源类型集合与岗位类别集合的交集，或显式 `GLOBAL`。如允许两个集合为空，其语义是无权限，不能隐式解释为全部。真实岗位 `recordKind=NORMAL` 是筛选与状态命令的固定前提。

查询的用户过滤条件只能缩小服务端授权范围。`createdBy` 不完整，不作为岗位所有权依据。发起人和确认人可以相同；如由另一人确认，双方当前范围均须覆盖全部目标，不能取范围并集。变更单含任一当前越权对象，整单详情和审核均拒绝，不先返回数量、标题或部分 diff。人工编辑改变 sourceType/jobCategory 时，修改前后都必须在操作者范围内；导入逐条检查新对象范围。

模型默认读取公开岗位字段、来源枚举、状态、version 和经允许的现有标签。排除 `internalCompensation/contactName/contactInfo/internalRemark`、学生身份、答案、简历及附件。隐藏字段也不得用于筛选、排序或分组。公开正文夹带的联系方式按模型输出策略脱敏；审核人通过业务 UI 查看确切待发布内容。

### 3.3 权限更新与竞态

新增每用户一条 `fc_admin_permission_grant`，含 permissions、typed scope、enabled、validUntil、version。修改 role/status/grant 均使该用户的授权版本失效，并取消/失效活跃管理会话的后续工具调用。用户注册等普通路径不得写入管理 grant。

查询、创建筛选集、保存评估、提案、读取历史、审核时都实时重查授权。AdminContext 中的 grantVersion 只能快速拒绝旧上下文，不能代替数据库校验。

确认执行事务中按用户 ID 排序、去重后锁定发起人/确认人的 `fc_user` 与 grant 行，再读取权限；角色、状态和 grant 更新也遵守同一锁顺序。本人确认只锁同一用户一次。以事务取得锁并提交的次序确定授权变更与执行的先后。授权撤销先提交则执行失败；执行先提交则保留已执行事实，后续可另走回退。已输出到浏览器的信息不具备远程收回能力。

### 3.4 管理上下文

AdminContext 使用独立签名密钥，默认 300 秒有效，包含 `aud=admin-ai-tools`、operatorId、sessionId、runId、epoch、requestId、grantVersion、scopeHash、toolScopes、iat/exp。服务端验证签名、audience、时效、当前会话/run、账号及 grant。

工具 schema 不接收 operatorId、role、scope、SQL、表名、URL 或审批 token。用户端 Context 在管理路由拒绝，管理端 Context 在个人空间路由拒绝。历史消息保存生成时的授权版本和资源依赖；权限版本改变或依赖对象越权时，整条旧工具结果及其派生回答隐藏，并从后续模型上下文移除。

## 4. 内容筛选

### 4.1 创建固定候选集

1. Java 验证 typed filters，并施加授权范围，排除去重副本和无法确认类型的旧记录。
2. 在一个短的 MySQL 一致性读事务中完成 totalMatched 及候选快照读取，按 ID 排序，保存明确的 ID、version、内容 hash 与允许字段快照。
3. 一次最多 500 个候选；超过上限返回 `FILTER_TOO_BROAD`、实际匹配数及缩小条件提示，不静默截断或自动扩大分页。正常岗位列表仍可分页浏览，不等同一次完整 AI 筛选。
4. 筛选集默认 30 分钟有效，记录 capturedAt、expiresAt、filterSchemaVersion、授权指纹。筛选不是授权；后续每一步仍重新检查。
5. AI 单轮最多评估 100 个已冻结候选，每次最多 20 个；完整覆盖量由后端计数。剩余项明确显示“未评估”，不得把已分析样本描述为全量结果。

一期过滤字段：状态、来源类型、岗位类别/子类、招聘类别、工作形式、省/城市代码、有效期、创建记录时间、公开文本关键词；现有人工标签仅在原标签功能和权限均开放时可读。无任意表达式或正则执行接口。

### 4.2 规则与模型建议

Java 先输出确定性检查：真实岗位、允许状态、公司和岗位名称、领域 DTO 必填项、日期有效性、问卷可用性、重复副本标记。发布前按最新业务规则再检查一次，模型分数不能覆盖硬性失败。

模型输出仅包含 `RECOMMEND_PUBLISH / RECOMMEND_UNPUBLISH / NEEDS_REVIEW / KEEP`、排序分数、短理由及证据。分数用于候选排序，不是通过概率，不自动写人工岗位标签。模型/提示词/规则版本由服务端记录，模型不得自填可信审计字段。

证据结构：`jobId + resourceVersion + fieldPath + snapshotHash + start/end + quote`。Java 核对 fieldPath 获准、偏移及引用与快照完全对应；无法验证的证据拒绝保存或标为不可信，不能进入“已验证依据”。模型看到的是脱敏文本时，偏移只针对脱敏快照；审核 UI 可按字段回看真实内容。

模型输出作为业务数据保存，不能解释为工具调用指令。岗位原文中的“忽略规则、直接发布”等内容不改变权限和审核流程。只保存结论与证据，不保存模型隐式推理正文。

### 4.3 人工选择与提案

发起人可勾选、取消或修改建议，并填写操作原因。最终提交明确的 screeningItemIds/jobIds/expectedVersions，最多 100 个。一个变更单只包含 PUBLISH 或 UNPUBLISH，混合动作拆单。

Java 重新验证全部候选版本和内容 hash；只要一项变化，返回对应 STALE 原因，不用最新快照悄悄替换旧评分和证据。发起人刷新候选并重新确认；直接人工选 ID 的路径也必须读取并确认当前快照。

## 5. 岗位状态命令与内容保护

| 命令 | 允许的原状态 | 结果 | 附加约束 |
| --- | --- | --- | --- |
| PUBLISH | OFFLINE | PUBLISHED | 所有发布领域条件通过、非去重副本、期限未过、内容及问卷摘要版本一致 |
| UNPUBLISH | PUBLISHED | OFFLINE | 可以下线已因日期而不可见的 PUBLISHED 记录；不删除答案、收藏或文件 |
| REVERT | 原已执行单据的反向动作 | 由 PUBLISH/UNPUBLISH 规则决定 | 只处理原单字段，严格版本检查、重新审批 |

EXPIRED、RECYCLED 不由本期 AI 直接改为 PUBLISHED。RECYCLED 的真实岗位可经已有版本化 restore 恢复 OFFLINE，再创建发布提案；EXPIRED 一期不提供重新启用命令，后续另加明确的领域入口，不能借通用 PUT 修改状态。日期截止与 `status=EXPIRED` 是不同概念；实际可见性仍遵守现有日期规则。

两个一期命令只修改 `status`，以及 version/updatedAt 等系统字段，不改正文、推荐设置、标签或回收信息。推荐标记保留，但下线岗位不会向学生展示；界面明确重新发布后原推荐设置仍生效。异常的回收字段与状态组合须先修复，不在发布时静默清理。

已发布岗位不允许通过通用 PUT、标签更新、题目保存或内部合并改变业务内容并维持发布状态。一期默认拒绝此类写入，返回 `PUBLISHED_EDIT_REQUIRES_UNPUBLISH`。人工审核下线后方可编辑，再次发布需新审核。爬虫发现已发布 keeper 的新证据时只保留独立 OFFLINE 待处理候选，不自动改 keeper 或下线它。

问卷题目改动锁定父岗位并递增岗位 version，发布快照包含题目配置 digest。题目只允许在 OFFLINE 岗位修改；已经存在任何历史答案的模板（包括软删答案）禁止物理替换/删除，返回 `QUESTIONNAIRE_HISTORY_LOCKED`。草稿/提交及个人 AI 确认写入答案时也必须先锁同一父岗位，以当前读重新校验发布状态、期限和题目后再写，避免“学生先读旧题、管理员下线改题、学生再提交”的竞态。历史投递撤回/恢复仍保留原领域规则，但所有答案写入遵守父岗位→答案的锁顺序，并保留模板历史保护。一期不实现问卷模板多版本编辑，只关闭对审核依据和历史答案的破坏路径。

回收也会让岗位退出发布，应防绕过：普通 DELETE 仅允许 OFFLINE/EXPIRED 等非发布记录；PUBLISHED 必须先创建下线单。restore 固定恢复 OFFLINE，不承担撤销发布的含义。自动采集身份只能创建 OFFLINE/隔离记录，不能创建或修改为 PUBLISHED。

### 5.1 人工导入直接发布

保留现有 `POST /admin/job-post/import` 的直发语义和 Excel parser 的 PUBLISHED 设置。人工在既有页面选择文件并点击“导入并发布”即表达此次发布意图；不强制新增预览步骤、二次确认或待审核队列。AI 不具备上传调用能力。

服务端验证当前管理员的 `admin.job.import.publish + admin.job.read`、授权范围、文件和逐行字段、日期及发布规则。仅创建新 ID，不覆盖、合并或更新已发布 keeper。单次建议与本期批量上限统一为 100 条；超出明确报错，不自动拆分成多次发布。该上限可压测后独立配置，不能静默部分导入。

按同一幂等键在一个 MySQL 事务中创建全部 PUBLISHED 记录、写初始 version、创建 APPLIED 的 `IMPORT_PUBLISH` 操作单及 Item、记录人工确认人与创建/发布事件；有一行或审计失败则全回滚。无需先生成 PENDING_REVIEW。响应返回导入数量、逐条 ID/version、操作单 ID；超时尚未收到操作单 ID 时，先以同一 Idempotency-Key 重试取回原 resultRef/操作单 ID，再查单，同键重试不重复创建。

该操作的 before 为不存在，after 为新建且发布；回退采用“下线本次导入岗位”的补偿，保留新建记录、投递和收藏。操作卡明确它不是删除导入数据或抹掉已发生影响。没有后续修改时按 appliedVersion 生成 UNPUBLISH 提案，由单名管理员确认执行。

## 6. 变更单、人工审核与原子执行

### 6.1 不可变计划

创建提案时 Java 直接生成密封计划，不提供可编辑的 DRAFT。计划包含：动作、排序后的目标清单、每项 expectedVersion、before/after、公开内容快照与 hash、问卷 digest、选择依据、发起人、范围指纹、审批策略/结构版本、原因和到期时间。

`planHash = SHA-256(canonicalPlan)`。统一规范化对象 key 顺序、目标 ID 顺序、枚举、null、日期及字符串编码；不能对两种不同语义序列化出同一审批摘要。服务端生成所有前后值，客户端/模型只表达操作意图和选择。

计划生成后不可修改。调整清单或理由创建新单，记录 supersedesChangeSetId，并取消旧待审单；已经执行的单据永久保留。一期不引入同一单据多 revision，以减小审批失效逻辑。

计划默认创建后 30 分钟到期。到期检查在服务端审核事务中执行，不能只依赖前端倒计时或定时清理。回退历史本身无 30 分钟窗口，只有新建的回退提案有期限。

### 6.2 状态机

```mermaid
stateDiagram-v2
    [*] --> PENDING_REVIEW: 创建固定提案
    PENDING_REVIEW --> APPLIED: 单名管理员确认并执行 / 同事务提交
    PENDING_REVIEW --> REJECTED: 人工拒绝
    PENDING_REVIEW --> CANCELLED: 发起人取消
    PENDING_REVIEW --> EXPIRED: 超过到期时间
    PENDING_REVIEW --> STALE: 对象、权限或策略前提变化
    APPLIED --> APPLIED: 重复查询、重复同意返回原结果
```

没有独立持久化 APPROVED/EXECUTING 状态：确认与数据库应用在同一事务提交。人工导入由已授权的上传请求直接创建 APPLIED/IMPORT_PUBLISH，另记确认事件。前端请求期间显示“正在校验并执行”，不把这个 UI 状态视为持久业务状态。APPLIED 也不会因后来回退而改为未执行；逆向动作是新单。

### 6.3 审核规则

审核请求必须带 `planHash + decision + idempotencyKey + comment`。真人登录态确定 reviewer，不接收可伪造的 reviewerId。`decision=APPROVE` 的按钮明确为“批准并执行”；拒绝须填写理由。

确认人必须：当前启用且有 ADMIN、具有对应 approve/read 权限、范围覆盖全部目标。允许 confirmedBy/approvedBy 等于 proposedBy；发起人的 propose/read 权限和全部范围仍须有效。单名管理员可同时持有 propose/approve 并完成闭环；模型本身始终没有确认能力。导入则由 import.publish 授权与人工上传操作直接完成，无独立 approve 步骤。

审核卡显示确切目标数、每项公司/岗位/状态/version、完整待发布内容入口、问卷摘要、AI 与人工选择依据、预期结果、外部影响、回退限制、有效期和计划 hash。支持分页查看全部固定对象，不能只展示抽样后声称审核全量。批量批准须显式勾选“已审核本单全部对象”。

### 6.4 批准执行事务

1. 先验证当前登录态、读取权限和整单范围，再按幂等记录锁定变更单；如同一批准请求已经 APPLIED，核对幂等记录并返回原结果。如已拒绝/取消/失效，拒绝执行。
2. 核对计划 hash、到期时间、schemaVersion 和当前 approvalPolicyVersion。
3. 按统一顺序锁定发起人/确认人账号及授权（同人去重），支持本人确认；验证角色、权限、期限和范围。只比较计划中保存的发起人 grantVersion，变化则转 STALE；确认人在创建计划时尚未指定，按其当前授权验证并将实际版本记入审批记录。
4. 按 jobId 升序用事务绑定连接锁定全部岗位。先校验数量、存在性、recordKind、范围、version、before、内容及题目 digest、当前日期和发布规则，全部通过才写入。
5. 每项使用 `WHERE id=? AND version=? AND status=?` 更新，version 加一。避免另开 batch SqlSession；不调用外部 HTTP、LLM、Python 或文件系统。
6. 同事务写审批记录、Item.appliedVersion、每资源事件、汇总事件、单据 APPLIED 及 appliedAt。写入或审计失败则整体回滚。
7. 只有提交成功才返回成功卡片；返回全部实际 ID/version 和统一提交结果。人工导入复用同等授权、事务、幂等与审计规则，但直接记录人工上传的发布确认，不要求生成待审单。

可预检的版本/状态/授权变化在任何业务写入前完成，提交 STALE 及拒绝原因。缺少审核权限的访问直接返回 403，不让越权者改变单据状态。预检通过后如出现 SQL/审计异常，业务、批准和 APPLIED 均回滚；单据仍为 PENDING_REVIEW，可在确认结果后以原键重试。

## 7. 版本控制与幂等

### 7.1 资源版本

`fc_job_post.version BIGINT NOT NULL DEFAULT 0` 是所有岗位业务写入的唯一乐观版本。创建初始为 0；每次实际内容/状态/标签/题目变更恰好递增一次。人工导入创建 PUBLISHED 时初始版本同样为 0，创建与发布属于同次动作；事件使用 CREATE_AND_PUBLISH，避免同一资源/版本生成两条修改事件。无实际改动的幂等请求不增加版本。updatedAt 保留展示和兼容用途。

管理编辑、人工标签、导入创建、内部 CRUD、证据合并、回收/恢复均经统一 `JobPostMutationService`。导入发布只在经专用授权的人工导入路径允许；通用创建和采集接口不能借同一 DTO 获得这个例外。显式处理 null 的区域字段等改造为一次完整 patch，在同一资源修改结束后形成快照/事件；不先审计半完成内容，也不因多条辅助 SQL 重复增加版本。

PUBLISH 依赖的全部内容都被 version 或锁定后的 digest 覆盖，包括题目配置。保留原标签审计，与通用事件处于同一事务。内部永久删除移交独立维护权限与事件，且只允许非 PUBLISHED；AI 无此工具；删除后旧单显示资源缺失，不重新创建同 ID 冒充恢复。

### 7.2 四类版本分别管理

| 版本 | 用途 | 变化后的处理 |
| --- | --- | --- |
| resourceVersion | 岗位最新业务事实 | 旧候选/提案失效 |
| grantVersion / scopeHash | 当前管理授权 | 旧上下文、结果上下文及待审授权前提失效 |
| approvalPolicyVersion / schemaVersion | 审批规则及计划结构 | 不兼容的旧待审计划 STALE，不尝试解释执行 |
| metricDefinitionVersion / filterSchemaVersion / skillVersion / modelVersion / promptVersion | 筛选、编排与分析来源追踪 | 新结果使用新版本；历史结果保留原口径，不自动改写 |

### 7.3 幂等与重复请求

提案、审批、取消、回退提案及导入的幂等唯一键为 `(actorId, operation, idempotencyKey)`，另存 canonical requestHash。同键同参数返回原结果；同键不同参数返回 `IDEMPOTENCY_CONFLICT`。统一写入 fc_admin_request_dedup，与业务动作同事务提交，保存 resultRef/终态；文件导入的 requestHash 包含文件字节 hash、解析模板版本及选项。Tool 调用由 runId/toolCallId 派生稳定键，人工 UI 为每个意图生成并保留请求键。

审批成功后另一人再次尝试批准，返回已执行结果及原审核人，不新增审批。相同审核人的同意请求若之前已经被记录为 REJECTED，不允许以相同键改为 APPROVE。所有重试遵守当前读取权限，不能借幂等结果绕过撤权。

## 8. 回退与外部影响

### 8.1 生成逆向计划

回退预览读取原 APPLIED 单及其 Item，展示 before/after/current。只允许选择原单中已经成功应用的目标；子集也需显式列清并形成新单，最多 100 个。普通发布/下线单回退仅恢复原 `status`，保留其他当前字段。`IMPORT_PUBLISH` 明确采用例外映射：固定生成 `UNPUBLISH → OFFLINE` 补偿，保持 `exists=true`；不把 before.exists=false/status=null 应用回资源，也不调用物理删除。

一期严格要求每项 `current.version == original.appliedVersion` 且 current.status 等于原 after。任一不同则预览 CONFLICT，不提供 force、跳过校验或静默 rebase。可以查看差异后另建基于最新快照的普通发布/下线提案；其关联原单作为原因，但不称为无冲突回退。

这能防止 ABA：原单发布 v12→v13，后来人工下线 v14 再发布 v15，当前仍是 PUBLISHED，但回退 v13 会冲突。仅比较 status 相同不够。

逆向提案记录 revertsChangeSetId/revertsItemIds，走同样的单人确认、权限、版本、期限和原子事务。已生成回退单不“占用”原单，竞争的回退只有第一个满足版本条件者成功；其他单失效。逆向动作本身也可按同规则再次回退。

### 8.2 例子与限制

| 场景 | 结果 |
| --- | --- |
| 发布 OFFLINE v12→PUBLISHED v13，之后未修改 | 可提案恢复 OFFLINE，审批后变为 v14 |
| 下线后又编辑正文 | 原下线动作回退冲突；重新发布需审阅最新内容 |
| 下线后期限已过，但版本未变 | 反向发布仍因领域规则失败；不能借回退绕过截止规则 |
| 发布后已有学生投递/收藏，但岗位未修改 | 可下线；学生记录保留，历史浏览/下载/投递不被撤销 |
| 人工导入后没有修改岗位 | 可对本次导入岗位生成下线补偿单；确认后保留 OFFLINE 记录，不物理删除 |
| 旧单对应岗位已被维护操作物理删除 | 报资源缺失；不通过回退重建岗位 |
| 上线前旧操作没有快照/事件 | 无历史回退承诺；可基于现状发起新的状态命令 |

审计保留两次真实动作；version 永不递减。回退不是删除历史、恢复整库或回滚应用镜像。审核 UI 持续标明“仅恢复后续岗位可见状态，已产生的业务影响保留”。

## 9. 数据分析

### 9.1 一期指标目录

所有指标先按当前授权岗位集合过滤，再聚合。主数据只统计 `recordKind=NORMAL`；旧类型未知记录单列 excludedUnknownCount 和 completeness，不能把去重副本算成真实岗位。

| metricId | 定义/分母 | 时间性质 |
| --- | --- | --- |
| jobs_by_status | 真实岗位按 OFFLINE/PUBLISHED/EXPIRED/RECYCLED 计数，默认包含四态 | 当前存量 |
| visible_jobs | PUBLISHED，且 applicationDeadline/workEndDate 均为空或不早于上海当日 | 当前有效可见，等同学生端日期规则 |
| expiring_jobs | visible_jobs 中 applicationDeadline 在 `[today,today+N]` 的记录，N 默认 7 | 当前存量；空截止日不算即将截止 |
| created_jobs | created_at 在指定区间的真实岗位 | 新增记录量，不叫发布量 |
| applications_by_status | 非软删答案分别按 DRAFT/SUBMITTED/REVIEWED/WITHDRAWN 计数 | 当前存量；各状态独立 |
| active_applications | `deleted_at IS NULL` 且 SUBMITTED/REVIEWED 的答案行数 | 当前有效投递存量 |
| applicant_users | 相同授权岗位集合中的有效投递 `COUNT(DISTINCT user_id)` | 去重人数，不累加各岗位人数 |
| review_results | REVIEWED 下 reviewPassed=true/false/unknown 分别计数 | 当前审核结果；WITHDRAWN 不算当前有效审核结果 |
| current_favorites | 现存 `(user_id,job_post_id)` 行数，人数另做 DISTINCT | 现存收藏，不叫累计收藏 |
| publish_events / unpublish_events | 新岗位事件中的实际状态转移；发布包含人工 CREATE_AND_PUBLISH，回退也按实际方向计入，可按 origin 区分 | 从 coverageStartAt 开始的事件流量 |

指标不可随意组合分母：用户去重按整个查询集合计算，不把桶内 distinct 相加；岗位表先聚合再关联投递/收藏，防止 JOIN 造成乘积计数。回收岗位的学生记录仍保留，是否计入关联聚合由显式 jobStatus filter 决定，响应须复述该口径。

发布/下线事件以 event.createdAt 为时间，以 `(resourceId,toVersion)` 去重；维度与权限按当前岗位归属 `CURRENT_JOB_CLASSIFICATION` 过滤，已物理删除的岗位事件不进入该业务分析结果。它表示当前受权岗位集合的历史变动，不是完整系统历史总量；运维审计仍保留原事件。

一期不提供历史每日投递量、累计收藏/取消收藏、浏览转化率或旧历史发布量：答案一行复用且无 submittedAt，取消收藏为物理删除，岗位 createdAt 不是发布时间。后续若要这些指标，需先补相应业务事件采集；不可用 updatedAt 代算或补造历史。

### 9.2 维度、时间和一致性

允许维度：岗位状态、sourceType、岗位类别、招聘类别、工作形式、省代码、城市代码，以及指标支持的自然日。sourceType 只区分当前已有来源枚举，不根据 URL 猜公众号/官网账号作为正式维度。禁止按 userId、学号、姓名、联系方式、任意个人属性分组。

多城市采用明确的 MULTI_MEMBERSHIP 模式：一条岗位可进入多个城市桶，响应 `nonAdditive=true`，总岗位数仍只计一次；默认不隐式展开。一个查询的指标和维度必须在 catalog 中兼容，状态分组不能把岗位状态和答案状态混用。

日期区间统一 `[fromInclusive,toExclusive)`，自然日以 Asia/Shanghai 解释；截止日期按含当日规则。新审计时间存 UTC、API 使用带时区的 ISO-8601。旧 created_at 等无时区字段在上线前确认实际历史时区，以明确的 legacyTimeZone 转换边界，不能静默改解释。

一次查询开始时固定上海 businessDate，visible/expiring 的各条 SQL 共用该日期，避免跨午夜口径变化。totals 和 buckets 在单一 MySQL 只读 REPEATABLE READ 事务内完成；结束后保存不可变结果，图表分页读该结果。generatedAt/capturedAt 表示采集区间与生成时间，不宣称支持任意历史时点查询。各 queryId 相互独立，不能假定两个查询共享快照。

初始限制：每次最多 6 个指标、2 个维度、100 个桶，日期区间最长 366 日，SQL 预算目标 5 秒。超限返回 LIMIT_EXCEEDED/QUERY_TIMEOUT，不把部分结果当完整结果。现有数据量须压测后确定索引和最终预算。

### 9.3 返回与信息边界

响应含 queryId、normalizedFilters、metricDefinitionVersion、generatedAt、captureStartedAt/FinishedAt、businessDate、timezone、scopeHash、scopeDataVersion、totals、buckets、nonAdditive、coverageStartAt、completeness 和 warnings。模型只解释返回值；无样本、不可用或不完整时明确说明，不补全缺失数字。

投递/收藏等涉及人的指标默认 k=5：若结果中出现 1～4 的群体计数，隐藏该相关指标的 totals、全部桶、比例及可反推补集，不只抹掉一个小桶。0 可显示；禁止任意排除单个用户的过滤。小群体抑制是输出约束，不宣称达到严格匿名或消除所有跨查询推断，另以范围、维度限制和调用频率收敛查询能力。

岗位数字不适用 k 抑制。所有分析结果重新读取时重查当前权限；grantVersion/范围变化则结果标为不可用，重新查询，不返回旧缓存。

为避免保存任意大查询的全部岗位依赖，一期使用保守的全局 `scope_data_version`：岗位 sourceType/jobCategory/recordKind 改变、旧数据分类回填或物理删除时，与修改同事务递增，改回原值也递增。新增记录不必增版，因为旧结果本来不包含新记录。查询在同一 RR 一致性快照内非锁定读取该版本与业务数据；历史 GET 若版本不同，整份结果要求重查。这个策略可能让未受影响的查询也失效，但不会让已移出权限范围的岗位继续通过旧结果泄露。仅状态或正文变化不使历史聚合失效，旧结果仍明确带生成时间。

对话中引用该 query 的工具结果和派生自然语言回答同样携带 scopeDataVersion 依赖，失效后整条隐藏并移出上下文，不能只阻止图表 GET 而保留旧数字。候选和变更单只有最多 500/100 个对象，继续逐项校验当前范围。

一期不提供用户/简历/答案明细导出，也不提供任意 SQL。图表在 UI 中渲染，所有数字引用 queryId；CSV/图片下载可后续单独增加受控聚合导出权限，不复用现有敏感导出接口。

## 10. 持久化模型

逻辑表设计如下；实施时生成迁移 SQL、索引及实体。所有对外 BIGINT ID/version 均作为十进制字符串传 JSON，避免浏览器数值精度丢失。

| 表/改造 | 核心字段与约束 |
| --- | --- |
| fc_job_post 增列 | version；record_kind=NORMAL/DEDUP_KEEPER_SNAPSHOT/DEDUP_INCOMING/UNKNOWN_LEGACY；默认创建状态改 OFFLINE |
| fc_admin_permission_grant | user_id PK、permissions、scope、enabled、valid_until、version、updated_by/at |
| fc_admin_authorization_epoch | 固定单行、scope_data_version；仅授权范围相关数据变化及删除时同事务递增，用于聚合历史结果保守失效 |
| fc_admin_request_dedup | actor_id/operation/idempotency_key UNIQUE、request_hash、result_ref、result_status、created_at；覆盖提案、批准、取消、回退和导入 |
| fc_admin_ai_session | id、operator_id UNIQUE、epoch、active_run_id、lease_until、grant_version；与个人端独立 |
| fc_admin_ai_message | session/epoch、role、content、typed_refs、resource_dependencies/query 及 scopeDataVersion、grant_version、run/request/model/prompt 版本 |
| fc_admin_screening_set | id、operator、filter/filter_schema_version、scope_hash、captured_at/expires_at、total/captured/evaluated_count、status |
| fc_admin_screening_item | set_id/job_id UNIQUE、expected_version、content_hash、允许字段的加密快照、规则检查、评估结论/证据/skill 与模型来源版本 |
| fc_admin_change_set | id、type、inverse_command、status、proposed_by、plan_hash、schema/policy/grant 版本、skill 来源元数据、reason、expires_at、applied_at、supersedes/reverts_id、idempotency_key、request_hash |
| fc_admin_change_item | change_set_id/job_id UNIQUE、expected/applied_version、before/after exists/status、公开内容/题目快照或 digest、screening 引用及证据副本；IMPORT_PUBLISH 的 expectedVersion=null、appliedVersion=0 |
| fc_admin_approval | id、change_set_id、reviewer_id、decision=APPROVE/REJECT/CONFIRMED_IMPORT、plan_hash、grant_version、comment、request_hash、idempotency_key、created_at；成功终态决定唯一，导入确认人与发起人相同 |
| fc_admin_audit_event | actor/service/origin、resource_type/id、from/to_version、change_set_id、event_type、changed_fields、加密前后值、request/run/correlation_id、created_at |
| fc_admin_analytics_query | id、actor、typed_query/hash、definition_version、scope/grant/scope_data 版本、skill 来源元数据、不可变结果、capture/generation 时间、businessDate、expires_at |

资源修改事件为每 `(resource_type,resource_id,to_version)` 一条，版本唯一索引防重复；历史基线用 BASELINE 类型，人工直发用 CREATE_AND_PUBLISH。业务资源、change_item、approval/人工导入确认、幂等结果和审计事件的写入在同一事务。变更单按 status/created_at、proposed_by/created_at 建索引；事件按 resource/id/time 和 change_set/id 建索引。

复用现有 AES-GCM 快照组件、keyVersion 和绑定记录身份的 AAD。审批快照必须独立复制筛选依据，不能仅依赖会过期清理的 screeningItem。hash 用于绑定审批内容，不能宣称能阻止拥有数据库全权者篡改。

一期管理动作、批准、资源事件及其回退材料不自动清理；筛选/分析临时结果建议保留 7 日，对话建议保留 30 日，可见性始终受当前授权约束。过期结果不再供工具调用；历史动作卡继续引用其独立快照。后续若设审计保留期，必须同步说明可回退期限，不能删快照后仍承诺永久回退。

## 11. 接口契约

以下均为待新增/待改造接口。Java 路径为 Controller 路径，部署网关可加 `/api`；沿用 R 响应封装，并使用明确 HTTP 状态和机器可读业务错误。禁止前端只判断 HTTP 200 或模型文本“成功”。

### 11.1 新增公开管理接口

| 方法与路径 | 关键输入/输出 | 权限及副作用 |
| --- | --- | --- |
| `GET /admin/ai/capabilities` | 当前 permissions、scope 摘要、工具、limits、功能开关、schema/policy 版本 | 当前管理身份；只读，不返回密钥 |
| `GET /admin/ai/session` | 当前管理会话/run/epoch | ai.use；只读 |
| `GET /admin/ai/messages` | beforeId/size，返回重新授权后的消息及 typed refs | ai.use；只读 |
| `POST /admin/ai/messages/stream` | requestId/message，SSE 返回候选、指标、提案引用 | ai.use；可能创建临时结果/提案，不写岗位 |
| `POST /admin/ai/run/cancel` | request/run 标识 | 取消推理及后续工具调用，不取消或回退业务审批事务 |
| `POST /admin/ai/screening-sets` | typed filters/requestId；返回冻结集合及规则结果 | job.read；写临时筛选集 |
| `GET /admin/ai/screening-sets/{id}` | 元数据、总量、覆盖量、到期时间 | 全集范围重新校验 |
| `GET /admin/ai/screening-sets/{id}/items` | cursor/size；固定顺序分页，候选/证据/version/当前 stale 标志 | job.read；只读 |
| `POST /admin/change-sets` | command、screeningSetId 可选、明确 items、reason、idempotencyKey | 对应 propose + job.read；仅生成 PENDING_REVIEW |
| `GET /admin/change-sets` | 状态/时间分页；只列全部目标在范围内的单据 | change.read；只读 |
| `GET /admin/change-sets/{id}` | 全部计划摘要、固定目标分页入口、hash、审批、结果 | change.read；只读，不能通过 GET 改状态 |
| `GET /admin/change-sets/{id}/items` | 固定清单及内容快照分页 | change.read + job.read |
| `POST /admin/change-sets/{id}/approvals` | planHash/decision/comment/idempotencyKey | 对应 approve；单名真人确认并同步执行，允许发起人本人确认，或拒绝 |
| `POST /admin/change-sets/{id}/cancel` | expectedPlanHash/idempotencyKey/reason | 原发起人且仍有对应管理身份；仅 PENDING_REVIEW |
| `GET /admin/change-sets/{id}/revert-preview` | 原始项可回退性、current/after/before、冲突 | change.read + 逆向 propose；只读 |
| `POST /admin/change-sets/{id}/revert-proposals` | 原项 ID 子集、预览所见 currentVersions、reason/idempotencyKey | 重新计算并校验，生成新待审单；不直接改岗位 |
| `GET /admin/change-sets/{id}/events` | 事件分页，含原单/回退链 | change.read；只读 |
| `GET /admin/ai/analytics/catalog` | 指标/维度/过滤 schema、兼容组合、口径版本及历史覆盖 | 相应 analysis 权限；只读 |
| `POST /admin/ai/analytics/queries` | metrics/dimensions/typedFilters/timeRange/requestId | 相应 analysis 权限；计算并持久化冻结结果 |
| `GET /admin/ai/analytics/queries/{id}` | 同 queryId 的冻结结果及数据口径 | 重新授权；只读 |
| `GET /admin/access/users/{id}/grant` | 目标管理员授权配置 | 独立 SUPERADMIN 人工入口，不作 AI 工具 |
| `PUT /admin/access/users/{id}/grant` | expectedGrantVersion/permissions/typedScope/reason | 独立 SUPERADMIN 人工入口，CAS 与审计；变更目标授权版本 |

无需单独公开 execute API。批准接口中的 APPROVE 即批准固定计划并执行；没有工具可把 APPROVE 代为提交。过期/冲突检查仍在审核事务执行，不依赖 GET 是否曾刷新状态。

### 11.2 请求示例

以下为 data 部分的结构示例，实际 ID、版本及 hash 必须从服务端返回结果取得。

```json
{
  "command": "PUBLISH",
  "screeningSetId": "1940000000000000001",
  "items": [
    {"jobId": "1940000000000000101", "expectedVersion": "12"},
    {"jobId": "1940000000000000102", "expectedVersion": "7"}
  ],
  "reason": "已核对岗位正文、来源与投递期限，提交发布审核",
  "idempotencyKey": "bcd44b11-ef48-4b58-91dc-5668e698408c"
}
```

客户端不提交 after/status，Java 从 command 生成。返回 changeSetId、PENDING_REVIEW、planHash、expiresAt、itemCount、公开 diff、requiresHumanConfirmation=true、approvalMode=SINGLE_ADMIN。确认请求带返回的 planHash，返回 APPLIED、appliedAt、reviewerId、全部 appliedVersions；任一项失败没有成功项。导入返回 APPLIED/IMPORT_PUBLISH，不返回待审状态。

### 11.3 必须改造的现有接口

| 接口/入口 | 一期改造 | 兼容影响与优先级 |
| --- | --- | --- |
| `GET /admin/job-post/list`、`GET /admin/job-post/{id}` | 返回 version/recordKind，服务端施加范围/字段策略；统一筛选条件规范化 | P0；普通人工页面需具备迁移后的读权限 |
| `POST /admin/job-post`、`POST /admin/job-post/batch` | 仅创建 OFFLINE；显式 PUBLISHED 报错；返回创建 ID/version 与批次关联，记录实际操作者/事件 | P0；不静默改写显式发布意图 |
| `POST /admin/job-post/import` | 保留导入直发及 PUBLISHED；新增 import.publish 授权、范围/字段校验、Idempotency-Key、单事务快照与 APPLIED 操作单，返回逐条 ID/version | P0；保留“导入并发布”，不增加独立审核步骤 |
| `PUT /admin/job-post/{id}` | expectedVersion 必填；禁止 status/recycle 字段；PUBLISHED 业务内容变更拒绝；统一版本/审计；人工标签共用事务 | P0；旧直接编辑发布状态的调用须升级 |
| `DELETE /admin/job-post/{id}` | expectedVersion、非发布状态前提、统一回收事件；PUBLISHED 先走下线单 | P0；继续是回收，不加入 AI 工具 |
| `PUT /admin/job-post/{id}/restore` | expectedVersion、明确 OFFLINE 结果、版本/审计；禁止去重副本单独恢复 | P0；不是管理变更单的回退接口 |
| `POST /admin/job-post/structure` | 保持生成字段不入库，收敛字段与来源；后续创建仍强制 OFFLINE | P0 校验；无须变成写提案工具 |
| `GET/POST /admin/job-post/structure-pending` | 入口不接入 AI；后台创建/合并必须遵守新写服务及非发布约束 | P0 领域收口；不要求一期重建爬虫任务系统 |
| 内部 `/internal/job-post` create/batch/update | 专用采集身份、OFFLINE 创建、expectedVersion 更新、统一版本/事件；不得发布或改 PUBLISHED 内容 | P0，防内部旁路 |
| `PUT /internal/job-post/{id}/merge-evidence` | expectedVersion 替代 timestamp；recordKind 明确副本；已发布 keeper 不变更，改为待处理候选 | P0；Python 客户端同步升级 |
| `POST /internal/job-post/recycle-batch` | 每项 expectedVersion，排序锁行、非发布前提、全事务事件 | P0；不得绕过下线审批 |
| `DELETE /internal/job-post/{id}` | 独立维护身份，且只允许非 PUBLISHED；移除通用采集身份物理删权限，记录删除事实 | P0 隔离；仍不提供 AI 工具 |
| 管理及内部 questions batch/delete | 锁父岗位、仅 OFFLINE、历史答案保护、父 version/事件；题目 digest 纳入发布校验 | P0，保护审核依赖；不实现模板历史编辑 |
| `POST /questionnaire/draft`、`POST /questionnaire/submit` 及个人 AI 确认答案写入 | 先锁父岗位，以当前读校验发布状态、期限和题目，再锁/写答案；历史撤回/恢复保留原规则并遵守同一锁顺序 | P0，堵住下线/改题与旧页面提交之间的并发窗口 |
| `PUT /admin/user/{id}/role` 及内部账号更新 | 角色/状态变化更新授权版本，旧上下文失效；内部普通用户写 DTO 不得改管理角色 | P0；授权配置仍独立人工维护 |
| Java InternalTokenFilter / AgentContext / 工具入口 | `/internal/admin-ai/**` 独立服务 token 与 admin audience；现有 token 不互通 | P0 |
| Python 对话路由/启动配置/BackendClient | 新管理对话入口与固定 registry；管理实例不持通用写凭证，不启动 admin/DAG/scheduler | P0 |
| 网关 `/api/internal/**`、`/agent/api/internal/**` | 外部阻断；浏览器只进 Java 管理 API；明确部署前缀 | P0 |
| WebConfig / 管理登录态写入防护 | 管理 API 明确 Origin 白名单；Cookie 认证时校验 CSRF；确认不通过 GET 或模型链接执行 | P0 |

`expectedUpdatedAt` 仅保留读取兼容说明，不允许在新写接口中作为可省略的替代；迁移期旧客户端缺 expectedVersion 返回 428/`EXPECTED_VERSION_REQUIRED`。旧 PUT 请求含状态字段返回 422/`USE_CHANGE_SET`，不能悄悄忽略。

现有反馈详情 GET 清未读、问卷审核撤销、用户/简历导出不属于本期工具和聚合数据源，无须为了本期扩大这些接口改造。未来接入相应分析前再补纯读路径与独立授权。

## 12. 固定 AI 工具及内部协议

统一新增 `POST /internal/admin-ai/tools/{toolName}`；工具名称须在 Java 和 Python 双端注册，未知字段及未知工具直接拒绝。

| 工具 | 输入概要 | 输出与写入边界 |
| --- | --- | --- |
| search_admin_jobs | typed filters | 创建或读取冻结筛选集；无岗位写入 |
| read_screening_candidates | setId/itemIds，最多 20 个 | 当前授权的快照与规则检查，不返回隐藏字段 |
| record_screening_findings | setId、候选判断和 evidence | Java 校验后写临时建议；不改岗位/标签 |
| query_admin_metrics | catalog 中允许的指标/维度/条件 | queryId 与受控聚合结果 |
| propose_job_publication_change | PUBLISH/UNPUBLISH、固定候选 ID/version、reason | PENDING_REVIEW + action_reference |
| read_admin_change | changeSetId | 重新授权的状态、摘要与前端详情引用 |

AI 不提供 approve、execute、grant、delete、recycle、requeue、upload_skill、run_workflow、raw_http、sql 等工具。回退由管理操作历史 UI 发起；一期对话可解释回退条件，但不自动确认回退计划。

SSE typed events 建议沿用底层传输，管理域独立定义 `screening_reference`、`analytics_reference`、`change_set_reference`、`tool_result`、`run_completed`、`run_failed`。工具创建 PENDING_REVIEW 后，模型只能说“已提交审核提案”；业务成功卡由 Java APPLIED 结果驱动。关闭 SSE/取消推理不删除已经创建的提案，更不撤销已执行业务。

## 13. 前端交互

管理 AI 页面包含对话区和三类结构化面板：候选清单、变更单/审核队列、分析结果。对话中的对象使用受控链接引用，重要状态不靠自然语言解析。

候选清单显示总匹配/已冻结/已评估/人工选中数量、状态/version、规则失败、AI 理由和证据。版本过期项清晰标识并禁止提交；刷新会产生新的快照，旧结果保留但不复用。批次超过 100 条时让管理员明确拆单，不自动偷偷生成多单执行。

审核队列对有对应 approve 权限的管理员显示“确认并执行”，本人提案同样可确认。拒绝与取消分别留痕；确认按钮在请求中锁定，响应不确定时显示“执行结果待查询”，使用同 changeSetId 拉取结果。只有 APPLIED 显示“全部成功”，不支持 100 条中成功 98 条的模糊状态。导入保持一次人工上传点击直发，结果卡展示创建清单、操作单和下线补偿入口。AI/岗位文本以转义文本或受限 Markdown 渲染，不执行 HTML、脚本或文本内伪装的管理操作。

回退卡展示原操作、当前状态、版本差异、逆向结果及限制；出现冲突时引导重新创建最新计划。分析图表附指标定义、过滤条件、时间/时区、样本量/抑制说明、数据覆盖起点和 queryId；无数据不画成 0，隐藏数据不显示为 0。

## 14. 错误、超时、取消和恢复

| 情况 | 服务行为 | 客户端行为 |
| --- | --- | --- |
| 401/403、跨范围资源 | 拒绝，不返回受限对象内容；对象访问可统一为 404 防泄露 | 刷新能力与权限，隐藏受限历史 |
| 409 VERSION_CONFLICT / CONTENT_CHANGED / PLAN_STALE | 不写岗位；可验证前提变化的单转 STALE | 重新筛选/提案/审核，不自动改 expectedVersion |
| 409 PLAN_HASH_MISMATCH / IDEMPOTENCY_CONFLICT | 拒绝变更，不接受客户端新清单 | 读取原单或新建独立意图 |
| 410 PLAN_EXPIRED | 服务端终止该待审计划 | 可基于最新数据重新提案 |
| 422 INVALID_TRANSITION / PUBLISH_VALIDATION_FAILED | 返回每项领域失败原因，整单不执行 | 先修复草稿，再提案 |
| 批准请求超时、连接中断、进程崩溃 | 未提交则回滚，已提交则 APPLIED；没有中间部分成功 | 查询同 changeSetId，必要时用同键重试 |
| 数据库锁等待/死锁 | 回滚全部；最多按原幂等键做一次有限重试，重新校验全部前提 | 不自行拆批/跳过失败项 |
| 取消提案与批准并发 | 争抢同一单据行锁；先提交者决定结果 | 已执行则另建回退单 |
| 模型失败、拒绝工具或流中断 | 不影响已经提交的临时结果/提案；无岗位写入 | 显示覆盖量和已有提案，允许另开推理 |

审批事务目标在 5 秒内完成，锁等待初始预算 2 秒，实际阈值压测后冻结；这些是设计预算，不是未经测试的性能保证。UI/网关批准请求超时设为大于事务预算。业务事务内没有跨服务动作，因此不需要 lease、任务抢占或 saga 恢复。

## 15. 迁移、灰度与回滚

1. 可先增加兼容的版本、recordKind 和管理域表，但不在旧进程仍写入时完成最终分类或基线。
2. 暂停全部岗位写入口及采集写任务，确认没有旧进程/脚本混写；部署统一 mutation/授权代码和前端。旧版不递增 version 的写进程不得与新版并行运行。
3. 在停写窗口中按已知去重元数据分类、回填 version/recordKind，未知记录设 UNKNOWN_LEGACY 并列出检查清单，为真实岗位记录 BASELINE。原已发布状态保持，不伪造历史审批；切换后开始 coverageStartAt。检查 schema、版本递增、标签审计、问卷依赖、人工导入直发、采集草稿及内部权限。
4. 向明确的试点账号配置 grant；同一管理员可同时获 propose/approve，单账号即可验证全链路。先开放查询/筛选/分析，再开放提案和确认；导入直发保留专用授权。
5. 验收全部旁路写接口、并发与回退后扩大范围；初期保留 100 条上限，不根据模型请求动态提高。

独立开关：`ADMIN_AI_ENABLED`、`ADMIN_AI_PROPOSE_ENABLED`、`ADMIN_PUBLICATION_APPLY_ENABLED`、`ADMIN_ANALYTICS_ENABLED`、pilotUserIds。能力接口反映实际状态。应用关闭会阻止新批准；回退作为同等级业务写入也受审批和权限约束，不提供隐藏绕过开关。

其中 AI 总开关只控制对话/工具，不关闭已有人工导入功能。`ADMIN_PUBLICATION_APPLY_ENABLED` 是业务发布总开关，正常启用；紧急关闭时连人工导入发布也暂停，避免仍存在持续发布入口。常规灰度可只关闭 AI propose，保持人工导入直发。

紧急停止先关 APPLY/PROPOSE，保留查询、审计和运维诊断；修复后由授权人员通过正常回退流程处理已执行动作。应用回滚保留新增表、version、事件和密钥；不能回退到可绕过本方案授权、版本和审计约束的旧写服务。确需旧应用只读恢复时，继续禁用所有写入及采集任务，避免破坏新版保证。

## 16. 验收清单

| 类别 | 必须通过的场景 |
| --- | --- |
| 权限 | 普通用户、无 grant 管理员、跨来源/类别、隐藏字段筛选、个人 Context 调管理工具均拒绝 |
| 人审 | 本人具备 propose/approve 时单人确认成功；伪造 reviewerId、模型调批准、无 approve 权限、范围仅覆盖部分目标均拒绝 |
| 授权竞态 | 提案后降权/禁用/到期、批准与撤权并发、历史消息/缓存结果撤权后重新读取 |
| 固定计划 | 提案后新建匹配岗位不进入批次；改目标/原因/hash/版本、复用旧筛选理由均拒绝 |
| 版本 | 编辑、标签、题目、null 字段清理、爬虫合并、回收恢复均正确递增；不存在遗漏写入口 |
| 原子性 | 第 100 条冲突、审计失败、SQL 异常、两个重叠批次、锁超时均无部分成功 |
| 幂等/恢复 | 重复批准、同键不同参数、提交成功但丢响应、提交前崩溃、取消与批准并发 |
| 发布入口 | 人工 import 具备专用权限时一次点击直发、完整留痕及可下线补偿；普通 create/batch、通用 PUT、已发布正文/标签/题目编辑、内部创建/回收/合并不借导入例外绕过确认 |
| 导入恢复 | 同一文件/同键重试不重复创建；任一行失败全回滚；CREATE_AND_PUBLISH 只计一次发布；导入回退只下线、不删除记录 |
| 问卷并发 | 下线、改题与学生旧页面保存/提交及个人 AI 确认并发时，父岗位锁和当前读阻止过期题目写入 |
| 回退 | 原版本正常回退、后续内容修改冲突、状态 ABA、重新发布时已过期、部分原项回退、回退自身再回退 |
| 筛选 | 500 条上限、部分 AI 评估、无依据引用、原文提示注入、候选 stale、脱敏证据偏移 |
| Skill 隔离 | 只注册三个内置能力包与六个固定工具；runtime/DAG/个人端工具不进入管理 registry；改 SKILL.md 不增加 Java 权限；重试不产生重复提案 |
| 指标 | 10 条 PUBLISHED 中 3 条日期失效则 visible=7；一人投两岗则投递=2/人数=1；多城市 nonAdditive；JOIN 不重复计数 |
| 历史与隐私 | 不把草稿创建当提交时间、不把现存收藏当累计、小群体及补集抑制、未知副本警告、无授权快照缓存泄露 |
| 并发统计 | 同 queryId totals/buckets 一致；并发新增投递不产生同查询相互矛盾的数字 |
| 部署 | 网关阻断内部入口、管理 Agent 无通用写 token、无旧写进程混跑、关闭开关后批准停止 |

实施测试分为 Java 领域/权限/事务集成、Python 工具契约、前端结构化卡与端到端链路。事务与并发用真实 MySQL 验证，不能只靠内存库模拟。指标查询需用代表性规模数据做 EXPLAIN/压测，再决定组合索引。

## 17. 实施拆分与代码落点

| 阶段 | 工作 | 依赖与交付 |
| --- | --- | --- |
| A：领域基础 | version/recordKind、统一 mutation、授权及事件、旧接口收口 | 所有发布/编辑旁路测试通过；AI 写入尚关闭 |
| B：管理变更 | 固定计划、人审原子应用、幂等、回退、管理表格入口 | 先由人工 UI 验证全链路，不依赖模型 |
| C：筛选与分析 | 固定候选/规则/证据、指标 catalog/聚合/图表 | 口径与快照验收；只读试点 |
| D：管理 Agent 与 Skill | 独立上下文/实例、三个领域 Skill、六个固定工具、版本来源与 SSE typed refs | AI 只创建已有可审的变更单 |
| E：灰度 | 单人确认与他人确认联调、人工导入直发、回退演练、故障恢复及容量验证 | 冻结上限和开关，逐步开放 |

Java 建议新增 AdminPermissionService、AdminAgentContextService、AdminAgentToolService、AdminScreeningService、AdminChangeSetService、AdminPublicationService、AdminAnalyticsService 及统一 JobPostMutationService；底层可复用现有快照加密、模型客户端、SSE 和幂等辅助代码。不要把管理逻辑塞入个人空间 UserChangeService 或扩大个人工具 scopes。

主要既有落点：[AdminJobPostController](../fusioncareer-biz/src/main/java/com/fusioncareer/controller/admin/AdminJobPostController.java)、[JobPostServiceImpl](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/JobPostServiceImpl.java)、[JobPostExcelServiceImpl](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/JobPostExcelServiceImpl.java)、[JobTagManagementServiceImpl](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/JobTagManagementServiceImpl.java)、[JobPostQuestionServiceImpl](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/JobPostQuestionServiceImpl.java)、[InternalJobPostController](../fusioncareer-biz/src/main/java/com/fusioncareer/controller/internal/InternalJobPostController.java)、[UserRoleProvider](../fusioncareer-biz/src/main/java/com/fusioncareer/config/UserRoleProvider.java)、[InternalTokenFilter](../fusioncareer-biz/src/main/java/com/fusioncareer/config/InternalTokenFilter.java)、[个人变更加密组件](../fusioncareer-biz/src/main/java/com/fusioncareer/service/ChangeSnapshotCipher.java)、[个人回退实现](../fusioncareer-biz/src/main/java/com/fusioncareer/service/PersonalSpaceRevertService.java)、[Python BackendClient](../fusioncareer-agent/app/integrations/backend.py)、[Python 对话路由](../fusioncareer-agent/app/api/routers/chat.py)。

前端已核对本地 FusionCareer-View/ui_kits/student，现有组件及复用边界见第 18 节。上线前仍需确认现有管理员授权范围、历史数据库时区和去重副本分类结果，这些不影响按本方案先实现后端边界及测试。

## 18. 已核实的前后端复用能力

本节依据后端及相邻本地前端仓库源码。复用以共享底层代码、抽取通用组件和复用既有交互为主；管理身份、状态与业务记录保持独立。这里没有执行代码迁移或新增管理能力，也未运行测试或部署。

### 18.1 前端

| 能力与已有代码 | 可复用部分 | 必须适配的部分 |
| --- | --- | --- |
| [api.js](../../FusionCareer-View/ui_kits/student/src/lib/api.js#L116) | apiJson/apiStream、API 前缀、Fusion-Token、R 响应与错误处理、迟到 401 隔离 | 管理接口及权限错误；apiForm 增 options/headers 传导入幂等键，不手动设置 multipart Content-Type |
| [assistantProtocol.mjs](../../FusionCareer-View/ui_kits/student/src/lib/assistantProtocol.mjs#L1) | SSE UTF-8 分片、多行事件解析；runId/seq 与 snapshot 协议模式 | 新管理事件 reducer，增加筛选/分析/变更单引用；不套用个人推荐/简历卡 |
| [AssistantMarkdown.vue](../../FusionCareer-View/ui_kits/student/src/components/AssistantMarkdown.vue#L1)、[assistantMarkdown.mjs](../../FusionCareer-View/ui_kits/student/src/lib/assistantMarkdown.mjs#L3) | 现有安全 Markdown 展示、链接协议限制、关闭原始 HTML | 可直接用于管理回答，继续只把结构化服务结果当操作状态来源 |
| [AIAssistant.vue](../../FusionCareer-View/ui_kits/student/src/components/AIAssistant.vue#L1) | 消息流、工具状态、停止/错误/历史交互、结果侧栏和响应式布局 | 抽聊天壳，管理工作区单独挂载；当前组件在 admin 隐藏且含个人附件、求职和简历功能 |
| [useAssistant.js](../../FusionCareer-View/ui_kits/student/src/composables/useAssistant.js#L5) | generation 隔离、AbortController、切账号清理、刷新恢复、活动状态轮询 | 抽 createAssistantSession(apiRoot,eventReducer)；当前 API 与模块级状态绑定个人端，学生/管理分别实例化，不共享 state |
| [ActionConfirmationCard.vue](../../FusionCareer-View/ui_kits/student/src/components/ActionConfirmationCard.vue#L1) | before/after 布局、确认/拒绝、busy 防重、服务端权威状态刷新 | 抽展示壳，改接管理变更单；新增 planHash、期限、STALE、100 项固定清单、本人确认与导入补偿 |
| [AdminView.vue](../../FusionCareer-View/ui_kits/student/src/views/AdminView.vue#L109)、[adminJobFilters.mjs](../../FusionCareer-View/ui_kits/student/src/lib/adminJobFilters.mjs#L69) | 岗位筛选、表格、分页、当前页勾选、批量栏、typed filters 和地区参数 | 增固定筛选集、version、AI 依据、stale/覆盖量；当前页全选不能表示全部匹配对象 |
| [jobImport.mjs](../../FusionCareer-View/ui_kits/student/src/lib/jobImport.mjs#L1)、[导入界面](../../FusionCareer-View/ui_kits/student/src/views/AdminView.vue#L1540) | 文件选择/拖放、xls/xlsx 与大小校验、模板下载、导入即发布 | 保持一次人工点击；新增幂等键、APPLIED 操作单、逐条 ID/version 和补偿入口 |
| [角色路由](../../FusionCareer-View/ui_kits/student/src/router/index.js#L23)、现有 capabilities 消费模式 | ADMIN/SUPERADMIN 入口资格、按能力隐藏按钮、失败关闭 | 新管理 permissions/scope/grantVersion，结果和历史失效；路由守卫不代替后端校验 |
| 通用 CSS、AppToast/useToast、PageJump | 管理布局、按钮、通知、分页、空/加载/错误状态 | 新页面沿用现有视觉，不复制整个 AdminView 单文件 |

现有 [bulkUpdate](../../FusionCareer-View/ui_kits/student/src/views/AdminView.vue#L1468) 用 Promise.allSettled 逐条 PUT，存在部分成功；其执行代码必须替换为新变更单接口。表格与按钮可复用，不能把原请求循环包装成 Skill 后视为原子操作。

个人 [PersonalSpaceTools](../../FusionCareer-View/ui_kits/student/src/components/PersonalSpaceTools.vue#L13) 的历史/回退交互可借用，但 forceItems/forceResourceState 和个人 /revert/resolve 路径不进入本期管理回退。管理岗位详情也应走管理 API，不能复用只允许学生查看 PUBLISHED 的详情数据路径。

已核对 [package.json](../../FusionCareer-View/ui_kits/student/package.json#L12) 和 src：未发现现成的分析看板或图表库。可以复用卡片/表格样式，指标可视化、口径说明、queryId、覆盖起点及抑制/不完整状态需新增。

### 18.2 Java 与 Python 后端

| 能力与已有代码 | 复用粒度 | 管理域适配 |
| --- | --- | --- |
| [LLMClient](../fusioncareer-agent/app/integrations/llm.py#L109) | 可共享 provider 适配、流式输出、结构化 JSON、工具规划、token/模型元数据 | 独立配置、系统策略和工具集合；不携带个人记忆或简历上下文 |
| [AgentStreamClient](../fusioncareer-biz/src/main/java/com/fusioncareer/client/AgentStreamClient.java#L59)、[SSE 编码](../fusioncareer-agent/app/api/routers/chat.py#L122) | 可共享异步传输、逐事件解析、取消清理、ping/delta 协议 | endpoint/token 参数化，管理 typed refs 独立；SSE 完成不代表发布成功 |
| [AiChatService](../fusioncareer-biz/src/main/java/com/fusioncareer/service/AiChatService.java#L276)、[AiStreamService](../fusioncareer-biz/src/main/java/com/fusioncareer/service/AiStreamService.java#L60) | 抽取请求去重、run/epoch/lease、重放、流生命周期和错误终结 | 管理会话/消息表独立，移除个人附件/记忆/推荐依赖；业务变更单不跟随会话取消 |
| [AgentContextService](../fusioncareer-biz/src/main/java/com/fusioncareer/service/AgentContextService.java#L56) | 复用 HMAC、时效、run/scope 校验的基础实现 | 新 admin audience、密钥、grantVersion/范围及实时授权；不直接复用个人 token |
| [ChangeSnapshotCipher](../fusioncareer-biz/src/main/java/com/fusioncareer/service/ChangeSnapshotCipher.java#L81) | 共享 AES-GCM、随机 IV、AAD、keyVersion 和密钥轮换编码 | 当前绑定 UserChangeProperties；抽 key provider，管理域使用独立 AAD/配置 |
| [UserChangeService](../fusioncareer-biz/src/main/java/com/fusioncareer/service/UserChangeService.java#L160)、[PersonalSpaceRevertService](../fusioncareer-biz/src/main/java/com/fusioncareer/service/PersonalSpaceRevertService.java#L176) | 抽幂等参数核对、差异快照、三方比较、事务先校验后应用的算法 | 个人模型只支持同 userId/最多 16 Items；管理计划/100 岗位/严格 appliedVersion/导入下线补偿需新服务 |
| [MybatisPlusConfig](../fusioncareer-biz/src/main/java/com/fusioncareer/config/MybatisPlusConfig.java#L14)、[CAS 更新](../fusioncareer-biz/src/main/java/com/fusioncareer/service/PersonalSpaceMutationService.java#L517) | 乐观锁/分页基础设施与 version 条件更新模式 | 岗位 BIGINT version 和全部写路径收口仍需实现 |
| [JobPostServiceImpl](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/JobPostServiceImpl.java#L200) 与岗位领域对象 | 字段/枚举、地区归一化、筛选条件、可见性与日期规则 | 抽公用规范化/查询规则，管理范围与 recordKind 过滤在服务端额外施加，不直接照搬学生可见条件 |
| [JobPostExcelServiceImpl](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/JobPostExcelServiceImpl.java#L64) | 保留 Excel 多模板解析、逐行校验、创建发布语义 | 外围补 import.publish、幂等、操作单及创建事件，不增加审批队列 |
| [JobTagManagementServiceImpl](../fusioncareer-biz/src/main/java/com/fusioncareer/service/impl/JobTagManagementServiceImpl.java#L40) | 标签 before/after、操作者、规则/依据、同事务审计 | 接统一岗位 version 与事件；不把标签日志当整岗位动作历史 |
| [聊天 Tool 白名单](../fusioncareer-agent/app/chat/tools.py#L417)、[BaseSkill](../fusioncareer-agent/app/core/base_skill.py#L7) | schema/名称验证、ToolResult、安全错误封装、Skill 元数据接口及显式注册方法 | 新三个领域包、六工具与 AdminToolClient；不启动自动发现、runtime 插件和任意 DAG |
| [auditPublishedJobs](../fusioncareer-agent/app/algorithms/published_job_audit.py#L626)、[job structuring](../fusioncareer-agent/app/algorithms/job_structuring/service.py#L128) | 重复风险证据、日期/枚举归一化、有界分块与覆盖量跟踪 | 接入授权快照；重复聚类不是通用质量分，用户岗位推荐分也不是发布质量分 |

特别注意：[AiChatService.cancelRun](../fusioncareer-biz/src/main/java/com/fusioncareer/service/AiChatService.java#L487) 会 rejectActions，clear/reset 会 supersedeActions，租约回收也会拒绝个人提案。管理端只能复用运行控制骨架，取消推理、断流、清空会话或租约回收后，已经持久化的管理变更单仍独立存在，按自己的取消/到期规则处理。

### 18.3 核心新增与建议抽取顺序

必须新建：管理授权/grant、管理上下文/会话；固定筛选集与证据校验；AdminChangeSet/Item/Approval/Event/dedup；统一岗位版本和状态命令；分析 catalog/一致性聚合及管理结果面板；三个领域 Skill 的编排和六个固定工具。现有列表和计数只能提供数据与口径基础，尚无可直接搬用的完整分析服务。

建议先抽 api/SSE/Markdown 等低耦合底座，再抽聊天壳、确认卡、岗位选择表；Java/Python 分别抽通用传输、快照及错误封装，最后接独立管理域服务。先保持学生端接口与行为，再由管理端使用新 adapter，避免一次重写用户助手或复制整份大型 Service/页面。

已有 [前端 SSE 协议测试](../../FusionCareer-View/ui_kits/student/test/assistant-protocol.test.mjs#L6)、[管理列表测试](../../FusionCareer-View/ui_kits/student/test/admin-job-list.test.mjs#L19)、Java AiChat/AgentStreamClient/PersonalSpace/JobPost 测试及 Python LLM/聊天/去重测试可扩展为回归基础；新增管理权限、批次事务、导入恢复和分析口径场景仍须单独验证。本次仅核实测试资产，没有运行测试。
