from app.admin_ai.skills.analytics.schema import QueryMetrics

TOOLS = {
    "query_admin_metrics": (
        QueryMetrics,
        "查询Java固定指标与维度的授权聚合，返回queryId、口径和数据时间；不执行SQL或导出明细。",
    ),
}


async def execute(client, context, tool_name, arguments, tool_call_id, provenance):
    if tool_name not in TOOLS:
        raise ValueError("tool does not belong to analytics skill")
    return await client.call(tool_name, arguments, context, tool_call_id, provenance)
