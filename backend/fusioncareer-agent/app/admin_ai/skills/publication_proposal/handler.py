from app.admin_ai.skills.publication_proposal.schema import ProposePublication, ReadChange

TOOLS = {
    "propose_job_publication_change": (
        ProposePublication,
        "为当前管理员明确选定的1至100个岗位创建发布或下线待确认提案；不执行业务。",
    ),
    "read_admin_change": (ReadChange, "读取当前授权的变更单状态及确认卡引用，不批准或执行。"),
}


async def execute(client, context, tool_name, arguments, tool_call_id, provenance):
    if tool_name not in TOOLS:
        raise ValueError("tool does not belong to publication proposal skill")
    return await client.call(tool_name, arguments, context, tool_call_id, provenance)
