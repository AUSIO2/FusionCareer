from typing import Literal

from pydantic import Field, model_validator

from app.admin_ai.contracts import DecimalId, JobFilters, StrictModel, Version


class SearchJobs(StrictModel):
    filters: JobFilters = Field(default_factory=JobFilters)


class ReadCandidates(StrictModel):
    setId: DecimalId
    itemIds: list[DecimalId] | None = Field(default=None, min_length=1, max_length=20)
    page: int = Field(default=1, ge=1, le=25)


class Evidence(StrictModel):
    fieldPath: str = Field(min_length=1, max_length=64, pattern=r"^[A-Za-z][A-Za-z0-9]*$")
    snapshotHash: str = Field(min_length=16, max_length=128, pattern=r"^[A-Za-z0-9:_-]+$")
    start: int = Field(ge=0, description="UTF-16 code-unit start offset in the Java-returned snapshot field")
    end: int = Field(ge=1, description="Exclusive UTF-16 code-unit end offset in the snapshot field")
    quote: str = Field(min_length=1, max_length=1000)

    @model_validator(mode="after")
    def valid_offsets(self):
        if self.end <= self.start:
            raise ValueError("evidence end must be greater than start")
        return self


class Finding(StrictModel):
    jobId: DecimalId
    resourceVersion: Version
    verdict: Literal["RECOMMEND_PUBLISH", "RECOMMEND_UNPUBLISH", "NEEDS_REVIEW", "KEEP"]
    score: float = Field(ge=0, le=100, allow_inf_nan=False)
    reason: str = Field(min_length=1, max_length=1000)
    evidence: list[Evidence] = Field(default_factory=list, max_length=8)


class RecordFindings(StrictModel):
    setId: DecimalId
    findings: list[Finding] = Field(min_length=1, max_length=20)

    @model_validator(mode="after")
    def distinct_jobs(self):
        if len({item.jobId for item in self.findings}) != len(self.findings):
            raise ValueError("duplicate finding job IDs")
        return self
