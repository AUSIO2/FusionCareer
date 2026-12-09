"""Settings for the separate admin-only ASGI process."""

from pydantic import Field, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict


class AdminAISettings(BaseSettings):
    model_config = SettingsConfigDict(env_prefix="ADMIN_AI_", extra="ignore")

    enabled: bool = False
    propose_enabled: bool = False
    service_token: str = Field(default="", repr=False)
    incoming_service_token: str = Field(default="", repr=False)
    backend_base_url: str = "http://localhost:9100"
    llm_base_url: str = "https://api.openai.com/v1"
    llm_api_key: str = Field(default="", repr=False)
    llm_model: str = "gpt-4o-mini"
    max_concurrency: int = Field(default=4, ge=1, le=32)
    queue_timeout_seconds: float = Field(default=0.1, gt=0, le=10)
    run_timeout_seconds: float = Field(default=120, gt=0, le=300)
    tool_timeout_seconds: float = Field(default=15, gt=0, le=60)
    max_tool_rounds: int = Field(default=6, ge=1, le=10)
    max_tool_calls: int = Field(default=12, ge=1, le=24)
    max_output_chars: int = Field(default=16000, ge=1000, le=32000)
    max_tool_result_chars: int = Field(default=32000, ge=1000, le=64000)
    max_context_chars: int = Field(default=96000, ge=4000, le=128000)

    @property
    def inbound_token(self) -> str:
        return self.incoming_service_token or self.service_token

    @model_validator(mode="after")
    def validate_enabled_credentials(self):
        if self.enabled and (len(self.service_token) < 32 or len(self.inbound_token) < 32):
            raise ValueError("enabled admin AI requires service tokens of at least 32 characters")
        return self
