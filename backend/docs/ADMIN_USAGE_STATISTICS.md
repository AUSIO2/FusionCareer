# 管理端使用统计

入口：管理后台 → 系统管理 → 使用统计。仅超级管理员可查看。

2026-11-25 已加入独立的历史入口汇总和登录统计快照，新采集记录明确标注采集起点。历史数据未与实时去重人数相加，未知值保持为空；恢复范围和原始日志缺失情况见 [历史恢复说明](USAGE_HISTORY_RECOVERY_2026-11-25.md)。

支持北京时间日期区间、学生端账号/全部账号筛选、今天/近7天/近30天/上线至今快捷范围、按日统计、登录与访问明细分页，以及八列矩形 CSV 导出。上线至今以 2026-10-16 为起点；超过 366 天后改用日期区间查询。

## 查询接口

两个接口均要求 `SUPERADMIN`，只读，并返回 `Cache-Control: private, no-store`。

| 接口 | 参数 | 返回 |
| --- | --- | --- |
| `GET /admin/activity/summary` | `from`、`to`、`cohort` | 访问/登录汇总、按日数据、首条记录时间及 `ai` 汇总/按日数据 |
| `GET /admin/activity/events` | 相同参数，另有 `eventType`、`page`、`size` | 登录与访问明细分页 |

经公网网关访问时加 `/api` 前缀。`from/to` 使用 `YYYY-MM-DD`，均包含当天，最多 366 天；默认上海时间近 7 天。`cohort` 为 `STUDENT`（默认）或 `ALL`。`eventType` 可省略，或使用 `LOGIN/VISIT`；默认每页 20 条，最多 100 条。ID 和 long 计数字段沿用现有接口的 JSON 字符串格式。

## 统计口径

- 登录/访问来自 `fc_user_activity_log`，只计 `LOGIN/SSO` 与 `VISIT/WEB`。学生端范围按事件发生时的普通角色和学工号快照筛选。
- AI 来自学生端 `fc_ai_message` 的 USER 消息，覆盖所有留存 epoch。使用人数按用户去重，会话段按用户和 epoch 去重，轮次按用户请求去重。学生端范围按当前账号普通角色和非空学工号筛选；全部账号范围保留孤立历史消息。
- 助手回复按用户、epoch、request_id、run_id 配对，分类为完成、取消、失败及未完成。窗口归属依据用户消息创建时间，回复创建时间须早于窗口上界，状态取当前记录值。
- 汇总人数在整个区间去重，不将每日人数相加。两类按日表各自只列有对应记录的日期。访问/登录首条记录与 AI 首条记录分别返回。
- AI 统计不包含管理 AI 工作区消息、独立简历解析或仅打开聊天窗口。现有消息被物理删除后，不再出现在留存记录统计中。

## 发布记录

北京时间 **2026-11-24 21:44** 上线，21:46 完成 HTTPS 验收。

- 镜像：`fusioncareer-backend:admin-activity-20261124-r1-prod`。
- JAR SHA256：`ff8c76679e2457a41552a7d1d8b2469853b50ca2d61c2504784b259a4ff8d216`。
- 前端 index SHA256：`b5f51d77cf4e83285f4519294d05d3ed41acb2222d85de0c6f05af30924d0fc2`。
- 本次无 DDL，只新增 11 个查询类；原日志写入、SSO、schema 和依赖保持不变。
- 后端 28 项、前端 156 项测试及桌面/窄屏浏览器验证通过。生产数据库只读核对确认访问与 AI 汇总一致。
- 发布目录：Java `/data/fusioncareer/releases/20261124-admin-activity-r1`；Python 网关 `/home/vmadmin/fusioncareer/releases/20261124-admin-activity-r1`。

需要回退时，先确认线上仍为本版本，再在网关执行发布目录内 `publish-frontend.py rollback`，在 Java 主机执行对应目录的 `publish-backend.py rollback`。回退到上一版访问日志采集功能，保留数据库表与已有记录。
