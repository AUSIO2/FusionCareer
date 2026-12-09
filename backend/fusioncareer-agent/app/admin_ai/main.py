"""Run separately: uvicorn app.admin_ai.main:app --host 127.0.0.1 --port 8901."""

import asyncio
import secrets
from contextlib import asynccontextmanager

from fastapi import Depends, FastAPI, Header, HTTPException, Request
from fastapi.responses import StreamingResponse

from app.admin_ai.chat import stream_events
from app.admin_ai.client import AdminToolClient
from app.admin_ai.config import AdminAISettings
from app.admin_ai.contracts import AdminChatRequest, AdminExecutionContext
from app.admin_ai.registry import PROPOSAL_TOOL, SKILLS, TOOL_BINDINGS, tool_schemas
from app.integrations.llm import LLMClient


def create_app(config: AdminAISettings | None = None, *, tool_client=None, llm_client=None) -> FastAPI:
    config = config or AdminAISettings()

    @asynccontextmanager
    async def lifespan(instance):
        instance.state.admin_config = config
        instance.state.admin_tool_client = tool_client or AdminToolClient(config)
        instance.state.admin_llm_client = llm_client or LLMClient(config=config)
        instance.state.admin_semaphore = asyncio.Semaphore(config.max_concurrency)
        try:
            yield
        finally:
            close = getattr(instance.state.admin_tool_client, "close", None)
            if close:
                await close()
            provider = getattr(instance.state.admin_llm_client, "_client", None)
            if provider is not None:
                await provider.close()

    instance = FastAPI(title="FusionCareer Admin AI", lifespan=lifespan,
                       docs_url=None, redoc_url=None, openapi_url=None)

    async def authenticate(token: str | None = Header(default=None, alias="X-Admin-AI-Service-Token")):
        if not config.enabled or not config.inbound_token:
            raise HTTPException(503, "admin AI is disabled or not configured")
        if not token or not secrets.compare_digest(token, config.inbound_token):
            raise HTTPException(403, "invalid admin AI service token")

    @instance.get("/api/health")
    async def health():
        return {"status": "ok", "role": "admin-ai", "enabled": config.enabled}

    @instance.get("/api/internal/admin-chat/capabilities", dependencies=[Depends(authenticate)])
    async def capabilities():
        return {"schemaVersion": 1, "skills": [
            {**skill.provenance, "allowedTools": list(skill.tool_models)} for skill in SKILLS
        ], "tools": tool_schemas(frozenset(TOOL_BINDINGS).difference(
            set() if config.propose_enabled else {PROPOSAL_TOOL})),
            "limits": {"maxCandidates": 500, "maxEvaluatedPerRun": 100, "maxPublicationItems": 100,
                       "maxToolCalls": config.max_tool_calls}}

    @instance.post("/api/internal/admin-chat/stream", dependencies=[Depends(authenticate)])
    async def stream(body: AdminChatRequest, request: Request,
                     signed_context: str = Header(alias="X-Admin-Agent-Context", min_length=16, max_length=4096)):
        allowed = frozenset(body.toolScopes).intersection(TOOL_BINDINGS)
        if body.skillId:
            skill = next(item for item in SKILLS if item.skill_id == body.skillId)
            allowed = allowed.intersection(skill.tool_models)
        if not config.propose_enabled:
            allowed = allowed.difference({PROPOSAL_TOOL})
        context = AdminExecutionContext(signed_context, body.runId, body.requestId, allowed)
        return StreamingResponse(stream_events(body, context, request, instance.state.admin_tool_client,
                                               instance.state.admin_llm_client, config,
                                               instance.state.admin_semaphore),
                                 media_type="text/event-stream",
                                 headers={"Cache-Control": "no-store", "X-Accel-Buffering": "no"})

    return instance


app = create_app()
