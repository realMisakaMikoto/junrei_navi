# 第三方服务、SDK、数据与署名

本项目自有代码采用 GPL-3.0-or-later，并附 `LICENSE` 末尾所载的窄范围链接例外。例外原文仍点名 Google Navigation SDK、Firebase Android SDK 和高德 Android 3D 地图 SDK；从 v0.4 起 APK 只链接其中的 Firebase Android SDK，不再包含另外两个。该例外不改变任何第三方组件、服务或数据的许可与条款。

## 地图

- 在线底图使用 [Mapbox](https://www.mapbox.com/) 矢量瓦片 `mapbox-streets-v8` 和相应字体与图标。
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

- 中国大陆路线、公交与坐标转换：[高德 Web 服务 API](https://lbs.amap.com/api/webservice/summary/)。服务端（用自己的 Key 时是手机）把结果从 GCJ-02 换算为 WGS-84，界面标注「路线来自高德地图」。
- 日本公共交通：[Transitous](https://transitous.org/)，使用其公开的 MOTIS 路由 API。官方服务器也可能先用 Google 地图查询日本公交，这时标注 Google Maps。公交数据来自各运营方和社区公开的时刻表，许可各不相同；界面标注「公共交通数据：Transitous 及其开放数据来源 · transitous.org」。使用方式见 [Transitous 沟通记录](docs/TRANSITOUS_CONTACT_RECORD.md)。
- 官方模式下，手机直接向[百度地图](https://map.baidu.com/)查询国内道路及公交路线，界面标注「路线来自百度地图」。
- 中国大陆公交候车卡的到站预测来自「车来了」（`web.chelaile.net.cn`）。手机直接查询，未匹配到唯一方向和站序时不展示预测。网页服务可能变更或停用。
- 其他地区的路线矩阵、道路路线与公共交通：[Google Routes API](https://developers.google.com/maps/documentation/routes)。界面保留 Google 署名。
- 日本车站的位置：© [OpenStreetMap](https://www.openstreetmap.org/copyright) 贡献者，按 [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/) 提供。整理后的表只在服务器上用，就是仓库里的 `backend/src/routing/japan-stations.ts`，生成方法见 `backend/tools/build-japan-stations.mjs`。

## 其他服务与数据

- 匿名鉴权与可选遥测：[Firebase Authentication、Analytics 与 Crashlytics](https://firebase.google.com/)。Analytics 和 Crashlytics 在本应用中默认关闭，分别取得用户同意后启用。
- 动漫元数据和作品之间的关联：[Bangumi API](https://bangumi.github.io/api/)。
- 巡礼点与截图：[Anitabi API](https://github.com/anitabi/anitabi.cn-document/blob/main/api.md)，仅用于非商业用途；数据采用 CC BY-NC-SA 4.0。应用保留截图的 `origin` 与 `originURL`，只缓存用户实际访问的数据。
- 日本国界判定：[Natural Earth](https://www.naturalearthdata.com/) 1:10m Admin-0 Countries v5.1.1。随包携带从该固定版本提取的日本 MultiPolygon；Natural Earth 地图数据属于公共领域，具体来源与校验值见资产目录内的 `NOTICE.txt`。中国地区判定使用另行审核的地区数据，见 [地区数据来源记录](docs/REGION_DATA_PROVENANCE_v0.2.5.md)。
- 服务端运行时与依赖：Node.js、Fastify、SQLite 及其依赖分别遵守各自开源许可证。

Mapbox、Google、高德、百度、车来了、Transitous、Firebase、Bangumi、Anitabi 及其他第三方服务均为独立服务，不由本项目运营，也不由本项目保证可用性。详见 [隐私说明](PRIVACY.md)。
