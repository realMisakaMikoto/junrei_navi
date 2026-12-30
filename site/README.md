# 介绍页

线上地址：<https://afunnypersonlol0.site/junrei_navi/>

## 改文案

运行 `.\edit.ps1`，浏览器会打开这一页。点一句话直接改，点别处保存，Esc 放弃。

也可以直接改 [content.json](content.json)，那里有页面上的全部文字和链接。`\n` 是换行。

网页标题、搜索结果里的描述和各个链接的地址不显示在页面上，只能在 `content.json` 里改。

改完运行 `.\publish.ps1` 发布。发布错了用 `.\publish.ps1 -Rollback` 退回上一版。

首页的「学会按天安排」和「看看手帳」、截图标题、各站的标题、文字和图注都能直接点选编辑。编辑模式下链接用于改字，需滚动到相应位置。保存只改本地的 `content.json`，公开页面没有编辑入口。

## 首页宣传片

首页直接嵌入 54 秒横版播放器。宽屏上它位于标题右侧，窄屏上在标题下方。访客点击后才会加载 1080p 视频。官网只提供页内播放，不提供视频下载入口。播放器封面取自 22.875 秒处的列车，保存在 `src/images/film.webp`，简体中文声音说明在 `src/film-zh.vtt`。更换时一并检查文案、时长与署名。

MP4 存在站点所在主机的 `/srv/junrei/films/`，与网页版本分开保存。每次换片要先上传一个文件名含 SHA-256 前 12 位的 1080p 播放文件，再更新 `src/films.sha256` 和 `content.json` 中的对应文件名。清单使用 LF 换行。发布脚本用硬链接把清单里的播放文件放入新网页目录，并在切换前校验。请保留仍用于线上或回滚的文件。只改网页时按原流程发布即可。

## 换图片

用同名文件替换 `src/images/` 里的图片，再发布。应用截图使用 780 像素宽的 WebP，点图可打开大图。修改图片时请同步核对 `src/index.html` 里的尺寸、替代文字、图片链接和分享预览图，并更新 `content.json` 里的图注。

本次全部截图来自 v0.6.9（40）正式版。图片仅裁切界面、缩放并转为 WebP。原始截屏可能带有通知、位置或个人资料，不能直接放进站点。

- 安卓真机拍摄了首屏新宿御苑的 `garden-` 和第 1 站新宿地图的 `shinjuku-` 两组明暗底图。顶部三张图依次是《言叶之庭》的作品列表（`choose`）、镜头卡片（`place`）和智能推荐中的拖动排序（`order`）。
- 其余截图使用 Android 17 模拟器和相同的正式安装包。第 2 站展示选点草稿（`trip`）、新建行程（`create`）和按天多选（`draft`）。第 3 站展示当天列表（`day`）及批量改期和删除（`batch`）。两天的示例共 5 个地点，先把其中 3 个安排在首日。
- 第 4 站的路线预览（`route`）和步行导航（`guidance`）使用新宿御苑的模拟定位。截图中的时间和行走距离仅供演示。
- 第 5 站的手帳（`journal`）和旅途随拍（`album`）来自示例记录。手记内容和日期为示例。江之岛照片均取自 Wikimedia Commons，采用 [CC0](https://creativecommons.org/publicdomain/zero/1.0/)。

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
