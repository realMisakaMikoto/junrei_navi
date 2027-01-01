# 第三方服务、SDK、数据与署名

本项目自有代码采用 GPL-3.0-or-later，并附 `LICENSE` 末尾的链接例外。原文列出的组件为 Google Navigation SDK、Firebase Android SDK 和高德 Android 3D 地图 SDK。该例外没有列出这次新增的百度 SDK。候选版分发前需由项目权利人核对链接和分发许可、地图展示方式、服务授权及第三方条款。本文不更改许可或授予额外权利。

## 地图

- v0.6.18 在同一窗口中复用已获准的百度街道图。页面分别管理视角和标记，地图暂停时手帳不主动取图。切图时保留可见来源的商标、署名和审图信息，不截取或保存底图画面。适用范围和退出条件见[隐私说明](PRIVACY.md#地图瓦片)。

- 从 v0.6.14 起，正式版、独立联网和离线测试包使用百度 `BaiduMapSDK_Map:9.0.4` 与 `BaiduMapSDK_Util:9.0.4`。检索依赖为 9.0.4，定位依赖为 9.7.0。两个测试包均无定位权限。所有构建均不集成百度导航 SDK。参阅[百度 Android 地图集成说明](https://lbsyun.baidu.com/docs/android/androidsdk/guide/create-project/androidstudio)。实验不改变正式包的链接例外或分发许可。
- 正式版与联网实验的中国大陆街道由[百度地图开放平台](https://lbsyun.baidu.com/)提供，图上保留其标志及审图信息。独立联网实验的全球图使用 [OpenFreeMap](https://openfreemap.org/) © [OpenMapTiles](https://openmaptiles.org/) © [OpenStreetMap](https://www.openstreetmap.org/copyright) 贡献者。百度路线只在百度地图上画线，默认使用[百度地图 SDK 的折线覆盖物](https://lbsyun.baidu.com/docs/android/androidsdk/guide/render-map/ployline)。个人测试 APK 和私有区域资产不得随源码公开。
- v0.6.16 起，长江口与杭州湾内水的视口判断参考[国务院 1996 年 5 月 15 日公布的大陆基点 8 至 17](https://www.mfa.gov.cn/wjb_673085/zzjg_673183/bjhysws_674671/bhsmgb/200904/t20090409_9866755.shtml)。仅用于选择地图服务，处理方法与适用限制见[地图验证记录](docs/BASEMAP_LIVE.md)。
- 大陆街道视口判断和相关测试使用 [LocationTech JTS Core 1.20.0](https://github.com/locationtech/jts/tree/1.20.0) 进行几何计算。JTS 提供 EPL-2.0 和 EDL-1.0 两种许可，详见[项目许可](https://github.com/locationtech/jts/blob/master/LICENSES.md)。APK 内的 `assets/notices/jts` 附带上游说明、EDL 及相关 OSGeo 许可。

- 全球图默认使用 [Mapbox](https://www.mapbox.com/) 矢量瓦片 `mapbox-streets-v8` 和相应字体与图标。© Mapbox。Mapbox 标志属于原权利人，原图取自[官方品牌资源](https://www.mapbox.com/brand-guidelines)，仅用于相应地图的[来源标识](https://docs.mapbox.com/help/dive-deeper/attribution/)。
- v0.6.0 的街道和离线地图使用 [OpenFreeMap](https://openfreemap.org/) 提供的矢量瓦片与字体。数据署名为 [OpenFreeMap](https://openfreemap.org/) © [OpenMapTiles](https://openmaptiles.org/) © [OpenStreetMap](https://www.openstreetmap.org/copyright) 贡献者。
- 地图数据：© [OpenStreetMap](https://www.openstreetmap.org/copyright) 贡献者，ODbL 许可，经 Mapbox 处理后提供。
- 中国大陆地铁和轻轨的线路颜色：© OpenStreetMap 贡献者，按 [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/) 提供。整理后的表随应用携带，就是仓库里的 `app/src/main/assets/transit/line_colors_cn.tsv`，生成方法见 `backend/tools/build-line-colors.mjs`。
- 渲染：[MapLibre Native for Android](https://github.com/maplibre/maplibre-native)，BSD 2-Clause 许可。

## 机位地名、车站与场所

- 按用户选择在线查找地点时，结果来自 [Google 地图](https://www.google.com/maps/)或[百度地图](https://map.baidu.com/)。应用标出来源，结果不写入下列离线数据库。网页服务的格式、访问和可用性可能改变。

- 日本行政区、车站、住宿和场所标记来自 © [OpenStreetMap 贡献者](https://www.openstreetmap.org/copyright)，由 [Geofabrik](https://download.geofabrik.de/asia/japan.html) 提取。[整理后的日本数据库](app/src/main/assets/places/jp)按 [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/) 提供。
- 聚居地中心及日本以外的部分车站和住宿来自 [GeoNames](https://www.geonames.org/)，按 [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) 提供。[整理后的数据](app/src/main/assets/places/world)经过筛选、坐标量化和索引。
- 见[数据日期、覆盖、处理方法和下载链接](docs/PLACE_GUIDE.md)。这些信息只用于地点展示、搜索与推荐。后端的地区判定与路线服务沿用原有数据。

## 路线

路线和到站预测会显示实际来源。官方模式下，部分服务由手机直连，其余由项目服务器查询。

- 中国大陆和中国官方地图专用区的步行、骑行、驾车与公交由[百度地图 Android SDK](https://lbsyun.baidu.com/docs/android/androidsdk/index)的 `BaiduMapSDK_Search:9.0.4` 提供。手机在 SDK 边界转换坐标，界面标注百度地图来源。
- 日本公共交通：[Transitous](https://transitous.org/)，使用其公开的 MOTIS 路由 API。官方服务器也可能先用 Google 地图查询日本公交，这时标注 Google Maps。公交数据来自各运营方和社区公开的时刻表，许可各不相同；界面标注「公共交通数据：Transitous 及其开放数据来源 · transitous.org」。使用方式见 [Transitous 沟通记录](docs/TRANSITOUS_CONTACT_RECORD.md)。
- 中国大陆可选的网络定位使用[百度定位 Android SDK](https://lbsyun.baidu.com/docs/android/android-locsdk/index) `BaiduMapSDK_Location:9.7.0`。两项 SDK 由百度地图开放平台提供，受其[服务条款](https://lbsyun.baidu.com/docs/pcsa/law/open/law)和[隐私政策](https://lbsyun.baidu.com/docs/pcsa/compliance/openprivacy)约束。
- 中国大陆公交候车卡的到站预测来自「车来了」（`web.chelaile.net.cn`）。手机直接查询，未匹配到唯一方向和站序时不展示预测。网页服务可能变更或停用。
- 外部跳转由用户选择已安装的地图应用。旧版官方后端在过渡期内仍可能为旧版提供[高德 Web 路线](https://lbs.amap.com/api/webservice/summary/)。
- 其他地区的路线矩阵、道路路线与公共交通使用 [Google Routes API](https://developers.google.com/maps/documentation/routes)，界面保留 Google 署名。
- 日本车站的位置：© [OpenStreetMap](https://www.openstreetmap.org/copyright) 贡献者，按 [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/) 提供。整理后的表只在服务器上用，就是仓库里的 `backend/src/routing/japan-stations.ts`，生成方法见 `backend/tools/build-japan-stations.mjs`。

## 其他服务与数据

- 匿名鉴权与可选遥测：[Firebase Authentication、Analytics 与 Crashlytics](https://firebase.google.com/)。Analytics 和 Crashlytics 在本应用中默认关闭，分别取得用户同意后启用。
- 动漫元数据和作品之间的关联：[Bangumi API](https://bangumi.github.io/api/)。
- 巡礼点与截图：[Anitabi API](https://github.com/anitabi/anitabi.cn-document/blob/main/api.md)，仅用于非商业用途；数据采用 CC BY-NC-SA 4.0。应用保留截图的 `origin` 与 `originURL`，只缓存用户实际访问的数据。
- 日本国界判定：[Natural Earth](https://www.naturalearthdata.com/) 1:10m Admin-0 Countries v5.1.1。随包携带从该固定版本提取的日本 MultiPolygon；Natural Earth 地图数据属于公共领域，具体来源与校验值见资产目录内的 `NOTICE.txt`。中国地区判定使用另行审核的地区数据，见 [地区数据来源记录](docs/REGION_DATA_PROVENANCE_v0.2.5.md)。
- 服务端运行时与依赖：Node.js、Fastify、SQLite 及其依赖分别遵守各自开源许可证。

Mapbox、Google、高德、百度、车来了、Transitous、Firebase、Bangumi、Anitabi 及其他第三方服务均为独立服务，不由本项目运营，也不由本项目保证可用性。详见 [隐私说明](PRIVACY.md)。
