# 管理端 AI 一期：实现与本地验证

日期：2026-10-22。前后端已实现并发布至生产；原工作区改动保留、未提交。上线版本、迁移、授权、备份和验收范围见 [生产发布记录](ADMIN_AI_PRODUCTION_RELEASE_2026-10-22.md)。下文的本地验证章节保留开发阶段证据。

## 已实现的入口

管理前端位于相邻仓库 `FusionCareer-View/ui_kits/student`，路由为 `/admin/ai`。管理工作区包含独立聊天、三个 Skill 面板、候选清单、单人确认卡、分析结果和超级管理员授权面板。

| Skill ID | 能力 | 业务写入边界 |
| --- | --- | --- |
| screening | 固定候选、规则检查、读取与保存带引用的筛选建议 | 不改岗位；最多冻结 500 条、一次评估有明确覆盖量 |
| publication_proposal | 固定 ID/version 的发布或下线提案、查询变更单 | AI 只形成 PENDING_REVIEW，真人可本人确认 |
| analytics | 固定指标/维度的聚合及结果解释 | 单次 MySQL 一致性快照，返回 queryId 和时间/口径 |

Skill 源码及 SKILL.md 位于 [app/admin_ai/skills](../fusioncareer-agent/app/admin_ai/skills)。独立 Python 入口为 `app.admin_ai.main:app`，不加载普通 Agent 的 DAG、运行时插件、采集凭证和 scheduler。

既有管理页面的单条/批量发布和下线已改走管理变更单。Excel 仍为人工“导入并发布”：一次请求直接创建 APPLIED/IMPORT_PUBLISH，不增加审核队列；新增稳定幂等键、逐项 ID/version、审计和下线补偿入口。

## 实际执行规则

- ADMIN/SUPERADMIN 角色只是入口资格，业务能力还需显式 grant；同一个人可以同时持有 propose/approve。
- PUBLISH 仅 OFFLINE→PUBLISHED，UNPUBLISH 仅 PUBLISHED→OFFLINE。每单最多 100 条，同一数据库事务全成全败。
- 计划 hash 固定对象、版本、内容/题目摘要、原因及来源；确认时重新检查当前账号、权限、范围、期限与资源版本。
- 普通创建默认 OFFLINE；通用 PUT 不接受状态修改。人工导入是有专门权限的直接发布入口，采集身份没有此能力。
- 已发布内容编辑先下线；回收和维护删除不直接作用于 PUBLISHED。问卷题目变更递增父岗位版本并保护历史答案。
- 回退生成新单，检查原 appliedVersion，不提供 force。导入回退固定为下线，保留岗位、答案及收藏。
- 停止聊天、断流和过期租约恢复不撤销已持久化的变更单。会话恢复与业务动作生命周期独立。

## 首次启用顺序

1. 暂停岗位写入与采集写任务，备份业务数据；执行 [V20261022.2__admin_ai_domain.sql](../fusioncareer-biz/src/main/resources/db/migration/V20261022.2__admin_ai_domain.sql)。该迁移会兼容检查 version/record_kind、分类副本并建立管理域表。
2. 同时更新 Java、Python 采集客户端和前端；不要与不递增岗位版本的旧写进程混跑。
3. 配置 Java 管理域及独立 Python 服务，保留原 USER_CHANGE_KEY/USER_CHANGE_KEYS。管理快照复用现有加密实现和密钥轮换配置，使用独立 admin-ai AAD。
4. 现有 SUPERADMIN 登录 `/admin/ai`，使用授权面板读取目标账号当前 grantVersion，再配置权限、GLOBAL 或来源/类别范围、启停与到期时间。即使本人尚无 grant，该面板仍可启动配置；不自动给所有管理员授予全域能力。
5. 先打开只读和分析，再打开提案。人工导入保留直发；发布总开关可统一暂停包括导入在内的发布写入。

**即使暂不打开 AI，新 Java 实体也会读取 version/record_kind，因此部署新后端前仍须迁移。**基础 [schema.sql](../fusioncareer-biz/src/main/resources/schema.sql) 已包含新表，适用于全新数据库；它不能代替已有数据库的 ALTER 迁移。

旧记录中无法可靠分类的副本保留 UNKNOWN_LEGACY，筛选及正式岗位指标排除并显示不完整性；不得直接当真实岗位发布。已有发布状态不被迁移伪造为新审批事件，历史操作没有新快照时不承诺追溯回退。

## 配置与启动

Java 模板：[deploy/env.java.example](../deploy/env.java.example)。独立管理进程模板：[deploy/env.admin-ai.example](../deploy/env.admin-ai.example)。实际密钥只放部署环境，不写入仓库或前端。

| 配置 | 用途 |
| --- | --- |
| ADMIN_AI_ENABLED | Java 管理域与 Python 管理入口开关，默认关闭 |
| ADMIN_AI_PROPOSE_ENABLED | 允许 AI/管理界面创建待确认提案 |
| ADMIN_ANALYTICS_ENABLED | Java 聚合查询开关 |
| ADMIN_PUBLICATION_APPLY_ENABLED | Java 业务发布总开关；关闭后包括人工导入发布也暂停 |
| ADMIN_AI_SERVICE_TOKEN | Python→Java 固定工具的服务密钥，至少 32 字符 |
| ADMIN_AI_INCOMING_SERVICE_TOKEN | Java→Python 服务密钥；两边配置一致，推荐与上项不同；未填时兼容复用 SERVICE_TOKEN |
| ADMIN_AGENT_CONTEXT_SECRET | 仅 Java 持有的管理上下文签名密钥，至少 32 字符 |
| ADMIN_AI_AGENT_BASE_URL | Java 可达的独立管理 Python 地址 |
| ADMIN_AI_BACKEND_BASE_URL | Python 可达的 Java origin，不含 `/api` 网关前缀 |
| ADMIN_AI_ALLOWED_ORIGINS | Java 允许的管理前端 Origin，逗号分隔，需匹配实际部署地址 |
| ADMIN_AI_LLM_BASE_URL / API_KEY / MODEL | 仅独立 Python 进程的模型配置 |
| INTERNAL_MAINTENANCE_TOKEN | 额外维护凭证；不提供给管理 AI 或采集进程 |

关闭 ADMIN_AI_ENABLED 会回到旧人工接口兼容模式；已有管理域启用后，暂停发布应使用 APPLY/PROPOSE 开关并保留管理域开启，从而继续执行权限、版本与审计规则。要获得导入操作单和回退记录，也须开启 Java 管理域并配置 grant。

本地 Python 启动：

```sh
cd fusioncareer-agent
# 先在当前环境设置 ADMIN_AI_*；此进程不自动读取普通 Agent 的 .env。
.venv/bin/python -m uvicorn app.admin_ai.main:app --host 127.0.0.1 --port 8901
```

可复用已有 Agent 镜像，使用 [独立管理进程 Compose](../deploy/docker-compose.admin-ai.yml) 覆盖启动命令。该配置只传明确的管理变量，无采集/上传目录挂载，默认只绑定本机端口；跨机器场景需明确配置私网监听地址或已有隧道，独立 Compose 网络不会自动解析其他项目的服务名。

Java 可在现有 `docker-compose.java.yml` 或 `docker-compose.java.image.yml` 上叠加 [管理配置 overlay](../deploy/docker-compose.java.admin-ai.yml)。以下为模板用法；本次生产保留了线上完整 Compose 叠加链，具体配置与执行结果见生产发布记录：

```sh
docker compose --env-file deploy/.env.java \
  -f deploy/docker-compose.java.yml \
  -f deploy/docker-compose.java.admin-ai.yml config --quiet

docker compose --env-file deploy/.env.admin-ai \
  -f deploy/docker-compose.admin-ai.yml config --quiet
```

浏览器只访问 Java；继续在网关隐藏 `/api/internal/**` 和 `/agent/api/internal/**`。管理写接口需要显式 Fusion-Token header，并核验 Origin；不接受仅依赖浏览器 Cookie 的确认。

## 主要接口

Java Controller 路径不含部署网关 `/api` 前缀。

| 接口 | 用途 |
| --- | --- |
| GET `/admin/ai/capabilities`、`/admin/ai/session`、`/admin/ai/messages` | 能力与独立会话状态 |
| POST `/admin/ai/messages/stream`、`/admin/ai/run/cancel` | 聊天与停止推理 |
| POST `/admin/ai/screening-sets`；GET `/admin/ai/screening-sets/{id}` 及 `/{id}/items` | 固定候选与证据 |
| POST/GET `/admin/change-sets` 及 `/{id}` | 提案、固定清单与结果 |
| POST `/admin/change-sets/{id}/approvals` | 单名真人确认并同步执行，或拒绝 |
| POST `/admin/change-sets/{id}/cancel` | 取消未执行提案 |
| GET `/admin/change-sets/{id}/revert-preview`、POST `/admin/change-sets/{id}/revert-proposals` | 严格回退预览与新单 |
| GET `/admin/ai/analytics/catalog`、POST `/admin/ai/analytics/queries`、GET `/admin/ai/analytics/queries/{id}` | 注册指标与冻结分析结果 |
| GET/PUT `/admin/access/users/{id}/grant` | 超级管理员授权配置与 CAS |
| POST `/admin/job-post/import` + Idempotency-Key | 人工导入直接发布与收据 |
| POST `/internal/admin-ai/tools/{toolName}` | 专用服务 token + AdminContext，固定六工具 |

岗位编辑、回收、恢复及题目配置需要 expectedVersion；编辑请求移除 status/recycleReason。前端已同步处理题目保存导致的父版本变化。旧 expectedUpdatedAt 保留兼容核对，但不能替代开启管理域后的 expectedVersion。

## 指标口径与限制

支持岗位状态、当前有效可见岗位、七日截止、新增记录、投递状态/有效投递/去重人数、审核结果、现存收藏及新发布/下线事件。支持来源、类别、招聘类型、工作形式、状态、省/城市代码分组。多城市允许一岗位进入多桶，并标注不可相加。

日期采用上海自然日 `[开始日,结束日)`。时间范围只作用于新增记录或发布/下线事件；其余指标是当前存量。当前库没有准确的历史提交/取消收藏事件，不把 createdAt/updatedAt 当作这些事件发生时间。

每查询最多 6 指标、2 维度、100 桶及 366 日，设置查询时间预算；涉及人的小计数按 k=5 抑制相关 totals/全部桶。结果读取重新校验权限，范围相关资源变化使旧结果失效。事件指标按当前岗位归属过滤，维护物理删除的岗位不在该业务分析集合中。

## 本地验证

验证使用本机独立 MySQL 8 容器和专用临时数据库；未连接线上数据库，模型请求全部使用 mock/本机 provider stub。

- Java：运行完整 Maven package（含全部测试），另有真实 MySQL 的原子批次、重复请求、重叠确认、取消竞争、撤权、ABA 回退、导入下线补偿和旧接口防绕过测试。
- 跨语言：真实 Java HTTP→独立 Python uvicorn→真实 Java 六工具；检查筛选、依据、PENDING 提案、本人确认、APPLIED 查询和分析引用。
- Python：管理模块、LLM、旧采集客户端/结构化及原用户聊天相关回归；Ruff 检查。
- 前端：单元测试与生产构建；真实 Chrome 的 mock 浏览器用例覆盖工作区、授权 bootstrap、响应丢失回查、导入直发、移动端布局及既有草稿筛选。
- 配置：Compose config 与 git diff whitespace 检查；源码保留原未提交修改。

开发阶段验证结果：Java 全量 334 项通过并完成可执行 JAR 打包；Python 相关 122 项通过；前端 108 项通过并完成生产构建。六工具真实跨语言 HTTP 和三个 Chrome mock 浏览器用例通过；变更 Python 文件 Ruff、两份 Compose 配置及 whitespace 检查通过。后续生产启用、迁移、密钥和授权配置，以及服务器业务链路验收结果见[生产发布记录](ADMIN_AI_PRODUCTION_RELEASE_2026-10-22.md)。
