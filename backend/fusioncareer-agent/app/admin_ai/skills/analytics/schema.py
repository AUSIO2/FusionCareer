from typing import Literal

from pydantic import Field

from app.admin_ai.contracts import JobFilters, StrictModel


class QueryMetrics(StrictModel):
    metrics: list[Literal[
        "jobs_by_status", "visible_jobs", "expiring_jobs", "created_jobs", "applications_by_status",
        "active_applications", "applicant_users", "review_results", "current_favorites",
        "publish_events", "unpublish_events",
    ]] = Field(min_length=1, max_length=6)
    dimensions: list[Literal["status", "sourceType", "jobCategory", "recruitType", "workMode", "provinceCode", "cityCode"]] = Field(
        default_factory=list, max_length=2,
    )
    filters: JobFilters = Field(default_factory=JobFilters)
    from_: str | None = Field(default=None, alias="from", pattern=r"^\d{4}-\d{2}-\d{2}$")
    to: str | None = Field(default=None, pattern=r"^\d{4}-\d{2}-\d{2}$")
