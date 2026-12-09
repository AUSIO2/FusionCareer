"""Validate tool input before fixed domain dispatch; no authority in model JSON."""

import json
from dataclasses import dataclass
from typing import Any

from pydantic import ValidationError

from app.admin_ai.client import AdminToolError
from app.admin_ai.contracts import AdminExecutionContext
from app.admin_ai.registry import PROPOSAL_TOOL, TOOL_BINDINGS


@dataclass(frozen=True)
class AdminToolResult:
    content: str
    succeeded: bool
    reference: dict[str, Any] | None = None
    proposed: bool = False
    evaluated_count: int = 0
    terminal: bool = False


def error_result(code: str, message: str, retryable: bool = False) -> AdminToolResult:
    return AdminToolResult(json.dumps({"error": code, "message": message, "retryable": retryable},
                                      ensure_ascii=False), False, terminal=code == "CONTEXT_INVALID")


def _reference(name: str, data: Any, arguments: dict) -> dict[str, Any] | None:
    if not isinstance(data, dict):
        return None
    if name in {"search_admin_jobs", "read_screening_candidates", "record_screening_findings"}:
        field, kind = "setId", "screening_reference"
        value = data.get("setId") or data.get("screeningSetId") or arguments.get("setId")
    elif name == "query_admin_metrics":
        field, kind, value = "queryId", "analytics_reference", data.get("queryId")
    else:
        field, kind = "changeSetId", "change_set_reference"
        value = data.get("changeSetId") or data.get("id") or arguments.get("changeSetId")
    if not value or not str(value).isdigit():
        return None
    ref = {"schemaVersion": 1, "type": kind, "refId": str(value), field: str(value)}
    if kind == "change_set_reference":
        ref["status"] = data.get("status", "UNKNOWN")
        ref["requiresHumanConfirmation"] = data.get("status") == "PENDING_REVIEW"
    return ref


async def run_tool(
    client,
    context: AdminExecutionContext,
    name: str,
    raw_arguments: str,
    call_id: str,
    *,
    max_result_chars: int,
    model_version: str | None = None,
) -> AdminToolResult:
    if name not in TOOL_BINDINGS or name not in context.allowed_tools:
        return error_result("TOOL_FORBIDDEN", "当前工具未获授权")
    if len(raw_arguments) > 100_000:
        return error_result("INVALID_TOOL_ARGUMENTS", "工具参数过大")
    skill = TOOL_BINDINGS[name]
    model = skill.tool_models[name][0]
    try:
        arguments = model.model_validate_json(raw_arguments or "{}").model_dump(
            by_alias=True, exclude_none=True,
        )
    except (ValidationError, ValueError, TypeError):
        return error_result("INVALID_TOOL_ARGUMENTS", "工具参数格式无效或包含未允许字段")
    try:
        provenance = {**skill.provenance, "promptVersion": "1", "modelVersion": model_version or "unspecified"}
        data = await skill.handler(client, context, name, arguments, call_id, provenance)
    except AdminToolError as error:
        return error_result(error.code, error.message, error.retryable)
    reference = _reference(name, data, arguments)
    encoded = json.dumps({"untrustedData": data}, ensure_ascii=False, separators=(",", ":"))
    if len(encoded) > max_result_chars:
        if reference is None:
            return error_result("TOOL_RESULT_TOO_LARGE", "工具结果过大，请缩小查询范围")
        encoded = json.dumps({"untrustedData": reference, "truncated": True,
                              "notice": "结果已保存，请通过引用分页读取；不要声称已阅读全部内容"}, ensure_ascii=False)
    return AdminToolResult(
        encoded, True, reference,
        name == PROPOSAL_TOOL and isinstance(data, dict) and data.get("status") == "PENDING_REVIEW",
        len(arguments.get("findings", [])),
    )
