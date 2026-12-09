# FusionCareer · 复新生涯

复旦大学新闻学院就业与职业发展平台，统一管理 Vue 前端、Java 后端及 Python AI 服务。

## 目录

| 目录 | 内容 |
| --- | --- |
| `frontend/ui_kits/student/` | Vue 3 + Vite 学生端与管理端 |
| `frontend/deploy/` | 前端构建和部署脚本 |
| `backend/fusioncareer-api/` | Java DTO、枚举及公共接口 |
| `backend/fusioncareer-biz/` | Spring Boot 业务服务 |
| `backend/fusioncareer-agent/` | Python Agent、算法与管理 AI |
| `backend/deploy/` | Docker Compose、Nginx 和后端部署脚本 |
| `backend/docs/` | API、数据库、算法与运维文档 |

## 开发

前端需要 Node.js 20+，后端 CI 使用 Java 21，Python 使用 3.11。
数据库、SSO 与 AI 服务配置请按各模块说明设置环境变量。

```bash
# 前端：默认通过 Vite 将 /api 代理到 localhost:9100
cd frontend/ui_kits/student
npm ci
npm run dev
```

```bash
# Java 后端（需先配置 MySQL）
cd backend
./mvnw install -N -q
./mvnw install -pl fusioncareer-api -q
./mvnw spring-boot:run -pl fusioncareer-biz
```

Python 服务见 [Agent 配置模板](backend/fusioncareer-agent/.env.example)、[算法运行手册](backend/docs/ALGORITHM_RUNBOOK.md) 和 [管理 AI 启动说明](backend/docs/ADMIN_AI_IMPLEMENTATION.md)。

## 验证与部署

```bash
npm --prefix frontend/ui_kits/student test
npm --prefix frontend/ui_kits/student run build
(cd backend && ./deploy/scripts/test-java.sh)
(cd backend/fusioncareer-agent && python -m pytest -q)
```

GitHub Actions 在根目录 `.github/workflows/test.yml` 中统一运行前端、Java 和 Python 检查。
Java 集成测试需要 Docker；Python 测试需要先安装 `.[dev]`。

部署分别从 `backend/`、`frontend/` 执行，内部相对路径保持原布局：

- [后端部署说明](backend/deploy/scripts/README.md)
- [前端部署说明](frontend/deploy/scripts/README.md)
- [API 文档](backend/docs/API_README.md)

`backend/docker-compose.yml` 是后端服务栈；前端静态资源按前端部署说明构建和发布。
实际 `.env`、上传文件、运行数据、依赖和构建产物均不进入 Git。

## 迁移来源

2026-12-09 从本地工作区导入，包含当时未提交的源码修改。
采用新的快照提交，旧提交历史仍在原仓库保留：

- [FusionCareer-Backend](https://github.com/AUSIO2/FusionCareer-Backend)：`database`，基准 `d80971c63a7b7129802339b523ce4147b013fa60`。
- [FusionCareer-View](https://github.com/AUSIO2/FusionCareer-View)：本地 `codex/visual-upstream-20261016`，基准 `25611a15ffc0586218b8b5e7f89a06e5abdf9152`。前端其他上游见原仓库。

本次不合并其他分支，也不迁移旧仓库的 Issues、Secrets 或分支保护设置。
各模块原有许可证与第三方声明保留在对应目录。
