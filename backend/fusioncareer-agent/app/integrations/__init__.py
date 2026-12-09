__all__ = ["BackendApiError", "BackendClient", "LLMClient"]


def __getattr__(name):
    # Importing only the LLM adapter must not initialize the ordinary service
    # client and load its unrestricted internal credential in the admin process.
    if name == "LLMClient":
        from app.integrations.llm import LLMClient
        return LLMClient
    if name in {"BackendApiError", "BackendClient"}:
        from app.integrations.backend import BackendApiError, BackendClient
        return {"BackendApiError": BackendApiError, "BackendClient": BackendClient}[name]
    raise AttributeError(name)
