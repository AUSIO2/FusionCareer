"""The screening package can only invoke its three Java domain tools."""

from app.admin_ai.skills.screening.schema import ReadCandidates, RecordFindings, SearchJobs

TOOLS = {
    "search_admin_jobs": (SearchJobs, "按明确条件固定授权岗位候选集，返回集合引用和规则检查。"),
    "read_screening_candidates": (ReadCandidates, "按page分页或明确itemIds读取冻结候选与证据，每页最多20项，不扩大范围。"),
    "record_screening_findings": (RecordFindings, "保存最多20个候选的筛选建议和可核验引用，不改岗位。"),
}


async def execute(client, context, tool_name, arguments, tool_call_id, provenance):
    if tool_name not in TOOLS:
        raise ValueError("tool does not belong to screening skill")
    return await client.call(tool_name, arguments, context, tool_call_id, provenance)
