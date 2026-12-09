# 2026-10-07 草稿箱全文搜索发布

状态：Java 与前端已发布，生产只读查询、浏览器交互和正式网关资源校验通过。

## 功能

草稿箱增加搜索框、回车搜索、清除和无结果提示。请求使用
`/admin/job-post/list?status=OFFLINE&fullText=true&keyword=...`，搜索已有岗位文本字段，
包括正文、要求、备注、联系方式和来源链接。保持状态筛选、匹配总数和分页，搜索切换清除批量勾选，
较慢的旧请求不会覆盖新结果。侧栏仍显示整个草稿箱总数。

全文管理员查询按 `created_at DESC, id DESC` 排序，避免同一批导入草稿的时间戳相同时分页重复。
普通岗位接口与未启用全文参数的查询保持原行为。无需数据库迁移，不调用 AI。

## 版本与备份

- 线上基础镜像：`fusioncareer-backend:uis-name-fix-20261007`。
- 新镜像：`fusioncareer-backend:draft-search-20261007`。
- 新镜像 ID：`sha256:f25ed7481843c84c5ef0070a1c6f4f812530cdc0741e1d2758689a89f63b35aa`。
- 新 JAR SHA-256：`76f101be3422e9cdca4a266d0b9cff42d2a6bc1aae40f02f4194da84ca54026a`。
- 原 JAR SHA-256：`7c0de6e137b55de7c71c4ae0c3ed944fe5466a92b8b03a520fd70d9309638615`。
- 前端入口：`assets/index-DPdfA_nW.js`。
- 新 `index.html` SHA-256：`151cc770ddbe2be49611717493e2eb770c80945bb3b8dd9b4cd669bbdd97a7bb`。
- 前端发布包 SHA-256：`e1051d11c9a09ce00151ca13b1848f11c6388a75140009b3408a9c9d8ad5a32f`。

Java 发布目录：`/data/fusioncareer/releases/20261007-draft-search-iWHlxC`。
前端发布目录：`/home/vmadmin/fusioncareer/releases/20261007-draft-search-iWHlxC`。

基于当前线上镜像，仅替换 `JobPostServiceImpl.class` 和嵌套 API JAR 中的
`JobPostQueryRequest.class`；其他 JAR 条目的解压字节逐项一致，保留已上线的 UIS 姓名修复。
嵌套 API JAR 仍采用 Spring Boot 要求的 STORED 格式，两个 class 均为 Java 17 字节码。
差异证明、原 JAR、新 JAR、镜像、运行配置核验结果及回滚脚本保留在 Java 发布目录。
含密钥的配置快照只存于服务器受限文件，未复制进应用镜像或代码仓库。

Java 发布使用原 Compose 配置链追加本次覆盖，仅重建 backend。环境、启动参数、端口、网络、重启策略和上传卷逐项核验一致，
MySQL 与 SSH 隧道容器 ID 不变。前端先备份完整目录，再复制资源并原子切换入口，保留旧哈希资源。
Python Agent、Nginx 容器 ID 不变；院楼背景与中央毛玻璃保留。

## 验证及范围

- 本地查询集成测试 26 项全通过，包含同时间戳分页；Maven 打包成功。
- 前端 24 项现有测试与构建成功，浏览器验证搜索、分页、清除、总数、勾选清理和慢请求竞态。
- 核对线上 `fc_job_post` 的现有列，搜索所需 22 列全部存在，无 DDL。
- 新镜像的独立 Java 检查程序加载实际查询类，以只读 JDBC 事务查询现有生产数据，不启动 Spring 应用或修改账户、岗位。
  `负责` 匹配 831 条、`要求` 匹配 629 条、`http` 匹配 3807 条草稿；对应仅岗位名/公司搜索均为 0。
  每组前两页均为 20 条、状态全为 OFFLINE、无重复，并验证 SQL 形状关键词按字面量处理。
- 发布后运行 JAR 校验值与发布包一致。Java、Python 网关和正式 HTTPS 健康接口为 UP，匿名管理员搜索请求返回 401。
- 正式 HTTPS 网关全部 23 个前端文件与本地哈希一致，正常校验 TLS 证书。
- 正式站点的实际前端资源通过浏览器交互测试；这些浏览器 API 响应使用隔离测试夹具，未创建真实登录会话或写入生产数据。
  数据查询能力由前述只读生产验证确认，没有代替真实管理员完成 UIS 登录。

本机域名解析仍指向内网 HTTP 源站，HTTPS 验证使用既有 `175.186.248.2` 网关的请求级解析覆盖，未修改系统或域名 DNS。
Java 重启可能使已有会话失效，用户应刷新页面并重新登录。

## 回滚

先在 Python 机恢复旧前端：

```sh
bash /home/vmadmin/fusioncareer/releases/20261007-draft-search-iWHlxC/rollback-frontend.sh
```

再在 Java 机恢复搜索发布前的后端镜像及相同运行环境：

```sh
bash /data/fusioncareer/releases/20261007-draft-search-iWHlxC/rollback-backend.sh
```

后端备份镜像为 `fusioncareer-backend:before-draft-search-20261007-iwhlxc`，回滚保留姓名修复，不操作数据库、上传卷或隧道。
