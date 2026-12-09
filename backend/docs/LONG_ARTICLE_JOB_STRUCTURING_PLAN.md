# 长招聘文章拆分与模型调用治理实施计划

## 1. 背景与目标

线上 2026-10-03 至 2026-10-09 的岗位抽取审计显示：

- `deepseek-v4-flash` 共调用 3,470 次，消耗 44,472,787 tokens。
- 3,218 次响应无法解析为完整 JSON，占 92.7%。
- 3,129 次响应达到 8,192 completion tokens，占 90.2%。
- 2,249 次属于完全相同输入的额外重复调用。
- 同一篇文章最多调用 242 次。

直接原因是当前生产 `job_structure` 工作流仍调用 vendored upstream 的单次全文抽取：正文最多截取 28,000 字，并要求一次返回全部岗位。响应达到输出上限后 JSON 被截断；失败文章继续留在待处理队列，随后在同一轮或次日被再次处理。

本项目已有 `app.algorithms.job_structuring.service.structureJobs()`，它会先生成岗位目录，再按每 8 个岗位抽取详情，但生产工作流没有使用该实现，而且该实现仍有三个缺口：全文超过 28,000 字时会被静默截断；详情批次重复发送整篇正文；业务层拿不到 `finish_reason`，无法识别输出截断。

本次改造目标：

1. 长文章不因固定字符截断而漏掉后半部分岗位。
2. 单次详情响应保持在安全输出预算内，截断时缩小批次而不是重复相同请求。
3. 目录中的每个岗位都有稳定 ID，可验证是否完整抽取。
4. 单篇文章失败不会在同一轮无限重试，也不会每天无限消耗。
5. 管理员粘贴、内部 API、官网爬虫和公众号爬虫共用同一套结构化实现。
6. 可以通过环境开关回退到旧工作流，且不破坏现有 SQLite 数据。

## 2. 目标调用链

```mermaid
flowchart TD
    A[文章 Markdown] --> B[过滤与预筛]
    B --> C{短文章且非汇总文?}
    C -->|是| D[单批详情抽取]
    C -->|否| E[Markdown 语义分块]
    E --> F[逐块识别岗位目录]
    F --> G[合并目录并生成 targetId]
    G --> H[按岗位数和上下文预算组批]
    H --> I[抽取目标岗位详情]
    I --> J{finishReason=length?}
    J -->|是| K[批次减半或缩小正文块]
    K --> I
    J -->|否| L[按 targetId 校验覆盖]
    D --> L
    L --> M[字段规范化与岗位去重]
    M --> N[写入 Java 草稿]
    N --> O[文章标记完成]
```

## 3. 核心设计

### 3.1 语义分块

先对 Markdown 做确定性切分，再调用模型。切分优先级为：

1. 一级至四级 Markdown 标题。
2. 表格整体或完整表格行组。
3. 编号段落，例如“1. 岗位名称”“一、招聘岗位”。
4. 普通段落窗口作为兜底。

默认每块最多 8,000 个字符，目标大小 6,000 个字符，相邻兜底窗口重叠 400 个字符。标题、表头和完整段落不能从中间切开；单个超长段落才允许按句子边界切分。

每个块包含：

```python
@dataclass(frozen=True)
class ArticleBlock:
    blockId: str
    headingPath: tuple[str, ...]
    text: str
    startOffset: int
    endOffset: int
```

`blockId` 由文章内容哈希和块序号生成，在同一版本正文上保持稳定。

文章通用信息单独收集，包括标题、来源 URL、单位介绍、投递截止日、投递邮箱、网申入口和联系人。详情抽取时将通用信息与相关块一起发送，避免切块后丢失全局字段。

### 3.2 两阶段抽取

长文章和汇总文先执行目录识别。每个语义块分别返回：

```json
{
  "jobs": [
    {
      "companyName": "示例公司",
      "positionName": "产品经理",
      "evidenceBlockIds": ["block-003"]
    }
  ]
}
```

服务端规范化公司名和岗位名，以 `companyName + positionName` 合并重复目录项，并合并其证据块。服务端生成稳定的 `targetId`，不依赖模型生成 ID。

详情抽取按以下双重预算组批：

- 每批最多 4 个岗位。
- 相关正文与通用信息合计最多 12,000 个字符。

详情响应中的每个岗位必须带回 `targetId`。批次完成后检查：未知 ID、重复 ID、缺失 ID、目录岗位与返回岗位名称不一致。缺失岗位只重试对应目标和对应正文块。

### 3.3 截断处理

底层 LLM 调用需要同时返回内容、`finish_reason` 和 usage。处理规则：

1. `finish_reason == "length"` 时抛出 `LLMOutputTruncatedError`，不使用相同请求直接重试。
2. 多岗位批次截断时按目标数减半，递归执行两个子批次。
3. 单岗位、多正文块仍截断时按正文块减半，并在最后合并同一岗位的字段。
4. 单岗位、单块仍截断时记录可诊断错误，文章进入有限重试队列。
5. 普通网络超时仍可按现有 SDK 策略重试一次；JSON 解析失败不再固定重复三次相同请求，由结构化服务决定缩批或失败。

提高最大输出 tokens 仅作为余量，不作为主要解决方式。详情调用建议保留 8,192 上限；目录调用使用 2,048 上限。

### 3.4 短文章快速路径

正文不超过 6,000 字、不是汇总文且结构化标题数量较少时，保留一次详情调用，减少正常文章的额外成本。该调用同样检查 `finish_reason`；发生截断后自动进入语义分块路径。

### 3.5 队列与重试

每次 drain 开始时原子认领固定的一批文章。该批处理失败的文章不能在本轮重新进入查询结果。

文章状态使用：

- `PENDING`：等待处理。
- `PROCESSING`：已被某次 drain 认领。
- `COMPLETED`：结构化并写入成功。
- `SKIPPED`：预筛或业务规则跳过。
- `RETRY_WAIT`：失败，等待退避后重试。
- `QUARANTINED`：达到最大次数，等待人工处理。

默认最多尝试 3 次，退避时间为 1 小时、6 小时、24 小时。进程异常退出后，超过 2 小时的 `PROCESSING` 认领可被回收。

## 4. 文件和函数改动

### 4.1 新增 `fusioncareer-agent/app/algorithms/job_structuring/models.py`

新增数据模型：

- `ArticleBlock`：语义块及原文位置。
- `ArticleContext`：标题、来源和公共投递信息。
- `JobTarget`：`targetId`、公司、岗位、证据块 ID。
- `DetailBatch`：目标列表、相关块、估算字符数。
- `JobStructureTrace`：文章级调用数、tokens、块数、目标数和缩批次数。

模型只保存调度和诊断所需数据，不在数据库重复保存完整招聘正文。

### 4.2 新增 `fusioncareer-agent/app/algorithms/job_structuring/chunking.py`

实现：

- `splitArticleBlocks(readText, maxChars, overlapChars) -> list[ArticleBlock]`：总入口。
- `splitMarkdownSections(readText) -> list[ArticleBlock]`：按标题和表格边界初步切分。
- `splitOversizedBlock(readBlock, maxChars, overlapChars) -> list[ArticleBlock]`：按段落、句子兜底切分。
- `mergeSmallBlocks(readBlocks, targetChars, maxChars) -> list[ArticleBlock]`：合并过小相邻块。
- `extractArticleContext(readText, sourceUrl) -> ArticleContext`：提取全局投递信息。
- `selectEvidenceBlocks(readTargets, readBlockMap, maxChars) -> list[ArticleBlock]`：选择目标对应块并控制上下文预算。
- `isLongOrCompilationArticle(readText) -> bool`：选择快速路径或分块路径。

分块函数保持纯函数，不调用模型，便于使用真实文章 fixture 做确定性测试。

### 4.3 修改 `fusioncareer-agent/app/algorithms/job_structuring/prompt.py`

调整和新增：

- `JOB_INDEX_PROMPT`：输入必须携带 `blockId`，输出必须返回 `evidenceBlockIds`。
- `JOB_DETAIL_PROMPT`：替代当前通用详情提示词，要求每条岗位返回 `targetId`。
- `JOB_SINGLE_PROMPT`：短文章快速路径提示词。
- `buildIndexUserMessage(readBlock, readContext) -> str`。
- `buildDetailSystemPrompt(readTargets) -> str`。
- `buildDetailUserMessage(readBatch, readContext) -> str`。

提示词中明确限制只抽取 `TARGET_JOBS_JSON` 中的岗位，并要求通用字段复制到每个岗位。

### 4.4 修改 `fusioncareer-agent/app/integrations/llm.py`

新增：

- `LLMCompletion`：文本、模型、finish reason 和 token usage；放在集成层以避免结构化包与 LLM 客户端循环导入。
- `LLMOutputTruncatedError`：携带模型、finish reason 和 usage。
- `LLMInvalidJsonError`：携带响应摘要，不保存 API key。
- `chat_with_meta(...) -> LLMCompletion`：返回内容与响应元数据。
- `chat_json_with_meta(...) -> tuple[dict, LLMCompletion]`：解析 JSON 并保留元数据。

调整：

- `chat()` 保持原签名，内部调用 `chat_with_meta()` 后只返回文本，避免破坏现有调用方。
- `chat_json()` 保持兼容，但使用新方法；普通调用最多保留现有兼容重试，岗位结构化服务直接使用 `chat_json_with_meta()` 并自行控制缩批。
- 日志增加 `finish_reason`、prompt/completion tokens、调用用途 `operation`，不记录凭据。

### 4.5 重写 `fusioncareer-agent/app/algorithms/job_structuring/service.py`

保留公共入口：

```python
async def structureJobs(
    readText: str,
    readSourceUrl: str = "",
    readSourceType: str = "PLATFORM",
    readClient: LLMClient | None = None,
) -> dict[str, Any]
```

内部拆分为：

- `structureShortArticle(...)`：短文章单批路径。
- `structureLongArticle(...)`：长文章完整编排。
- `indexArticleBlocks(...) -> list[JobTarget]`：并发识别各块目录，并发上限默认 3。
- `mergeJobTargets(...) -> list[JobTarget]`：按规范化公司和岗位名去重，合并证据块。
- `buildDetailBatches(...) -> list[DetailBatch]`：同时控制岗位数和上下文字符数。
- `extractDetailBatch(...) -> list[dict]`：调用详情模型并检查 target ID。
- `extractDetailBatchAdaptive(...)`：遇到截断时减半批次或正文块。
- `validateTargetCoverage(...) -> list[str]`：生成缺失、重复和未知 target 的 warnings。
- `mergePartialJobDetails(...)`：单岗位多块抽取时按非空字段合并，冲突字段写入 warning。
- `finalizeJobs(...)`：调用现有 `normalizeJob()` 和 `deduplicateJobs()`。

删除 `readText[:28000]` 静默截断。完整原文必须通过分块覆盖；配置最大文章长度只用于拒绝异常文件，并返回明确错误。

### 4.6 新增 `fusioncareer-agent/app/skills/business/job_structure.py`

新增 `NativeJobStructureSkill`：

- `define()` 注册名称 `native_job_structure`，输入 `request: json_obj`，输出 `result: json_obj`。
- `execute(inputs)` 使用 `JobStructureBody.model_validate()` 校验输入；`JOB_STRUCTURE_MODE=chunked` 时调用 `structureJobs()`，直接返回 Java 所需的规范化 `{jobs, warnings}`。
- `executeLegacy(readBody)`：`JOB_STRUCTURE_MODE=legacy` 时调用现有 `run_algorithm("job_structure", ...)`，再调用 `normalizeLegacyPositions()` 转换为相同的 `{jobs, warnings}` 合同。该分支仅供紧急回滚。
- `normalizeLegacyPositions(readResult, readBody)`：复用 `normalizeJob()` 和 `deduplicateJobs()`；将当前 `NormalizeJobResultSkill.execute()` 中的转换逻辑提取到这里或 `normalize.py`，避免维护两份规则。
- retry policy 不对 JSON 错误或截断做工作流级相同请求重试；网络连接错误最多重试一次。

这样 HTTP API 和爬虫仍通过统一工作流入口调用，同时不再进入 vendored 单次全文抽取。

### 4.7 修改 `fusioncareer-agent/app/presets/workflows/job_structure.json`

将当前：

```text
upstream_algorithm → normalize_job_result
```

替换为：

```text
input → native_job_structure
```

结果节点仍命名为 `result`，输出槽仍为 `result`，保持 `run_algorithm_workflow()` 和内部 API 合同不变。

部署时必须同步更新持久卷中的 `/data/agent/runtime/workflows/job_structure.json`。`seed_runtime_if_empty()` 不会覆盖已有 runtime 工作流，仅修改 preset 不会让生产立即生效。

vendored `fusioncareer_algorithm/job_structuring/engine.py` 暂不删除，供其他算法操作和紧急回退使用；新结构化路径不再调用其 `process_new_markdown()`。

### 4.8 修改 `fusioncareer-agent/app/skills/business/crawlers/store.py`

`createSchema()` 为 `articles` 兼容新增：

```sql
structure_status TEXT NOT NULL DEFAULT 'PENDING',
structure_attempts INTEGER NOT NULL DEFAULT 0,
structure_next_retry_at TEXT NOT NULL DEFAULT '',
structure_last_attempt_at TEXT NOT NULL DEFAULT '',
structure_last_error TEXT NOT NULL DEFAULT '',
structure_claim_id TEXT NOT NULL DEFAULT '',
structure_claimed_at TEXT NOT NULL DEFAULT ''
```

迁移回填：`structured = 1` 的旧记录映射到 `COMPLETED`；其余映射到 `PENDING`。迁移继续采用当前幂等 `PRAGMA table_info + ALTER TABLE` 模式。

新增或替换方法：

- `claimPendingArticles(readLimit, claimId, now) -> list[dict]`：在 `BEGIN IMMEDIATE` 中认领固定快照。
- `reclaimExpiredArticles(now, leaseSeconds) -> int`：回收超时的 `PROCESSING`。
- `markStructureCompleted(readUrl)`。
- `markStructureSkipped(readUrl, reason)`。
- `markStructureFailed(readUrl, error, retryAt, maxAttempts)`：增加次数并转为 `RETRY_WAIT` 或 `QUARANTINED`。
- `requeueQuarantined(readUrls=None) -> int`：管理员显式重新入队。
- `readStructureCounts() -> dict[str, int]`：按状态统计。

现有 `markStructured()`、`markPrefiltered()` 在过渡期调用新方法并同步维护 `structured` 字段。`deferArticle()` 不再作为结构化失败处理入口。

### 4.9 修改 `fusioncareer-agent/app/skills/business/crawlers/structure_articles.py`

调整：

- `structureArticles()` 改用 `claimPendingArticles()` 获取固定快照。
- 为每轮生成 `claimId`，失败文章进入 `RETRY_WAIT`，不能在当前 drain 中重新出现。
- `createArticle()` 根据异常类型生成可诊断的 `last_error`；余额不足仍立即停止整批。
- 成功写入 Java 后调用 `markStructureCompleted()`。
- 预筛跳过调用 `markStructureSkipped()`。
- 返回值增加 `retryCount` 和 `quarantinedCount`。
- `drainPendingArticles()` 只消费本轮可认领文章；当本轮没有可认领文章时正常结束。
- 并发数从硬编码信号量改为配置值，默认 3，减少长文分块后同时在飞请求数量。

保留 `_algorithm_workflow` 入口；更新后的 `job_structure` workflow 会转到 `NativeJobStructureSkill`。这样管理员运行和定时任务使用相同逻辑。

### 4.10 修改 `fusioncareer-agent/app/config.py`

新增配置及校验：

```text
JOB_STRUCTURE_MODE=chunked
JOB_STRUCTURE_SHORT_ARTICLE_CHARS=6000
JOB_STRUCTURE_BLOCK_MAX_CHARS=8000
JOB_STRUCTURE_BLOCK_OVERLAP_CHARS=400
JOB_STRUCTURE_DETAIL_BATCH_JOBS=4
JOB_STRUCTURE_DETAIL_CONTEXT_CHARS=12000
JOB_STRUCTURE_INDEX_CONCURRENCY=3
JOB_STRUCTURE_ARTICLE_CONCURRENCY=3
JOB_STRUCTURE_MAX_ATTEMPTS=3
JOB_STRUCTURE_CLAIM_LEASE_SECONDS=7200
```

`JOB_STRUCTURE_MODE=legacy` 作为发布回滚开关，临时恢复旧 upstream workflow；`chunked` 为目标生产值。

同步修改：

- `fusioncareer-agent/.env.example`
- `deploy/env.agent.example`
- `deploy/docker-compose.agent.yml`

### 4.11 修改 `fusioncareer-agent/app/api/routers/admin.py`

扩展现有结构化管理接口：

- `GET /api/admin/wechat/structure-pending` 返回各状态数量、最早待处理时间和最近错误摘要。
- `POST /api/admin/wechat/structure-pending` 继续触发 drain。
- 新增 `POST /api/admin/wechat/structure-requeue`，请求体可指定 URL 列表；空列表是否代表全部必须显式字段控制，避免误操作。

新增 Pydantic 请求体 `StructureRequeueBody`：

```python
class StructureRequeueBody(BaseModel):
    urls: list[str] = Field(default_factory=list, max_length=500)
    allQuarantined: bool = False
```

### 4.12 修改 `fusioncareer-agent/app/main.py`

- 保留 `structure_with_workflow()` 和 `set_algorithm_workflow()`。
- 启动时记录当前 `JOB_STRUCTURE_MODE`、批次大小和重试阈值，不记录密钥。
- shutdown 行为不变。

### 4.13 运维文档

修改 `docs/ALGORITHM_RUNBOOK.md`：

- 增加结构化状态查询、隔离文章重入队和调用量排查命令。
- 说明 runtime workflow 必须同步更新。
- 记录灰度开关和回滚步骤。

## 5. 测试计划

### 5.1 新增 `fusioncareer-agent/tests/algorithms/test_job_chunking.py`

覆盖：

- Markdown 标题切块保持标题路径。
- 表格行不从中间截断。
- 超长无标题文本按段落和句子拆分。
- 相邻兜底块具有预期重叠。
- 所有原文非重叠区域均被覆盖，没有静默丢失 28,000 字后的内容。
- 通用投递信息可注入每个详情批次。

### 5.2 修改 `fusioncareer-agent/tests/algorithms/test_job_structuring.py`

增加：

- 多块目录识别和相同岗位跨块去重。
- 17 个岗位按每批最多 4 个拆分。
- 上下文字符预算触发进一步拆批。
- `finish_reason=length` 时批次按 4 → 2 → 1 缩小。
- 单岗位多块截断时缩小正文范围。
- target ID 缺失、重复、未知的覆盖校验。
- 目录完整但某一岗位失败时只重试该岗位。
- 短文章仍只发起一次详情调用。
- 超过 28,000 字的尾部岗位可以被抽取。

### 5.3 修改 `fusioncareer-agent/tests/integrations/test_llm.py`

覆盖：

- `chat_with_meta()` 返回 finish reason 和 usage。
- `chat_json_with_meta()` 正确解析 JSON。
- `finish_reason=length` 抛出专用异常。
- 截断响应不会以相同请求自动重试三次。
- 原有 `chat()` 和 `chat_json()` 调用合同保持兼容。

### 5.4 新增 `fusioncareer-agent/tests/skills/crawlers/test_structure_store.py`

覆盖：

- 旧数据库字段幂等迁移和状态回填。
- 两个 claim 不能认领同一文章。
- 本轮失败文章不会再次被当前 claim 获取。
- 退避时间未到不能认领。
- 第三次失败转为 `QUARANTINED`。
- 超时 `PROCESSING` 可以安全回收。
- 管理员只重新入队明确指定的文章。

### 5.5 修改 `fusioncareer-agent/tests/skills/crawlers/test_structure_articles.py`

覆盖：

- 固定快照 drain。
- 成功、跳过、重试等待和隔离计数。
- Java 写入失败不会将文章标记完成。
- 余额不足取消其他任务并保留可重试状态。
- 同一文章在单次 drain 中最多处理一次。

### 5.6 工作流与 API 测试

修改：

- `fusioncareer-agent/tests/integration/test_upstream_workflows.py`：`job_structure` preset 使用 `native_job_structure`。
- `fusioncareer-agent/tests/api/test_internal_job_api.py`：内部 API 合同保持 `{jobs, warnings}`。
- 管理员 API 测试：状态统计、显式重入队和非法 URL。

使用线上失败文章脱敏后建立至少四个 fixture：多企业汇总文、高校大量岗位文、超长表格文、无标题长文本。测试只保存公开招聘正文，不保存生产用户数据或密钥。

## 6. 实施顺序

### 阶段 A：底层元数据与纯函数

1. 实现 `models.py` 和 `chunking.py`。
2. 为 `LLMClient` 增加元数据响应和截断异常。
3. 完成分块与 LLM 集成测试。

验收：不改生产调用链，现有测试全部通过，新分块测试覆盖所有边界。

### 阶段 B：原生结构化服务

1. 更新提示词。
2. 重写 `structureJobs()` 的长文路径。
3. 新增 `NativeJobStructureSkill`。
4. 更新 preset workflow 和工作流测试。

验收：使用脱敏长文回放时 JSON 解析成功率至少 99%，目录 target 覆盖率 100%，没有响应达到输出上限。

### 阶段 C：队列治理

1. 增加 SQLite 兼容字段和原子 claim。
2. 更新结构化 drain 和管理接口。
3. 完成迁移、并发认领、退避和隔离测试。

验收：构造持续失败模型时，每篇文章单轮只调用一次，达到阈值后不再自动调用。

### 阶段 D：灰度发布

1. 备份 `/data/wechat/wechat.db` 和 runtime workflow。
2. 在非定时执行窗口部署 Agent。
3. 更新持久卷中的 `job_structure.json`，reload 后确认实际 workflow 内容。
4. 先选择 10 篇文章手动 drain，比较岗位数量、字段质量、调用数和 tokens。
5. 再处理当前 154 篇积压文章；并发设为 1～2，观察余额和错误率。
6. 通过后恢复默认并发 3，并让每日定时任务继续执行。

灰度门槛：

- JSON 解析成功率 ≥ 99%。
- `finish_reason=length` 最终未恢复率 < 0.5%。
- 相同文章、相同批次不存在无退避重复调用。
- 平均每篇 tokens 相比故障期下降至少 70%。
- 人工抽检岗位召回和字段正确率不低于旧版成功样本。

## 7. 回滚方案

1. 将 `JOB_STRUCTURE_MODE` 改为 `legacy` 并重启 Agent；`NativeJobStructureSkill.executeLegacy()` 会委托给原 upstream 实现。
2. 如果新 Skill 或新 workflow 本身无法加载，再恢复备份的 runtime `job_structure.json` 并调用 admin reload，或重启 Agent。
3. 新增 SQLite 字段保留，不需要降级数据库；旧代码会忽略额外字段。
4. `structured` 兼容字段在新路径中持续同步，因此回滚后旧查询仍可工作。
5. 回滚不自动重新入队 `QUARANTINED` 文章，避免旧逻辑再次触发调用风暴。

## 8. 完成定义

- 所有新增和现有 Agent 测试通过。
- 生产 workflow 已确认指向 `native_job_structure`。
- 154 篇积压文章受控处理完成或进入可解释的隔离状态。
- 连续两个定时周期没有同输入高频重复调用。
- 每日调用统计包含 article、phase、block、batch、finish reason 和 usage。
- 运维人员可以查看状态、定位错误、显式重入队和通过环境变量回滚。
