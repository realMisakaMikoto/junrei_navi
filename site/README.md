# 介绍页

线上地址：<https://afunnypersonlol0.site/junrei_navi/>

## 改文案

运行 `.\edit.ps1`，浏览器会打开这一页。点一句话直接改，点别处保存，Esc 放弃。

也可以直接改 [content.json](content.json)，那里有页面上的全部文字和链接。`\n` 是换行。

网页标题、搜索结果里的描述和各个链接的地址不显示在页面上，只能在 `content.json` 里改。

改完运行 `.\publish.ps1` 发布。发布错了用 `.\publish.ps1 -Rollback` 退回上一版。

首页的「学会按天安排」和「看看手帳」、行程示意、各站的标题、文字和图注都能直接点选编辑。编辑模式下链接用于改字，需滚动到相应位置。保存只改本地的 `content.json`，公开页面没有编辑入口。

## 换图片

用同名文件替换 `src/images/` 里的图片，再发布。手机界面使用 780 像素宽的 WebP。如果高度变了，请同时更新 `src/index.html` 里的尺寸和图片说明。

- `bay-*`：首屏地图，`-phone` 用在手机上，`-dark` 用在深色模式
- `shinjuku-*`：第 1 站的新宿地图
- `day` 的上部为行程示意的地图，`ride` 和 `compare` 为乘车与对照拍摄的截图
- `place`、`choose` 为第 2 站的机位详情与作品选点
- `route`、`timeline`：第 3 站
- `guidance`：第 4 站
- `journal`、`album` 为第 5 站的手帳和旅途随拍

第 1 张图用 `day.webp` 的地图和网页排版示意 v0.6.9 的拖柄、日期、多选与删除入口。更换地图时请核对两处编号和站名。乘车、对照拍摄、作品选点和第 4 站沿用 v0.6.2 的示例行程、模拟定位和模拟相机。第 3 站使用新宿出发的示例图。首屏和新宿背景保留 v0.5.5 的底图截图。

`place`、`journal` 和 `album` 是用 v0.6.8 的 Compose 组件和示例数据生成的界面预览。镜头详情展示[片濑江之岛站](https://www.anitabi.cn/map?bangumiId=328609&pid=cn0zxm)，资料来自 Anitabi@Lilin。手记内容和记录时间为示例。江之岛照片均取自 Wikimedia Commons，采用 [CC0](https://creativecommons.org/publicdomain/zero/1.0/)。

- Trần Nguyễn Minh Huy 拍摄了[海边日落](https://commons.wikimedia.org/wiki/File:Enoshima_Beach.jpg)。
- lumoplank 拍摄了[礁岸](https://commons.wikimedia.org/wiki/File:Enoshima_-_Enoshima221.jpg)和[参道](https://commons.wikimedia.org/wiki/File:Enoshima_-_Enoshima214.jpg)。
- Daderot 拍摄了[岩屋](https://commons.wikimedia.org/wiki/File:Iwaya_Caves_-_Enoshima,_Japan_-_DSC07913.jpg)和[奥津宫](https://commons.wikimedia.org/wiki/File:Okutsunomiya_-_Enoshima,_Japan_-_DSC07865.jpg)。
- Syced 拍摄了[湘南单轨电车](https://commons.wikimedia.org/wiki/File:Shonan_monorail_departing_Enoshima_%2895257%29.jpg)。

## 更新下载入口

网站对应 GitHub 最新正式版。开发中的版本只在项目 README 和待发布说明中标明。发布时同步更新 `content.json` 里的安装包文件名、下载地址及隐私说明、地点指南和自建服务器文档的版本标签。若替换了截图，也更新截图说明。运行 `npm test` 核对下载入口和文档版本。

## 服务器

官网的 `/junrei_navi/updates/` 映射到 `/srv/junrei/updates/`，网页发布与回滚不会清理这里的安装包。发布新版时确认镜像已同步，再修改 README、网页文件名和下载链接。旧版用户可从网页直接覆盖安装。

主机使用 Python 3.11 以上和 curl。将 `deploy/sync-release.py` 安装到 `/srv/junrei/`，将两个 `junrei-updates.*` 单元安装到 `/etc/systemd/system/`。脚本和单元由 root 持有。创建无登录权限的系统用户 `junrei-updates`，让它拥有更新目录和其中的 `.staging` 暂存目录（0700）。执行 `systemctl daemon-reload` 后用 `systemctl start junrei-updates.service` 首次同步，确认清单无误再执行 `systemctl enable --now junrei-updates.timer` 和 `./publish.ps1 -Setup`。

定时任务每 10 分钟拉取正式版。先验证文件再原子切换清单，拒绝降版和同版本改包。失败时保留上次清单，用 `journalctl -u junrei-updates.service` 排查。历史 APK 不自动删除，需监控剩余磁盘。用 `python -B -m unittest discover -s site/deploy` 测试发布失败时的行为。

页面单独放在 `/srv/junrei`，不和主页的发布混在一起。主页的 `selfpage.conf` 里有一行 `include /etc/nginx/snippets/junrei.conf;`，重装主页的 nginx 配置会把它去掉，这时运行一次 `.\publish.ps1 -Setup`。

标题字体是 [LXGW Marker Gothic](https://github.com/lxgw/LxgwMarkerGothic)，SIL OFL 1.1 许可证。
