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
- `place`、`choose`：第 2 站
- `route`、`timeline`：第 3 站
- `guidance`：第 4 站

图片都截自应用 v0.5.5，在模拟器上用模拟定位拍摄。图片的说明文字和三个线路名写在 `src/index.html` 里。

## 服务器

页面单独放在 `/srv/junrei`，不和主页的发布混在一起。主页的 `selfpage.conf` 里有一行 `include /etc/nginx/snippets/junrei.conf;`，重装主页的 nginx 配置会把它去掉，这时运行一次 `.\publish.ps1 -Setup`。

标题字体是 [LXGW Marker Gothic](https://github.com/lxgw/LxgwMarkerGothic)，SIL OFL 1.1 许可证。
