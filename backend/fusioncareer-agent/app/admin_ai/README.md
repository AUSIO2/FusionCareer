# 管理AI独立进程

本目录只启动三个随镜像发布的领域Skill及六个固定工具，不导入普通app.main，不扫描business/platform，不启动DAG、runtime插件、爬虫、调度器或普通BackendClient。

启动：在 fusioncareer-agent 中执行 `uvicorn app.admin_ai.main:app --host 127.0.0.1 --port 8901`，或 `python -m app.admin_ai`。

配置均为 `ADMIN_AI_` 前缀，默认关闭；本入口不自动读取普通 `.env`。至少设置：

- ADMIN_AI_ENABLED=true
- ADMIN_AI_PROPOSE_ENABLED=true（只创建待确认提案）
- ADMIN_AI_SERVICE_TOKEN：管理AI到Java的专用服务密钥，至少32字符
- ADMIN_AI_INCOMING_SERVICE_TOKEN：Java到管理AI的独立密钥，至少32字符；缺省复用SERVICE_TOKEN
- ADMIN_AI_BACKEND_BASE_URL：Java的HTTP(S) origin，例如 http://java-backend:9100
- ADMIN_AI_LLM_BASE_URL / ADMIN_AI_LLM_API_KEY / ADMIN_AI_LLM_MODEL

部署该进程时不注入 INTERNAL_SERVICE_TOKEN、AGENT_ADMIN_TOKEN、采集Cookie和文件存储凭证，不挂载爬虫/runtime卷。复用的LLMClient只使用注入的管理LLM配置。与普通用户端助手分开运行及灰度。

Java调用 `POST /api/internal/admin-chat/stream`，同时传 X-Admin-AI-Service-Token 与 X-Admin-Agent-Context。请求字段：runId、epoch、requestId、assistantMessageId、input、history（仅user/assistant）和toolScopes（本轮服务端允许的固定工具名；空列表没有工具）。可选userMessageId。

六工具精确schema由各Skill的schema.py定义，registry显式绑定；调用Java的路由固定为 `/internal/admin-ai/tools/{toolName}`。operator、权限、context、token均不属于模型参数。Java仍须每次校验当前管理员、scope、版本及幂等，Python不解码并信任签名载荷。

服务端可调用 `GET /api/internal/admin-chat/capabilities`（同服务密钥）读取三个Skill的版本、指令hash、工具结构与上限。stream可选skillId，选择时只会缩小本轮工具集合；默认按任务使用获准的六工具。来源header另带Skill版本/指令hash/工具合同版本/提示词版本/配置模型版本，供Java留痕，不来自模型JSON。

SSE发送start/tool_status/delta/done/error/ping，并用screening_reference、analytics_reference、change_set_reference返回可重查的typed引用。所有事件包含runId。取消连接会取消当前推理及待完成工具等待；已经提交的提案保留，确认和回退仍由Java/UI执行。

人工import直接发布不属于此助手工具。单人真人确认可由发起人本人完成；模型只能创建PENDING_REVIEW。
