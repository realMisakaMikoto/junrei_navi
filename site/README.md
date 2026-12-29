# 介绍页

线上地址：<https://afunnypersonlol0.site/junrei_navi/>

## 改文案

运行 `.\edit.ps1`，浏览器会打开这一页。点一句话直接改，点别处保存，Esc 放弃。

也可以直接改 [content.json](content.json)，那里有页面上的全部文字和链接。`\n` 是换行。

网页标题、搜索结果里的描述和各个链接的地址不显示在页面上，只能在 `content.json` 里改。

改完运行 `.\publish.ps1` 发布。发布错了用 `.\publish.ps1 -Rollback` 退回上一版。

## 换图片

用同名文件替换 `src/images/` 里的图片，再发布。手机截图是 780×1690 的 WebP。

- `bay-*`：首屏地图，`-phone` 用在手机上，`-dark` 用在深色模式
- `shinjuku-*`：第 1 站的新宿地图
- `day`、`ride`、`compare` 为按天安排、乘车与对照拍摄的截图
- `place`、`choose` 为第 2 站的机位详情与作品选点
- `route`、`timeline`：第 3 站
- `guidance`：第 4 站

第 3 站保留原文对应的两张新宿出发示例图，其余六张手机界面截自 v0.6.2 的 Android 模拟器，使用示例行程、模拟定位和模拟相机。首屏和新宿的背景地图保留 v0.5.5 的底图截图。图片说明在 `src/index.html`。原有文案由作者维护。

## 更新下载入口

网站对应 GitHub 最新正式版。开发中的版本只在项目 README 和待发布说明中标明。发布时同步更新 `content.json` 里的安装包文件名、下载地址及隐私说明、地点指南和自建服务器文档的版本标签。若替换了截图，也更新截图说明。运行 `npm test` 核对下载入口和文档版本。

## 服务器

页面单独放在 `/srv/junrei`，不和主页的发布混在一起。主页的 `selfpage.conf` 里有一行 `include /etc/nginx/snippets/junrei.conf;`，重装主页的 nginx 配置会把它去掉，这时运行一次 `.\publish.ps1 -Setup`。

标题字体是 [LXGW Marker Gothic](https://github.com/lxgw/LxgwMarkerGothic)，SIL OFL 1.1 许可证。
