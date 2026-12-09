import asyncio
import json
import subprocess
import sys

import httpx
import pytest
from fastapi.testclient import TestClient
from pydantic import ValidationError

from app.admin_ai.chat import stream_events
from app.admin_ai.client import TOOL_NAMES, AdminToolClient, AdminToolError
from app.admin_ai.config import AdminAISettings
from app.admin_ai.contracts import AdminChatRequest, AdminExecutionContext
from app.admin_ai.main import create_app
from app.admin_ai.registry import SKILLS, TOOL_BINDINGS, tool_schemas
from app.admin_ai.tools import run_tool

TOKEN = "test-admin-service-token-32-characters"
CONTEXT = "signed-admin-context-private-value"


def config(**values):
    return AdminAISettings(enabled=True, propose_enabled=True, service_token=TOKEN, **values)


def body(**values):
    return {"runId": "run-1", "epoch": 1, "requestId": "request-1", "assistantMessageId": "102",
            "input": "筛选岗位并提交发布提案", "history": [], "toolScopes": list(TOOL_NAMES), **values}


def context():
    return AdminExecutionContext(CONTEXT, "run-1", "request-1", TOOL_NAMES)


class FakeBackend:
    def __init__(self):
        self.calls = []

    async def call(self, name, arguments, ctx, call_id, provenance):
        self.calls.append((name, arguments, ctx, call_id, provenance))
        if name == "search_admin_jobs":
            return {"setId": "1001", "totalMatched": 1, "jobs": [{"jobId": "2001", "version": "3"}]}
        if name == "propose_job_publication_change":
            return {"changeSetId": "3001", "status": "PENDING_REVIEW", "requiresHumanConfirmation": True}
        if name == "query_admin_metrics":
            return {"queryId": "4001", "totals": {"visible_jobs": 12}}
        return {"setId": "1001"}

    async def close(self):
        pass


class FakeLLM:
    def __init__(self, plans=None):
        self.plans = list(plans or [])
        self.seen = []

    async def plan_tools(self, messages, tools, **options):
        self.seen.append((messages.copy(), tools, options))
        return {"toolCalls": self.plans.pop(0) if self.plans else []}

    async def stream_chat(self, messages, **options):
        self.seen.append((messages.copy(), [], options))
        yield {"type": "delta", "text": "已创建待确认提案，请在管理界面确认。"}
        yield {"type": "done", "model": "mock-provider", "finishReason": "stop", "usage": {}}


def call(name, arguments, call_id="call-1"):
    return {"id": call_id, "function": {"name": name, "arguments": json.dumps(arguments)}}


def headers(**values):
    return {"X-Admin-AI-Service-Token": TOKEN, "X-Admin-Agent-Context": CONTEXT, **values}


def test_standalone_does_not_load_runtime_or_generic_credentials():
    script = """
import os,sys
os.environ['INTERNAL_SERVICE_TOKEN']='ordinary-secret-must-not-load'
import app.admin_ai.main
assert 'app.main' not in sys.modules
assert 'app.config' not in sys.modules
assert 'app.integrations.backend' not in sys.modules
assert 'app.core.registry' not in sys.modules
assert 'app.scheduler.service' not in sys.modules
assert 'app.engine' not in sys.modules
assert len(app.admin_ai.main.app.routes)==3
"""
    subprocess.run([sys.executable, "-c", script], check=True, capture_output=True, text=True)


def test_exact_six_tools_and_source_controlled_skill_metadata():
    assert set(TOOL_BINDINGS) == TOOL_NAMES
    assert {skill.skill_id for skill in SKILLS} == {"screening", "publication_proposal", "analytics"}
    assert all(len(skill.provenance["instructionHash"]) == 64 for skill in SKILLS)
    for schema in tool_schemas(TOOL_NAMES):
        assert schema["function"]["parameters"]["additionalProperties"] is False
        fields = schema["function"]["parameters"]["properties"]
        assert not {"operatorId", "token", "context", "sql", "url", "role", "scope"}.intersection(fields)


def test_capabilities_are_static_and_selected_skill_only_reduces_tools():
    backend = FakeBackend()
    llm = FakeLLM([[call("query_admin_metrics", {"metrics": ["visible_jobs"]})]])
    with TestClient(create_app(config(), tool_client=backend, llm_client=llm)) as client:
        response = client.get("/api/internal/admin-chat/capabilities", headers=headers())
        assert {item["skillId"] for item in response.json()["skills"]} == {
            "screening", "publication_proposal", "analytics",
        }
        result = client.post("/api/internal/admin-chat/stream", json=body(skillId="screening"), headers=headers())
    assert backend.calls == []
    assert '"succeeded":false' in result.text
    assert {item["function"]["name"] for item in llm.seen[0][1]} == {
        "search_admin_jobs", "read_screening_candidates", "record_screening_findings",
    }


@pytest.mark.asyncio
async def test_read_candidate_pagination_and_float_score_contract():
    backend = FakeBackend()
    result = await run_tool(backend, context(), "read_screening_candidates", '{"setId":"1001","page":5}',
                            "call-1", max_result_chars=32000)
    assert result.succeeded and backend.calls[-1][1]["page"] == 5
    result = await run_tool(backend, context(), "record_screening_findings", json.dumps({
        "setId": "1001", "findings": [{"jobId": "1", "resourceVersion": "0", "verdict": "NEEDS_REVIEW",
                                       "score": 55.5, "reason": "需核实", "evidence": []}],
    }), "call-2", max_result_chars=32000)
    assert result.succeeded and backend.calls[-1][1]["findings"][0]["score"] == 55.5


def test_stream_enforces_service_identity_and_input_contract():
    app = create_app(config(), tool_client=FakeBackend(), llm_client=FakeLLM())
    with TestClient(app) as client:
        assert client.post("/api/internal/admin-chat/stream", json=body()).status_code == 403
        assert client.post("/api/internal/admin-chat/stream", json=body(operatorId="1"), headers=headers()).status_code == 422
        assert client.post("/api/internal/admin-chat/stream", json=body(history=[{"role": "system", "content": "x"}]),
                           headers=headers()).status_code == 422
        assert client.post("/api/run", json={}).status_code == 404
        assert client.put("/api/admin/skills/arbitrary", json={}).status_code == 404
        assert client.post("/api/internal/admin-chat/stream", json=body(),
                           headers=headers(**{"X-Admin-AI-Service-Token": "wrong"})).status_code == 403


def test_realistic_search_and_proposal_stream_has_typed_refs_and_no_authority_in_model_context():
    backend = FakeBackend()
    llm = FakeLLM([
        [call("search_admin_jobs", {"filters": {"status": "OFFLINE"}})],
        [call("propose_job_publication_change", {"command": "PUBLISH", "screeningSetId": "1001",
                                                "items": [{"jobId": "2001", "expectedVersion": "3"}],
                                                "reason": "管理员明确选择并提交"}, "call-2")],
    ])
    with TestClient(create_app(config(), tool_client=backend, llm_client=llm)) as client:
        response = client.post("/api/internal/admin-chat/stream", json=body(), headers=headers())
    assert response.status_code == 200
    assert "event: screening_reference" in response.text
    assert "event: change_set_reference" in response.text
    assert '"status":"PENDING_REVIEW"' in response.text
    assert "event: done" in response.text
    assert len(backend.calls) == 2
    assert backend.calls[0][2].agent_context == CONTEXT
    assert TOKEN not in response.text and CONTEXT not in response.text
    assert TOKEN not in repr(llm.seen) and CONTEXT not in repr(llm.seen)
    assert backend.calls[1][-1]["skillId"] == "publication_proposal"


def test_proposal_switch_and_per_run_scope_are_enforced_even_if_model_calls_forbidden_tool():
    backend = FakeBackend()
    llm = FakeLLM([[call("propose_job_publication_change", {"command": "PUBLISH", "items": [
        {"jobId": "1", "expectedVersion": "0"}], "reason": "x"})]])
    cfg = config()
    cfg.propose_enabled = False
    with TestClient(create_app(cfg, tool_client=backend, llm_client=llm)) as client:
        response = client.post("/api/internal/admin-chat/stream", json=body(), headers=headers())
    assert not backend.calls
    assert '"succeeded":false' in response.text
    assert all(t["function"]["name"] != "propose_job_publication_change" for t in llm.seen[0][1])


@pytest.mark.asyncio
@pytest.mark.parametrize("name,args", [
    ("approve", {"changeSetId": "1"}),
    ("search_admin_jobs", {"filters": {}, "operatorId": "1"}),
    ("search_admin_jobs", {"filters": {"sql": "select *"}}),
    ("propose_job_publication_change", {"command": "PUBLISH", "items": [
        {"jobId": "1", "expectedVersion": "0"}, {"jobId": "1", "expectedVersion": "0"}], "reason": "x"}),
])
async def test_invalid_or_arbitrary_tools_never_call_backend(name, args):
    backend = FakeBackend()
    result = await run_tool(backend, context(), name, json.dumps(args), "call-1", max_result_chars=32000)
    assert not result.succeeded and not backend.calls


@pytest.mark.asyncio
async def test_proposal_limit_is_enforced_inside_a_parallel_model_tool_batch():
    proposal = {"command": "PUBLISH", "items": [{"jobId": "1", "expectedVersion": "0"}], "reason": "x"}
    backend = FakeBackend()
    llm = FakeLLM([[call("propose_job_publication_change", proposal),
                    call("propose_job_publication_change", proposal, "call-2")]])

    class Connected:
        async def is_disconnected(self):
            return False

    events = [event async for event in stream_events(AdminChatRequest.model_validate(body()), context(),
                                                     Connected(), backend, llm, config(), asyncio.Semaphore(1))]
    assert len(backend.calls) == 1
    assert '"succeeded":false' in "".join(events)


@pytest.mark.asyncio
async def test_cancelled_stream_cancels_provider_and_releases_slot():
    cancelled = asyncio.Event()

    class SlowLLM(FakeLLM):
        async def plan_tools(self, *args, **kwargs):
            try:
                await asyncio.sleep(30)
            finally:
                cancelled.set()

    class Connected:
        async def is_disconnected(self):
            return False

    semaphore = asyncio.Semaphore(1)
    iterator = stream_events(AdminChatRequest.model_validate(body()), context(), Connected(),
                             FakeBackend(), SlowLLM(), config(), semaphore)
    assert "event: start" in await anext(iterator)
    task = asyncio.create_task(anext(iterator))
    await asyncio.sleep(0.02)
    task.cancel()
    with pytest.raises(asyncio.CancelledError):
        await task
    assert cancelled.is_set()
    assert semaphore._value == 1


@pytest.mark.asyncio
async def test_provider_error_is_safe_and_run_timeout_is_bounded():
    class SlowLLM(FakeLLM):
        async def plan_tools(self, *args, **kwargs):
            await asyncio.sleep(30)

    class Connected:
        async def is_disconnected(self):
            return False

    events = [event async for event in stream_events(AdminChatRequest.model_validate(body()), context(),
                                                     Connected(), FakeBackend(), SlowLLM(),
                                                     config(run_timeout_seconds=0.02), asyncio.Semaphore(1))]
    assert "AI_RUN_TIMEOUT" in "".join(events)


def test_revoked_context_stops_the_run_before_more_tools_or_final_model_output():
    class RevokedBackend(FakeBackend):
        async def call(self, *args, **kwargs):
            raise AdminToolError("CONTEXT_INVALID", "管理授权已失效")

    class NoFinalLLM(FakeLLM):
        async def stream_chat(self, *args, **kwargs):
            raise AssertionError("do not send cached data back to the model after revocation")
            yield

    llm = NoFinalLLM([[call("search_admin_jobs", {"filters": {}})]])
    with TestClient(create_app(config(), tool_client=RevokedBackend(), llm_client=llm)) as client:
        response = client.post("/api/internal/admin-chat/stream", json=body(), headers=headers())
    assert "CONTEXT_INVALID" in response.text
    assert "event: done" not in response.text and "event: delta" not in response.text


def test_tool_context_budget_stops_further_provider_calls_without_claiming_full_coverage():
    class LargeBackend(FakeBackend):
        async def call(self, *args, **kwargs):
            return {"setId": "1001", "items": [{"jobDesc": "x" * 5000}]}

    llm = FakeLLM([[call("search_admin_jobs", {"filters": {}})]])
    with TestClient(create_app(config(max_context_chars=4000), tool_client=LargeBackend(), llm_client=llm)) as client:
        response = client.post("/api/internal/admin-chat/stream", json=body(), headers=headers())
    assert "context_limit" in response.text
    assert "未评估项仍待处理" in response.text
    assert len(llm.seen) == 1


@pytest.mark.asyncio
async def test_capability_client_only_uses_fixed_path_headers_and_provenance():
    requests = []

    async def respond(request):
        requests.append(request)
        return httpx.Response(200, json={"code": 200, "data": {"setId": "1"}})

    client = AdminToolClient(config(), transport=httpx.MockTransport(respond))
    provenance = SKILLS[0].provenance
    result = await client.call("search_admin_jobs", {"filters": {}}, context(), "call-1", provenance)
    assert result["setId"] == "1"
    request = requests[0]
    assert request.url.path == "/internal/admin-ai/tools/search_admin_jobs"
    assert request.headers["X-Admin-Agent-Context"] == CONTEXT
    assert request.headers["X-Admin-AI-Service-Token"] == TOKEN
    assert "X-Internal-Token" not in request.headers
    assert json.loads(request.content) == {"filters": {}}
    assert CONTEXT not in request.content.decode()
    with pytest.raises(AdminToolError):
        await client.call("../../user/1", {}, context(), "call-2", provenance)
    assert len(requests) == 1
    await client.close()


def test_enabled_without_dedicated_secret_rejected_and_disabled_entry_fails_closed():
    with pytest.raises(ValidationError):
        AdminAISettings(enabled=True, service_token="short")
    with TestClient(create_app(AdminAISettings(), tool_client=FakeBackend(), llm_client=FakeLLM())) as client:
        assert client.post("/api/internal/admin-chat/stream", json=body(), headers=headers()).status_code == 503
