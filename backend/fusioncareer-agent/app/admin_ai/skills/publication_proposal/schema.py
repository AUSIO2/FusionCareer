from typing import Literal

from pydantic import Field, model_validator

from app.admin_ai.contracts import DecimalId, StrictModel, Version


class PublicationItem(StrictModel):
    jobId: DecimalId
    expectedVersion: Version


class ProposePublication(StrictModel):
    command: Literal["PUBLISH", "UNPUBLISH"]
    screeningSetId: DecimalId | None = None
    items: list[PublicationItem] = Field(min_length=1, max_length=100)
    reason: str = Field(min_length=1, max_length=1000)

    @model_validator(mode="after")
    def distinct_items(self):
        if len({item.jobId for item in self.items}) != len(self.items):
            raise ValueError("duplicate publication job IDs")
        return self


class ReadChange(StrictModel):
    changeSetId: DecimalId
