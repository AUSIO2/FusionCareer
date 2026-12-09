# 2026-10-07 提案拒绝状态同步修复

状态：Java、Python Agent 与前端已更新，上线健康检查、协议联动和卡片回归通过。

## 根因与修复

拒绝接口已正确将操作写为 REJECTED，但 Java 发给 Agent 的历史只有角色/正文，摘要也可能保留
旧“待确认”文字。每轮缺少当前状态，模型可能继续沿用旧信息。

Java 现从数据库投影当前用户、当前 epoch 最近 100 条提案的实时状态，仅含
`actionId/status/requiresConfirmation/toolName`。历史消息携带其提案 ID 引用，供多个提案关联；
原聊天正文和用户资料保持不变。Python 将这些状态与引用同时送入工具规划和最终回答，
规则要求当前状态覆盖旧历史/摘要，已拒绝等终态不能继续要求确认或仅凭历史重建提案。
摘要不再保存易过期的提案生命周期及确认待办。

卡片在 POST 成功后立即采用返回状态，同一提案的重复卡片同步更新，详情刷新失败也保留已拒绝状态。
结果栏采用“岗位与修改记录”标签，不再将全部记录标作待确认；拒绝不会自动发送聊天消息。

## 工件与范围

- Java 镜像：`fusioncareer-backend:action-state-fix-20261007`。
- Java 镜像 ID：`sha256:bbd261cc0bffa73bdd431816336090ee67c6dabd54feab5aaa117bf2630ae2df`。
- 新 JAR SHA-256：`5a538d51cb41db2e957cf4b078eccab8e1288211d5fd8ea829c1b59d4433fa12`。
- 原 JAR SHA-256：`76f101be3422e9cdca4a266d0b9cff42d2a6bc1aae40f02f4194da84ca54026a`。
- Python 镜像：`fusioncareer-agent:action-state-fix-20261007`。
- Python 镜像 ID：`sha256:34a86f9d9f2f4ba000ddb92877f421644730771bb603484dd0dd37efb8e61a30`。
- Python 路由 SHA-256：`1acc1edf8d9e751c275dabac7faf67343309c9292cb0614cf4d093205c58dd28`。
- 前端入口：`assets/index-D-fF1-Xc.js`。
- 前端 index SHA-256：`4992b2493c2f2149019cc20c25d44a14fe39aa7d035399c0dd928c007f5a4b05`。

Java 基于当前草稿搜索版本，仅更新 AiChatService、AiStreamService、AgentStreamClient 类族及新增
ActionState record；JAR 其他条目和依赖字节一致。Python 基于当前算法镜像，仅更新实际 Uvicorn
使用的 `/app/app/api/routers/chat.py`。运行环境、启动参数、网络、端口、重启策略、CPU/内存配置及数据卷核验一致。
MySQL、SSH 隧道、Nginx 没有重建；草稿全文搜索、UIS 姓名修复、算法功能、院楼背景和毛玻璃保留。
无数据库迁移，没有清空会话或修改用户资料；发布前活动聊天运行计数为 0。

运行配置快照只保存在服务器受限目录/文件，未进入代码仓库或应用镜像。

## 验证

- Java AiChatTest：14 项通过，含真实拒绝接口到下一轮 SSE、历史/旧摘要迟到回写、全部终态、用户/epoch 隔离及历史引用边界。
- Python 内部聊天测试：32 项通过，捕获规划和回答的实际输入，覆盖混合提案状态、兼容旧调用及长度边界。
- 前端现有测试 24 项与构建通过；拒绝、重复卡片、刷新失败、无自动聊天和刷新恢复回归通过。
- 在实际发布镜像中，Java 构造的合成协议由 Python 解析，并通过隔离模型夹具验证两阶段都接收到
  REJECTED/false 与对应历史引用；没有真实 LLM 或业务 Tool 调用，没有使用真实用户聊天内容。
- 正式站点前端资源的浏览器回归通过，API 使用隔离夹具；外部图标/字体样式请求也使用测试替代响应，验证的是卡片行为。
- 前端服务器、源站 HTTP、正式 HTTPS 的全部 23 文件哈希一致；正常校验 TLS。
- Java、Python Agent 及网关健康检查通过；匿名 Assistant 为 401，外部内部聊天路径为 404。

Java 重启可能使已有登录会话失效，请刷新并重新登录。历史中已经生成的旧文本保持原样，后续请求通过实时状态纠偏。

## 备份与回滚

Java：`/data/fusioncareer/releases/20261007-action-state-fix-1gdgeR`，含原 JAR、差异证明、配置核验、协议检查和回滚。
Python：`/home/vmadmin/fusioncareer/releases/20261007-action-state-fix-1gdgeR`，含原路由、配置核验、协议夹具及回滚。
前端：`/home/vmadmin/fusioncareer/releases/20261007-action-card-fix-1gdgeR`，含完整旧静态目录备份与 HTTP/HTTPS 校验记录。

在对应服务器执行：

```sh
bash /home/vmadmin/fusioncareer/releases/20261007-action-card-fix-1gdgeR/rollback-frontend.sh
bash /data/fusioncareer/releases/20261007-action-state-fix-1gdgeR/rollback-backend.sh
bash /home/vmadmin/fusioncareer/releases/20261007-action-state-fix-1gdgeR/rollback-agent.sh
```

仅回滚应用/静态版本，不操作数据库、持久卷或隧道。本机既有 HTTPS 域名解析问题未改动，验证使用请求级既有网关解析覆盖。
