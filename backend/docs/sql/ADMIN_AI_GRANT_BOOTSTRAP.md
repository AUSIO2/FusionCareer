管理端授权初始化使用 `admin-ai-grant-candidates.sql` 导出有效 ADMIN/SUPERADMIN 清单，再由 `deploy/scripts/bootstrap-admin-ai-grants.py` 调用正式授权 API。SQL 只读；授权服务会写入 `updated_by`、授权版本和加密的 `ADMIN_GRANT / GRANT_CHANGED` 审计，避免直接 INSERT 绕过这些记录。

默认只生成预览；加 `--apply` 才执行。缺失授权初始化为 12 项一期权限、GLOBAL 范围、长期有效，恢复此前管理员的全局岗位阅读、内容编辑和导入直发能力，并开启三个 AI skill、单人发布/撤回审核和变更查看。既有授权即使已禁用、过期、范围受限也完全保留，须另由超级管理员按预期版本人工调整。用户的角色、状态和授权版本会再次从 HTTP 读取；并发变更导致中止。

部署人员使用真实超级管理员登录会话，令牌存入权限 0600 的私有文件（不要放入命令行或日志）。`--authorizer-id` 必须与 `/user/me` 返回的有效 SUPERADMIN 一致。授权接口本身不依赖 `ADMIN_AI_ENABLED` 开关，可在新 Java 启动后、总开关启用前执行。

```sh
python3 deploy/scripts/bootstrap-admin-ai-grants.py \
  --base-url http://127.0.0.1:19100 \
  --candidates /private/release/grant-candidates.jsonl \
  --authorizer-id <真实授权者ID> \
  --token-file /private/release/superadmin.session \
  --reason '管理端AI一期上线；保留既有管理员全局手工能力，开启三个skill及单人审核；授权范围GLOBAL' \
  --receipt /private/release/grants-plan.json
```

审查预览后使用同一参数、不同 receipt 路径并增加 `--apply`。执行中断时先查看 receipt；已成功授权不会回滚。重新导出 SQL 候选清单再运行，即会保留所有已有授权，实现重入安全。脚本会拒绝远程明文 HTTP 和重定向；生产 HTTP 应走本机 SSH 端口转发。任何 HTTP 凭据均不会写入 receipt。

生产验收 SQL：核对候选管理员均有明确授权，审查已有范围是否应保持；核对 `updated_by` 与授权者，以及 `fc_admin_audit_event` 中每个新授权的 `resource_type='ADMIN_GRANT'`、`resource_id=user_id`、`to_version=1`。不要删除审计和授权版本来回退；授权回收应由同一 PUT 接口按最新版本执行（enabled=false），审计会保留。

首次部署恢复既有人工界面时，若重启后暂缺真实 SSO 会话，可由 DBA 执行 `AdminAiGrantBootstrap`。它不创建会话；使用既有 `USER_CHANGE_KEY/KEYS/KEY_VERSION` 生成与应用一致的 AES-256-GCM 快照，AAD 为 `admin-ai:grant:{id}:1`，保持原密钥环不变。授权者记录为部署来源而非伪造用户：`updated_by=NULL`、`actor_id=NULL`、`origin=DEPLOYMENT`、`event_type=GRANT_BOOTSTRAPPED`；release、DBA 操作人标签、原因、权限和 GLOBAL 范围同时进入加密审计与 release 私有 JSON ledger。不会增加业务表。

```sh
# 在本地以 JDK17 目标编译；把 .class 文件放入服务器私有目录。
javac --release 17 -d /private/release/bootstrap deploy/scripts/AdminAiGrantBootstrap.java
# 先用 admin-ai-grant-candidates.tsv.sql 导出 id/role/status/grantVersion 四列 TSV。
# 在与生产 Java 相同的旧 JRE 镜像中运行，env-file 必须使用原 keyring。
docker run --rm --network none \
  --env-file /private/release/existing-keyring.env \
  -v /private/release:/release \
  --entrypoint java fusioncareer-backend:job-deadline-sort-20261022-r1-prod \
  -cp /release/bootstrap AdminAiGrantBootstrap \
  --candidates /release/grant-candidates.tsv \
  --release-id admin-ai-20261022-r1 \
  --operator '实际DBA操作人或部署执行者标识' \
  --reason '一期部署；保留既有管理员全局人工能力并开启三个skill和单人审核' \
  --output /release/grants-bootstrap.sql \
  --ledger /release/grants-bootstrap-ledger.json
```

生成器仅写权限 0600 的新文件，默认不执行数据库写入。审查 SQL 和 `GENERATED_NOT_EXECUTED` ledger 后，在全部写者暂停期间使用 mysql batch 模式执行，禁用 `--force`；保存执行结果并将 ledger 的执行状态另记在 release 验收文件中。SQL 按用户 ID 顺序锁定候选，重新校验有效 ADMIN/SUPERADMIN 与缺失授权；grant、加密 audit 和 session epoch 更新在同一事务中。已有 grant 一律不覆盖。重复执行不会修改已有 grant 或增加重复 audit。不要把候选文件当作实际执行结果；以末尾 SELECT 返回的 audit ID 与 ledger 核对。
