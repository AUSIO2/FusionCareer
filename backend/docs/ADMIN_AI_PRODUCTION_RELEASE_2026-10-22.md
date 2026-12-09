# 管理端 AI 一期生产发布记录

发布编号：`20261022-admin-ai-r1`。2026-10-22 在既有双机部署上发布，沿用原双向 SSH 隧道；管理前端入口为 `https://fusioncareer.fudan.edu.cn/#/admin/ai`。

## 已发布组件

| 组件 | 生产制品或配置 |
| --- | --- |
| Java | `fusioncareer-backend:admin-ai-20261022-r1-prod`；JAR SHA256 `0b76687a9e8ffe0cda9bef9cbbc45664f2d2c065c2338fc8b1933a777b66b2c6` |
| 普通采集 Agent | `fusioncareer-agent:admin-ai-version-20261022-r1`，在原生产镜像上仅替换版本兼容的两个文件 |
| 独立管理 AI | `fusioncareer-admin-ai:20261022-r1`；三个 Skill、六个固定工具，独立容器 |
| 前端 | `index-Bx92_Fy6.js`；HTML SHA256 `4759e86f81072018b5360bf4595ce8d35d2e152674c4675df1b0366aea1fdb73` |
| 数据库 | `V20261022.2__admin_ai_domain.sql`；岗位 version/record_kind、12 张管理域表 |

前端发布保留旧资源，最后原子替换 HTML；Java 和采集 Agent 保留原 Compose 完整叠加链，仅增加管理域配置或替换应用镜像。MySQL、Nginx、原双向隧道容器未重建或重启。

## 迁移、授权与凭证

迁移前暂停普通 Agent；备份采集 SQLite/队列、调度、工作流和运行元数据，备份副本 `quick_check` 通过，写锁空闲；原数据卷和历史文件原地保留。随后停止 Java，确认无事务，生成 66 MiB 左右的 MySQL 完整逻辑备份并校验 SHA256，再执行迁移。备份独占创建，DDL 开始标记防止误重跑覆盖迁移前备份。

迁移时 50,237 条既有岗位状态未改变：48,978 条 NORMAL，873 条 incoming 副本，207 条 keeper 快照，179 条 UNKNOWN_LEGACY。正式岗位指标与发布排除副本及未知遗留记录。迁移不伪造历史审批与版本事件。

现有 22 个有效管理员（16 ADMIN、6 SUPERADMIN）补齐一期的 12 项显式权限、GLOBAL 范围。授权只补缺失项，保留已有范围；不提升普通用户角色。首次部署由 DBA 初始化，`updated_by/actor_id=NULL`，来源 `DEPLOYMENT`、事件 `GRANT_BOOTSTRAPPED`，逐项 AES-GCM 加密审计与私有部署账本均保留；没有创建这些管理员的登录会话。

两向管理服务 token、仅 Java 持有的上下文签名密钥、维护凭证在服务器生成，私有文件权限 0600，目录 0700；未改变既有快照加密密钥环。管理进程仅取得管理服务凭证与单独配置的模型连接，不取得采集、维护或上下文签名密钥。模型连接沿用当前可用 provider 配置，合成短句的真实调用已通过。

独立管理进程只监听 Python 本机 `127.0.0.1:8901`。Java 使用新增 systemd SSH 通道 `172.18.0.1:18901 → Python 127.0.0.1:8901`，仅绑定 Java 的 Docker 网桥；Python 调用 Java 沿用本机 `19100` 原通道。没有向公网开放管理模型接口。

## 已验证的边界

- Java、普通 Agent、独立管理 AI、正式网关健康正常；采集读接口包含真实 version 投影。
- 管理进程三个 Skill/六工具及普通模块隔离通过。
- 匿名管理访问、外站 Origin、仅 Cookie 的写请求被拒绝。
- 公网 internal 路由被阻止；普通采集凭证不能调用管理 AI 工具。
- 正式登录仍重定向复旦 `id.fudan.edu.cn`；生产未启用 mock 登录。
- 所有前端制品通过本机网关与正式 HTTPS 的哈希校验。

服务器业务流程验收 11 项全部通过，模式为 `DBA_SERVICE_INTEGRATION`：用独立、无密码和学号的部署测试身份调用已发布服务与真实数据库，不创建 Sa-Token、不冒充现有管理员。

| 验收步骤 | 实际结果 |
| --- | --- |
| 真实 Excel 模板解析及导入 | 恰好一条合成岗位，直接 PUBLISHED v0；同键重试没有新增记录 |
| 单人审核 | 同一测试身份提议并确认下线，OFFLINE v1；重复确认未重复写入 |
| 回退 | 原下线操作生成新提案，同一测试身份确认后 PUBLISHED v2 |
| 旧版本回退 | 原 appliedVersion 已变化，服务返回 409 / REVERT_CONFLICT，无资源变化 |
| 收尾 | 再次审核下线，OFFLINE v3，岗位及历史保留 |
| 内容筛选 | 固定唯一候选及版本，保存筛选结论 |
| 数据分析 | 唯一标记范围内新增 1、发布事件 2、下线事件 2、当前下线 1 |
| 审计与权限 | 四条业务事件 v0→v3 解密验链通过；限制范围拒绝其他来源；测试身份禁用、grant 撤销 |

合成岗位 ID 为 `2113144243692556290`，最终下线；没有修改真实岗位。最终有效授权仍为 22 个。测试身份和岗位均保留审计。

这验证业务服务中的权限、单人审核和版本/回退规则；真实管理员 SSO 登录和浏览器点击未验收。网络层认证拒绝、正式 SSO 重定向、前端资源及真实模型调用由独立生产探针验证。发布汇总为 `outputs/admin-ai-release-20261022/PRODUCTION-RESULT.json`，详细业务回执为其 `production-results/production-service-result.json`。

## 备份与停止入口

- Java 私有发布目录：`/data/fusioncareer/releases/20261022-admin-ai-r1`，含完整数据库备份、旧容器配置、原 Compose 参数、密钥配置、迁移结果、授权账本与源码快照。
- Python 私有目录：`/home/vmadmin/fusioncareer/releases/20261022-admin-ai-r1`，含关键状态备份、原 Agent 配置、管理配置与健康/权限探针回执。
- 前端目录：`/home/vmadmin/fusioncareer/releases/20261022-admin-ai-r1-frontend`，含旧静态站点备份和 `rollback-frontend.sh`。

暂停提案/发布时在当前 Java 管理 overlay 中关闭 `ADMIN_AI_PROPOSE_ENABLED` / `ADMIN_PUBLICATION_APPLY_ENABLED`，管理域 `ADMIN_AI_ENABLED` 保持开启；后者关闭会恢复旧兼容入口，不能用作紧急发布禁用开关。发布总开关同时暂停导入直发。

业务回退在变更单上生成新提案，由一名有权限的管理员确认；导入的回退为下线，保留岗位及关联记录。回退严格检查 appliedVersion，后续发生变化则返回冲突，不提供 force。

应用回滚保留新列、管理表、密钥与审计。旧写服务不维护新版本，不能直接恢复旧 Java/采集镜像并开放写入。若必须退旧镜像，应先停全部写者、维持维护状态，再由运维选择只读恢复或经审查的整库恢复；不要自动回放旧数据库备份覆盖新业务数据。
