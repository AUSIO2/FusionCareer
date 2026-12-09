import uvicorn

if __name__ == "__main__":
    uvicorn.run("app.admin_ai.main:app", host="127.0.0.1", port=8901)
