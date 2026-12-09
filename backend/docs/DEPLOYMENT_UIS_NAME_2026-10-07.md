# 2026-10-07 UIS 姓名字段修复部署

状态：已于 2026-10-07 00:49（Asia/Shanghai）部署，Java、Python 网关和正式 HTTPS 验证通过。

## 修复与证据

本次使用一次真实 UIS 授权直接调用复旦 v3 `userInfo`，确认 JSON 根层 `user_name` 为姓名、
`user_id` 为学工号。原解析器漏掉了 `user_name`，导致已有账号继续使用学号占位。
修复优先读取这两个实测字段，保留旧格式兼容与已有姓名保护；缺失姓名在下次正常 UIS 登录时补齐。
独立取证没有替换或重启后端，没有保存身份字段值或 Token；临时取证进程已停止。

## 发布版本

- 线上基础版本：`fusioncareer-backend:algorithm-20261002-f5ffc85`。
- 发布镜像：`fusioncareer-backend:uis-name-fix-20261007`。
- 镜像 ID：`sha256:91cfedc40821c07822e8cdf958edc0cfd84102ac5fc3936f0a71962c2c90be84`。
- 线上 JAR SHA-256：`7c0de6e137b55de7c71c4ae0c3ed944fe5466a92b8b03a520fd70d9309638615`。
- 发布目录：Java 机 `/data/fusioncareer/releases/20261007-uis-name-fix`。

镜像基于当前线上镜像构建，只替换 JAR 内
`BOOT-INF/classes/com/fusioncareer/service/impl/FudanSsoServiceImpl.class`。
已逐个比对 JAR 条目，其他条目的字节内容完全一致。Java 17 字节码、部署后的镜像和 JAR 校验值均已核对。
原版 JAR、原镜像、发布/回滚脚本和校验清单保留在发布目录。

Compose 使用原有配置文件并追加本次覆盖文件，只重建 `backend`。运行环境与上传卷挂载逐项匹配原容器，
MySQL 和 SSH 隧道容器 ID 不变。包含既有密钥的环境快照仅存放于服务器受限文件，不进入仓库或镜像构建上下文。

## 验证

- 本地姓名映射、字段优先级和学号过滤共 5 项测试通过，Maven 打包通过。
- Java `/sys/health` 返回 200、`UP`。
- Python 网关 `/api/sys/health` 返回 200、`UP`。
- 正式 HTTPS `/api/sys/health` 返回 200、`UP`，使用默认 TLS 验证。
- 匿名 `/api/user/me` 返回 401。
- `/fudan/login` 返回 302，重定向至复旦认证中心，应用 ID 为 `fusioncareer`。

发布后未代替用户完成正常 UIS 登录；实际姓名入库和页面显示需要用户重新登录验证。
Java 重启已使旧登录会话失效。

## 回滚

进入 Java 机后执行：

```sh
bash /data/fusioncareer/releases/20261007-uis-name-fix/rollback.sh
```

回滚脚本恢复原镜像和原运行环境，仅重建 `backend`，不操作数据库或上传卷。
