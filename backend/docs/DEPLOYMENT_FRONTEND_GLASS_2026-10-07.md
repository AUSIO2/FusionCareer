# 2026-10-07 新闻学院背景与毛玻璃前端发布

状态：已部署，源站 HTTP 和正式 HTTPS 网关验证通过。只更新前端静态文件，没有修改或重启 Java、Python Agent、Nginx、数据库或隧道。

## 页面与工件

- 首页与个人中心保留优化前的布局，使用新闻学院院楼照片作为淡背景。
- 中央内容区增加半透明白色底层与 `backdrop-filter: blur(12px)`，原卡片和业务流程保持不变。
- 院楼照片来源：https://news.fudan.edu.cn/2023/0214/c5a133866/page.htm 。照片已保存为本地静态资源，不依赖原站在线加载。
- 前端入口：`assets/index-BbljskPE.js`；全局样式：`assets/index-X1k2Jj_t.css`。
- `index.html` SHA-256：`9a7238d417145991cf62966a9400845f31d6f50963ff18f15a1e7167abed0e82`。
- 院楼照片 SHA-256：`4402035420a84acde0d8a8888d0a28f936d97cf779197efff90463edb462efa4`。
- 发布包 SHA-256：`0949cc8d38a4354fe682bfaf5810f3db537797b713a93a6318495dfc41fa2b98`。

## 发布与验证

发布目录为 Python 机 `/home/vmadmin/fusioncareer/releases/20261007-frontend-glass-DpX8gU`；静态目录仍为 `/home/vmadmin/fusioncareer/frontend/dist`。

先校验上传包和当前入口、备份完整静态目录，再复制新资源并原子替换入口。保留旧哈希资源，避免已打开的浏览器页面加载失败。发布前后 Nginx、Agent 容器 ID 一致。

本地 24 项现有测试及构建通过。页面预览验证电脑、手机的中央毛玻璃样式，搜索和地区选择器可点击。预览期间外部图标字体加载超时，跳过了截图的字体等待；没有更改生产字体依赖。

服务器全部 23 个发布文件的哈希校验通过；正式 HTTPS 网关读取的 23 个文件也全部与本地一致。源站和 HTTPS `/api/sys/health` 均为 `UP`；匿名 `/api/user/me` 返回 401。未代替用户登录 UIS 或修改用户数据。

本机域名解析仍指向只提供 HTTP 的内网源站 `10.107.13.184`，直接 HTTPS 连接失败。HTTPS 验证使用既有网关 `175.186.248.2` 的临时请求解析覆盖，并保留正常 TLS 证书校验；没有修改系统或域名 DNS。HTTP 域名入口的文件哈希同样验证通过。

## 回滚

发布目录内保存 `backup-dist.tgz`、原入口哈希、发布包、校验清单、`publish.sh` 和 `rollback.sh`。

在 Python 机执行：

```sh
bash /home/vmadmin/fusioncareer/releases/20261007-frontend-glass-DpX8gU/rollback.sh
```

回滚先恢复旧资源，再原子切回旧入口，不操作后端服务或用户数据。
