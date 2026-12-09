# 2026-09-30 Assistant 视觉迁移

视觉来源：`daixintongtt-code/FusionCareer-View-1@7b68fea` 中 AIAssistant 和 MultiLevelTagPicker；源路径为 `Desktop/FusionCareer Design System_V4/src/`。

迁入悬浮球、面板、选择按钮、分层标签、卡片布局和样式。业务接线使用当前 `api.js` 的网关/鉴权与 Java PersonalSpace/Assistant API。源前端的登录、接口、本地收藏、假聊天和独立推荐状态机没有迁入。

组件：AIAssistant、RecommendationPreferences、JobResultCard、ActionConfirmationCard、MultiLevelTagPicker、PersonalSpaceTools。

`useAssistant` 是唯一客户端会话缓存；正文、历史、岗位卡和修改提案均以 Java 为事实源。用户资料/在线简历使用带 expectedVersion 的字段 PATCH。收藏按钮暂不开放；没有经过校准的匹配百分比不展示。

验证：`npm test`、`npm run build`。浏览器测试先启动 Vite，再用可访问 Playwright 的环境运行 `node test/browser-assistant.cjs`（可设置 PREVIEW_URL、VISUAL_OUTPUT）。测试使用路由 fixture，不访问线上数据。

上线需先发布配套 Java/Python 和消息字段增量 SQL，详见 Backend 仓库 `docs/VISUAL_MIGRATION_IMPLEMENTATION.md`。
