"""Shared strict schemas. Authority never comes from model arguments."""

from dataclasses import dataclass
from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

DecimalId = Annotated[str, Field(pattern=r"^[1-9][0-9]{0,19}$")]
Version = Annotated[str, Field(pattern=r"^(0|[1-9][0-9]{0,18})$")]
ToolName = Literal[
    "search_admin_jobs", "read_screening_candidates", "record_screening_findings",
    "query_admin_metrics", "propose_job_publication_change", "read_admin_change",
]


class StrictModel(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)


class JobFilters(StrictModel):
    status: Literal["OFFLINE", "PUBLISHED", "EXPIRED", "RECYCLED"] | None = None
    sourceType: Literal["PLATFORM", "CRAWL"] | None = None
    jobCategory: Literal["ACADEMIC", "GOVERNMENT", "MEDIA", "ENTERPRISE", "OTHER"] | None = None
    jobSubCategory: Literal[
        "FURTHER_STUDY", "TEACHING_POSITION", "MIDDLE_SCHOOL_TEACHER", "SELECTED_GRADUATE", "CIVIL_SERVANT",
        "UNIVERSITY_ADMIN", "HOSPITAL", "BANK", "OTHER_PUBLIC_INSTITUTION", "CENTRAL_MEDIA", "REGIONAL_MEDIA",
        "OTHER_MEDIA", "SELF_MEDIA", "STATE_OWNED", "PRIVATE_ENTERPRISE", "FOREIGN_ENTERPRISE", "OTHER",
    ] | None = None
    recruitType: Literal[
        "BIG_INTERNSHIP", "SMALL_INTERNSHIP", "DAILY_INTERNSHIP", "CAMPUS_RECRUITMENT",
        "CAMPUS_SCREENING", "OTHER", "BOTH_INTERNSHIP",
    ] | None = None
    workMode: Literal["ONLINE", "OFFLINE", "HYBRID"] | None = None
    keyword: str | None = Field(default=None, max_length=200)
    provinceCode: str | None = Field(default=None, pattern=r"^[0-9]{6}$")
    cityCode: str | None = Field(default=None, pattern=r"^[0-9]{6}$")
    validOnly: bool | None = None
    createdFrom: str | None = Field(default=None, pattern=r"^\d{4}-\d{2}-\d{2}$")
    createdTo: str | None = Field(default=None, pattern=r"^\d{4}-\d{2}-\d{2}$")


class HistoryMessage(StrictModel):
    role: Literal["user", "assistant"]
    content: str = Field(min_length=1, max_length=8000)


class AdminChatRequest(StrictModel):
    runId: str = Field(min_length=1, max_length=64, pattern=r"^[A-Za-z0-9_-]+$")
    epoch: int = Field(ge=1)
    requestId: str = Field(min_length=1, max_length=64, pattern=r"^[A-Za-z0-9_-]+$")
    assistantMessageId: str = Field(min_length=1, max_length=32, pattern=r"^[0-9]+$")
    userMessageId: str | None = Field(default=None, min_length=1, max_length=32, pattern=r"^[0-9]+$")
    input: str = Field(min_length=1, max_length=8000)
    history: list[HistoryMessage] = Field(default_factory=list, max_length=12)
    toolScopes: list[ToolName] = Field(default_factory=list, max_length=6)
    skillId: Literal["screening", "publication_proposal", "analytics"] | None = None

    @field_validator("input")
    @classmethod
    def nonempty_input(cls, value: str) -> str:
        if not value.strip():
            raise ValueError("input must not be blank")
        return value.strip()

    @model_validator(mode="after")
    def bounded_history(self):
        if sum(len(item.content) for item in self.history) + len(self.input) > 24000:
            raise ValueError("conversation exceeds the management context limit")
        return self


@dataclass(frozen=True)
class AdminExecutionContext:
    agent_context: str
    run_id: str
    request_id: str
    allowed_tools: frozenset[str]

    def __repr__(self) -> str:
        return f"AdminExecutionContext(run_id={self.run_id!r}, credentials=<redacted>)"
