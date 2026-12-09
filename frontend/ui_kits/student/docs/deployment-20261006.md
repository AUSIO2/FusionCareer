# 2026-10-06 Assistant 前端发布

已发布 Markdown 回复渲染和独立结果栏。桌面卡片位于聊天框右侧，窄屏位于下方；历史结果定位、确认卡和流式消息保持可用。

- 源码提交：`e096001`（Markdown）、`7ba4d06`（结果栏）。
- 发布包：`fusioncareer-frontend-7ba4d06.tgz`。
- SHA-256：`70cc38d1c4a4bd03289c542643d3f4139e19baf60ba51c7af4500886f0d951b2`。
- 服务器发布目录：`/home/vmadmin/fusioncareer/releases/20261006-assistant-markdown-cards-7ba4d06`。
- 静态目录：`/home/vmadmin/fusioncareer/frontend/dist`。
- 入口资源：`assets/index-BnYqXQRs.js`、`assets/index-Chzy-n-C.css`。

24 项单元测试、生产构建及 1440/1024/390/320 四种宽度的浏览器验收通过。发布后源站与正式 HTTPS 的入口和两项主资源哈希一致。

发布包基于现有工作区构建，保留此前上线但尚未提交的 Profile/Admin/姓名展示改动；这些文件没有包含在本轮 Markdown 和结果栏提交中。

回滚时将发布目录中的 `index-before.html` 复制到静态目录下的 `index.html.next`，再原子重命名为 `index.html`。旧 hash 资源仍保留；完整静态备份为 `frontend-before.tgz`。
