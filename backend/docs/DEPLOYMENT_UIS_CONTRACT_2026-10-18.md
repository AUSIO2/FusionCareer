# 2026-10-18 UIS v3 字段契约收口与生产热更新

状态：已于 2026-10-18 23:35（Asia/Shanghai）完成生产热更新和两次真实 UIS 回调验证。

## 真实回调证据

一次性取证分支只记录 JSON 路径和类型，不记录字段值、OAuth code、Access Token 或本地 Sa-Token；
取证回调不建账号、不写个人资料、不签发本地登录态。现场响应为根层扁平对象，且恰有以下字段：

```text
$.department:string
$.email:string
$.mobile:string
$.sessionId:string
$.user_id:string
$.user_name:string
$.user_type:string
```

没有观测到 `major*`、`userId/sub/uid/username`、姓名/联系方式别名或 `data` 包装层。
该证据证明本次账号、该时刻的响应形状；复旦未公开 v3 成功响应 schema，不能外推所有身份类别的可选字段集合。

## 最终解析规则

- 身份只接受根层文本 `user_id`；缺失、空白或类型错误时拒绝登录。
- 个人资料只读取根层 `user_name`、`mobile`、`email`。
- `user_type`、`sessionId`、`department` 可验证类型但不持久化；`department` 不再猜作专业。
- 删除 ID、姓名、电话、邮箱的全部别名，删除 `data` 递归和全部 `major*` 导入。
- 响应中的未知新增字段可存在，但不参与身份或资料映射。
- 姓名响应不再用历史 `username` 兜底。
- 保留首次登录三表原子创建、已有账号空资料补全、字段长度保护和资料同步失败不阻断登录。

严格解析的第二次真实登录成功：账号唯一匹配且状态正常，Profile、Resume、姓名、手机、邮箱均存在；
Java 日志无资料同步错误，也没有匹配到 Token 值。

## 日志安全

- 生产配置关闭 Sa-Token 操作日志，避免监听器输出本地会话凭证。
- Python Nginx 为精确 `/fudan/callback` 关闭 access log，并增加
  `Cache-Control: no-store` 与 `Referrer-Policy: no-referrer`。
- 新 Nginx 容器经历真实回调后，callback query 日志匹配数为 0。
- 校内 APISIX 是否保存完整 query 不在本系统可观测范围内，需由其管理方确认。

## 验证

- Java 全量测试：306 passed。
- Schemathesis：62 个操作、2424 个用例通过。
- Java、Python 网关健康检查为 `UP`；Agent 为 `healthy`。
- Java 容器重启次数 0，启动错误 0，Token 日志匹配 0。
- 生产数据只读审计：114 个账号，无重复学工号组；45 份非空专业中无纯数字值，
  也无历史已知院系编号 `100286`，因此本次未执行数据迁移。

## 发布与回滚

- Java 镜像：`fusioncareer-backend:sso-contract-20261018-r2-prod`
- Java 发布目录：`/data/fusioncareer/releases/20261018-sso-contract-r2`
- Java 回滚：`bash /data/fusioncareer/releases/20261018-sso-contract-r2/rollback-java.sh`
- Nginx 发布目录：`/home/vmadmin/fusioncareer/releases/20261018-sso-callback-log-hardening-r1`
- Nginx 回滚：`bash /home/vmadmin/fusioncareer/releases/20261018-sso-callback-log-hardening-r1/rollback-nginx.sh`

Java 回滚恢复到 `sso-profile-hotfix-20261018-r1`；两个回滚均不操作数据库或前端文件。
