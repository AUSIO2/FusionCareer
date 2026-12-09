# 用户访问与登录记录

`fc_user_activity_log` 统一保存登录和页面访问事件。统计直接读取该表，示例 SQL 位于 [user-activity-metrics.sql](sql/user-activity-metrics.sql)。

## 记录方式

| 事件 | 触发时机 | 来源 |
| --- | --- | --- |
| `LOGIN` | 统一认证成功并签发本地登录令牌后，每次成功登录记录一条 | `SSO` |
| `LOGIN` | 本地开发环境模拟登录成功 | `MOCK` |
| `VISIT` | 已登录用户新开或刷新网站，前端完成启动后上报一次 | `WEB` |

页面内路由切换、普通 API 请求、静态文件请求不增加 `VISIT`。新标签页和刷新会生成新的事件 ID。匿名页面不记录访问。

记录保存用户 ID、事件类型、角色和是否有学工号的快照、来源及北京时间。角色修改后，已有记录保持原值。SQL 中 `user_role=0 AND has_school_identity=1` 对应学生端普通账号，登录统计使用 `source='SSO'`。

## 访问接口

`POST /user/activity/visit`，经网关访问为 `/api/user/activity/visit`。需要 `Fusion-Token` 鉴权。

```json
{"eventId":"9dfd5525-33df-40e8-83d6-a613c793f477"}
```

用户身份、角色、来源与时间由服务端确定。客户端只提交本次页面打开生成的 UUID。同一用户、事件类型和 UUID 有数据库唯一约束，重复上报返回成功且保持原记录。不同用户的相同 UUID 互不影响。

前端上报使用独立的静默请求，网络错误和服务端错误最多尝试三次，单次五秒超时，重试沿用同一个 ID。401、403、其他客户端错误不重试，也不修改已有登录状态。登录记录写入失败会在后端记录异常类型，登录流程继续；访问接口写入失败返回错误，供客户端重试。

## 部署顺序

1. 在 Java 主机执行 [V20261124.1__user_activity_log.sql](../fusioncareer-biz/src/main/resources/db/migration/V20261124.1__user_activity_log.sql)。迁移只创建新表，可重复执行。
2. 发布后端，验证未登录访问接口返回 401。
3. 发布学生端前端。用测试账号登录、刷新一次，检查 `LOGIN` 与 `VISIT` 记录；同一 `eventId` 重发两次仍只有一条 `VISIT`。

示例建表命令，在 Java 主机项目根目录执行：

```bash
docker compose -f deploy/docker-compose.java.image.yml --env-file .env.production \
  exec -T mysql sh -c 'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; exec mysql -uroot "$MYSQL_DATABASE"' \
  < fusioncareer-biz/src/main/resources/db/migration/V20261124.1__user_activity_log.sql
```

回退应用版本时保留新增表和记录即可。新表从功能启用后开始积累，历史 Nginx 日志和登录文本日志不自动回填。
