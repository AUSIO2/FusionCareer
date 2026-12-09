"""A capability client with one fixed route family and no generic CRUD API."""

import re
from typing import Any
from urllib.parse import urlsplit

import httpx

from app.admin_ai.config import AdminAISettings
from app.admin_ai.contracts import AdminExecutionContext

TOOL_NAMES = frozenset({
    "search_admin_jobs", "read_screening_candidates", "record_screening_findings",
    "query_admin_metrics", "propose_job_publication_change", "read_admin_change",
})


class AdminToolError(Exception):
    def __init__(self, code: str, message: str, retryable: bool = False):
        super().__init__(message)
        self.code, self.message, self.retryable = code, message, retryable


class AdminToolClient:
    def __init__(self, config: AdminAISettings, *, transport: httpx.AsyncBaseTransport | None = None):
        parsed = urlsplit(config.backend_base_url)
        if parsed.scheme not in {"http", "https"} or not parsed.hostname or parsed.username or parsed.password:
            raise ValueError("admin backend must be an HTTP(S) origin without user credentials")
        if parsed.query or parsed.fragment or parsed.path not in {"", "/"}:
            raise ValueError("admin backend must be an origin, not a configurable tool route")
        self._config = config
        self._transport = transport
        self._client: httpx.AsyncClient | None = None

    async def call(
        self,
        tool_name: str,
        arguments: dict[str, Any],
        context: AdminExecutionContext,
        tool_call_id: str,
        provenance: dict[str, str],
    ) -> Any:
        if tool_name not in TOOL_NAMES or tool_name not in context.allowed_tools:
            raise AdminToolError("TOOL_FORBIDDEN", "当前工具未获授权")
        if not re.fullmatch(r"[A-Za-z0-9_-]{1,128}", tool_call_id):
            raise AdminToolError("INVALID_TOOL_CALL_ID", "工具调用标识无效")
        if not self._config.service_token:
            raise AdminToolError("ADMIN_AI_UNAVAILABLE", "管理工具服务尚未配置")
        if self._client is None or self._client.is_closed:
            self._client = httpx.AsyncClient(
                base_url=self._config.backend_base_url,
                transport=self._transport,
                timeout=self._config.tool_timeout_seconds,
                follow_redirects=False,
                trust_env=False,
            )
        headers = {
            "X-Admin-AI-Service-Token": self._config.service_token,
            "X-Admin-Agent-Context": context.agent_context,
            "X-Admin-Tool-Call-Id": tool_call_id,
            "X-Admin-Request-Id": context.request_id,
            "X-Admin-Run-Id": context.run_id,
            "X-Admin-Skill-Id": provenance["skillId"],
            "X-Admin-Skill-Version": provenance["skillVersion"],
            "X-Admin-Instruction-Hash": provenance["instructionHash"],
            "X-Admin-Tool-Contract-Version": provenance["toolContractVersion"],
            "X-Admin-Prompt-Version": provenance.get("promptVersion", "1"),
            "X-Admin-Model-Version": provenance.get("modelVersion", self._config.llm_model),
        }
        try:
            response = await self._client.post(
                f"/internal/admin-ai/tools/{tool_name}", json=arguments, headers=headers,
            )
        except httpx.TransportError as error:
            raise AdminToolError("TOOL_UNAVAILABLE", "管理工具服务暂时不可用", True) from error
        if response.is_redirect:
            raise AdminToolError("INVALID_BACKEND_RESPONSE", "管理工具响应无效")
        if len(response.content) > 1_048_576:
            raise AdminToolError("TOOL_RESULT_TOO_LARGE", "工具结果过大，请缩小查询范围")
        try:
            envelope = response.json()
        except (ValueError, UnicodeDecodeError) as error:
            raise AdminToolError("INVALID_BACKEND_RESPONSE", "管理工具响应无效") from error
        if not isinstance(envelope, dict) or "code" not in envelope:
            raise AdminToolError("INVALID_BACKEND_RESPONSE", "管理工具响应无效")
        if response.is_success and str(envelope["code"]) == "200":
            return envelope.get("data")
        status = response.status_code if not response.is_success else envelope["code"]
        errors = {
            400: ("VALIDATION_ERROR", "工具参数校验未通过"),
            401: ("CONTEXT_INVALID", "管理身份已失效"),
            403: ("CONTEXT_INVALID", "管理权限或上下文已失效"),
            404: ("RESOURCE_NOT_FOUND", "管理资源不存在或不在授权范围内"),
            409: ("CONFLICT", "对象或计划已变化，请重新读取"),
            410: ("EXPIRED", "筛选结果或计划已过期"),
            422: ("VALIDATION_ERROR", "业务规则校验未通过"),
            428: ("EXPECTED_VERSION_REQUIRED", "缺少对象预期版本"),
        }
        code, message = errors.get(status, ("TOOL_UNAVAILABLE", "管理工具服务暂时不可用"))
        raise AdminToolError(code, message, response.status_code >= 500)

    async def close(self):
        if self._client is not None:
            await self._client.aclose()
