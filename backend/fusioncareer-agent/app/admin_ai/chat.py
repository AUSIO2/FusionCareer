"""Bounded, cancellable management conversation using fixed tool dispatch."""

import asyncio
import contextlib
import json
from collections.abc import AsyncIterator

from app.admin_ai.contracts import AdminChatRequest, AdminExecutionContext
from app.admin_ai.registry import PROPOSAL_TOOL, system_instructions, tool_schemas
from app.admin_ai.tools import error_result, run_tool


def encode_event(name: str, data: dict) -> str:
    # Same SSE wire encoding as the ordinary assistant, without importing its
    # router, personal tools, generic backend client or runtime modules.
    return f"event: {name}\ndata: {json.dumps(data, ensure_ascii=False, separators=(',', ':'))}\n\n"


def _context_full(messages: list[dict], config) -> bool:
    return len(json.dumps(messages, ensure_ascii=False, separators=(",", ":"))) > config.max_context_chars


def _context_limit_done(body):
    return encode_event("done", {"runId": body.runId, "messageId": body.assistantMessageId,
                                 "content": "结果达到本轮上下文上限，请通过结果卡查看；未评估项仍待处理。",
                                 "model": None, "finishReason": "context_limit", "usage": {}})


async def conversation_events(body, context, client, llm, config) -> AsyncIterator[str]:
    messages = [item.model_dump() for item in body.history]
    messages.append({"role": "user", "content": body.input})
    schemas = tool_schemas(context.allowed_tools)
    instructions = system_instructions()
    call_count, evaluated, proposal_created = 0, 0, False
    seen_calls: dict[str, tuple[str, str]] = {}
    for _ in range(config.max_tool_rounds):
        if _context_full(messages, config):
            yield _context_limit_done(body)
            return
        if not schemas or proposal_created or call_count >= config.max_tool_calls:
            break
        plan = await llm.plan_tools(messages, schemas, system_prompt=instructions, model=config.llm_model)
        calls = plan.get("toolCalls") or []
        if not calls:
            break
        if len(calls) > config.max_tool_calls - call_count:
            yield encode_event("error", {"runId": body.runId, "reason": "TOOL_LIMIT_EXCEEDED",
                                         "message": "本轮工具调用超过上限，请缩小任务范围", "retryable": False})
            return
        provider_calls = []
        for call in calls:
            function = call.get("function") or {}
            provider_calls.append({"id": str(call.get("id", "")), "type": "function", "function": {
                "name": str(function.get("name", "")), "arguments": str(function.get("arguments") or "{}"),
            }})
        messages.append({"role": "assistant", "content": plan.get("content") or "", "tool_calls": provider_calls})
        for call in provider_calls:
            call_count += 1
            call_id, function = call["id"], call["function"]
            name, arguments = function["name"], function["arguments"]
            yield encode_event("tool_status", {"runId": body.runId, "callId": call_id,
                                                "name": name, "status": "RUNNING"})
            identity = (name, arguments)
            if call_id in seen_calls and seen_calls[call_id] != identity:
                result = error_result("TOOL_CALL_CONFLICT", "同一调用标识对应不同参数")
            elif name == PROPOSAL_TOOL and proposal_created:
                result = error_result("PROPOSAL_LIMIT", "本轮已有待确认提案")
            elif name == "record_screening_findings" and _finding_count(arguments) + evaluated > 100:
                result = error_result("SCREENING_LIMIT", "本轮最多评估100个候选，其余仍为未评估")
            else:
                seen_calls[call_id] = identity
                try:
                    async with asyncio.timeout(config.tool_timeout_seconds):
                        result = await run_tool(client, context, name, arguments, call_id,
                                                max_result_chars=config.max_tool_result_chars,
                                                model_version=config.llm_model)
                except TimeoutError:
                    result = error_result("TOOL_TIMEOUT", "工具执行超时，先查询已有提案或结果后重试", True)
            evaluated += result.evaluated_count
            proposal_created = proposal_created or result.proposed
            messages.append({"role": "tool", "tool_call_id": call_id, "content": result.content})
            yield encode_event("tool_status", {"runId": body.runId, "callId": call_id,
                                                "name": name, "status": "COMPLETED" if result.succeeded else "FAILED"})
            if result.reference:
                yield encode_event(result.reference["type"], {"runId": body.runId, "callId": call_id,
                                                              **result.reference})
            yield encode_event("tool_result", {"runId": body.runId, "callId": call_id, "name": name,
                                                "succeeded": result.succeeded,
                                                "reference": result.reference, "evaluatedCount": evaluated})
            if result.terminal:
                yield encode_event("error", {"runId": body.runId, "reason": "CONTEXT_INVALID",
                                             "message": "管理授权已失效，本轮已停止", "retryable": False})
                return
    if _context_full(messages, config):
        yield _context_limit_done(body)
        return
    parts, sequence, chars = [], 0, 0
    async for event in llm.stream_chat(messages, system_prompt=instructions, model=config.llm_model):
        if event.get("type") == "delta":
            value = str(event.get("text") or "")
            if chars + len(value) > config.max_output_chars:
                yield encode_event("error", {"runId": body.runId, "reason": "OUTPUT_LIMIT_EXCEEDED",
                                             "message": "回答达到长度上限，请通过结果卡查看", "retryable": False})
                return
            chars += len(value)
            parts.append(value)
            sequence += 1
            yield encode_event("delta", {"runId": body.runId, "seq": sequence, "text": value})
        elif event.get("type") == "done":
            yield encode_event("done", {"runId": body.runId, "messageId": body.assistantMessageId,
                                        "content": "".join(parts), "model": event.get("model"),
                                        "finishReason": event.get("finishReason", "stop"),
                                        "usage": event.get("usage") or {}})
            return
    yield encode_event("error", {"runId": body.runId, "reason": "AI_STREAM_INCOMPLETE",
                                 "message": "模型响应中断，请查看已生成的结果卡", "retryable": True})


def _finding_count(arguments: str) -> int:
    try:
        payload = json.loads(arguments)
        findings = payload.get("findings", []) if isinstance(payload, dict) else []
        return len(findings) if isinstance(findings, list) else 0
    except (ValueError, TypeError):
        return 0


async def stream_events(body: AdminChatRequest, context: AdminExecutionContext, request, client, llm,
                        config, semaphore: asyncio.Semaphore) -> AsyncIterator[str]:
    yield encode_event("start", {"runId": body.runId, "requestId": body.requestId})
    acquired, pending, iterator = False, None, None
    try:
        await asyncio.wait_for(semaphore.acquire(), timeout=config.queue_timeout_seconds)
        acquired = True
        async with asyncio.timeout(config.run_timeout_seconds):
            iterator = conversation_events(body, context, client, llm, config).__aiter__()
            while True:
                if await request.is_disconnected():
                    return
                if pending is None:
                    pending = asyncio.create_task(anext(iterator))
                ready, _ = await asyncio.wait({pending}, timeout=5)
                if not ready:
                    yield encode_event("ping", {"runId": body.runId})
                    continue
                try:
                    value = pending.result()
                except StopAsyncIteration:
                    return
                pending = None
                yield value
    except TimeoutError:
        yield encode_event("error", {"runId": body.runId,
                                     "reason": "AI_RUN_TIMEOUT" if acquired else "AI_RATE_LIMITED",
                                     "message": "本轮处理超时" if acquired else "管理AI当前繁忙，请稍后重试",
                                     "retryable": True})
    except asyncio.CancelledError:
        raise
    except Exception:  # noqa: BLE001 - provider errors may contain credentials or source data
        yield encode_event("error", {"runId": body.runId, "reason": "AI_UPSTREAM_UNAVAILABLE",
                                     "message": "管理AI暂时不可用，请查看已有结果", "retryable": True})
    finally:
        if pending is not None:
            pending.cancel()
            with contextlib.suppress(asyncio.CancelledError, StopAsyncIteration, Exception):
                await pending
        if iterator is not None:
            with contextlib.suppress(asyncio.CancelledError, Exception):
                await iterator.aclose()
        if acquired:
            semaphore.release()
