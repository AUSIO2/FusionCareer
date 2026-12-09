# 2026-10-10 长招聘文章结构化修复部署记录

状态：已部署至 Python Agent 生产机并完成验收。

## 发布内容

- 新增 Markdown 语义分块、岗位目录识别、按 `targetId` 分批详情抽取。
- 模型输出截断时按岗位批次和正文块自适应缩小请求。
- CrawlStore 增加原子认领、1/6/24 小时退避和三次失败隔离。
- `job_structure` 内置工作流切换至 `native_job_structure`。
- 保留 `JOB_STRUCTURE_MODE=legacy` 和旧镜像双重回滚入口。

## 生产版本

- Agent 镜像：`fusioncareer-agent:long-article-20261010`
- 镜像 ID：`sha256:6a6112eff5d5e3688aeefe5e59fe4858216fcb79bfdbef5ccd68ad5e9ff94685`
- 架构：`linux/amd64`
- 发布目录：`/home/vmadmin/fusioncareer/releases/20261010-long-article-RKuEef`
- 回滚脚本：上述目录中的 `rollback.sh`
- 回滚镜像：`fusioncareer-agent:rollback-long-article-20261010`

构建以部署前生产容器源码为基线，只叠加长文章修复，保留 2026-10-07 已上线的聊天状态修复，未夹带工作区中其他未发布改动。

## 备份

- 使用 SQLite backup API 生成 `wechat-before-long-article.db`。
- 保存部署前容器 inspect 数据。
- 生产没有 `job_structure` runtime 覆盖，部署后使用镜像内 builtin workflow。
- 旧容器镜像已保留独立回滚标签。

## 验收结果

- Agent 直连 `/api/health`：通过。
- Nginx `/agent/api/health`：通过。
- 正式 HTTPS Agent 和 Java health：通过，TLS 正常验证。
- 容器状态：healthy，重启次数 0。
- 工作流来源：builtin；节点为 `input_json_obj → native_job_structure`。
- 数据库迁移字段完整；历史状态回填为 15,615 条 `COMPLETED`、154 条 `PENDING`。
- 部署未自动启动积压 drain。
- 真实模型短文本 smoke：HTTP 200，生成 1 个 `OFFLINE` 岗位，无 warning。
- 容器内长文 smoke：成功识别旧版 28,000 字截断位置之后的尾部岗位。
- 本地 Agent 全量测试：196 passed，6 skipped；Mypy 与 Git whitespace 检查通过。

## 后续观察

154 篇积压文章仍保持 `PENDING`。应先小批量触发并观察 `job_index`、`job_detail`、finish reason 和 token usage，再恢复全量 drain。隔离文章只通过管理员接口显式重新入队。
