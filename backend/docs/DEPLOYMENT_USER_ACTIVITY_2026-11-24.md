# 2026-11-24 用户访问与登录日志上线记录

北京时间 **2026-11-24 20:38** 完成前后端切换，20:41 完成 HTTPS 入口验收。

## 数据库

- 已执行 `V20261124.1__user_activity_log.sql`，新增 `fc_user_activity_log`。
- 8 个字段、自增主键、事件唯一键和 2 个查询索引均已核验。
- 原有业务数据保留；旧 Nginx 及登录文本日志未回填。新事件自此次上线开始积累。
- 迁移前完整数据库备份保存在 Java 主机 `/data/fusioncareer/releases/20261124-user-activity-r1/database-before.sql.gz`。
- 日常查询使用 [统计 SQL](sql/user-activity-metrics.sql)。

## 当前版本

- 后端镜像：`fusioncareer-backend:user-activity-20261124-r1-prod`。
- 后端 JAR SHA256：`a62552780e0bf644c1172b14e83437ddb080d3e58353ae5f857bc127fa198e5e`。
- 前端入口 SHA256：`5548583cc8928a5080a038d8ee17b6ac124477c5b0bac98701e08d2c9e548bd2`。
- 后端以原线上 JAR 为基底，只加入本功能的类和迁移；原 78 个依赖及其他配置保持不变。
- 前端先安装资源，再原子切换入口；37 个资源哈希核验通过，旧资源保留。

Java 发布目录：`/data/fusioncareer/releases/20261124-user-activity-r1`。

Python 网关发布目录：`/home/vmadmin/fusioncareer/releases/20261124-user-activity-r1`。

## 验收

- 工作区后端 63 项、前端 131 项测试通过。
- 最终候选 JAR 在独立 MySQL 上完成启动、模拟登录、访问入库、重复 UUID 去重、401 和 400 验证。
- 生产数据库使用无学工号的合成账号验证实际 Mapper 入库与角色快照，整个事务回滚，测试用户及事件均未保留。
- HTTPS `/api/sys/health` 返回 200；未登录 `POST /api/user/activity/visit` 返回 401。
- HTTPS 前端入口与主脚本哈希匹配发布版本；后端启动无 ERROR，未出现活动记录写入失败。

## 回退

先确认线上仍为本次版本。以下操作保留新表和已采集事件：

1. 在 Python 网关执行：

```bash
python3 /home/vmadmin/fusioncareer/releases/20261124-user-activity-r1/publish-frontend.py rollback
```

2. 在 Java 主机执行：

```bash
python3 /data/fusioncareer/releases/20261124-user-activity-r1/publish-backend.py rollback
```

前端恢复原入口并保留所有新旧资源；后端恢复之前的镜像和 Compose 配置。无需回滚或删除活动日志表。
