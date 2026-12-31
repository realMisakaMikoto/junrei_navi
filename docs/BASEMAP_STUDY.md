# 上海街道切换离线实验记录

本文保留当时的离线结果。实际联网与路线绘制限制见[后续独立包记录](BASEMAP_LIVE.md)。

2026-12-31，巡礼手帳 Android。开始时 HEAD 为 `b48cf1ddc8be6f86f7b68d56049dc1a47f2050e2`，已有未提交的 v0.6.12 导航和手帳工作。实施中这些改动进入 `4578146ef29cd61e6b7c8d5177c94863da280198`。该提交和 #129 合并后的 `c1eff39cca194eff36461ed284cd040a7aae8140` 具有相同的源码树。以合并提交为基线复测，保留新的 `NavigationStopTaps` 和 `NavigationFrames`。本文保留 v0.6.12 的 P0 至 P2 结果，后续进展见 [v0.6.13 业务页实验](BASEMAP_PAGES.md)。

**结论**　普通版本的首页、路线、跟随和悬浮图仍使用原路径。独立包的实验默认关闭。P0 证明应用能够引入不在原步骤里的连线。P1 通过离线模型和状态机验证。P2 可以运行自建样例，百度原生实现只完成编译和静态核对，未获准联网。当时尚未接入业务页。

## 1　路口错位能否靠更换底图改善

**已验证**　有两类偏差会在绘制之前产生。把相同的处理后折线换到另一张底图，这两类新增边仍然存在。现场错位的来源和换图改善幅度均无法从自建样本推出。

合成夹具采用相距 0.00009 纬度的两条平行线，按应用球面距离约为 10.008 米。这个距离是测试输入，和用户报告的两条 Anitabi 记录无关。横向误差指垂直于指定自建路段的偏离。错侧按一段本来不该跨越中线的线形是否出现跨越计数。对没有连续路面真值的断口只计新增边，不把它算作现场过街。

| 合成组 | 样本数 | 第一次出现差异的环节 | 横向偏离或新增长度 | 错侧与转向 |
| --- | ---: | --- | --- | --- |
| 完整线形、同侧、入口有效 | 1 步 | 无额外补点 | 0 | 错侧 0，保留原线 |
| 两个有效 waypoint，入口偏到对侧 | 1 步 | `roadShape`，标称 22 m，约 19.97 m 的原线加上 10.01 m 仍小于 31.4 m 的长度上限 | 横向 10.008 m，首点也随入口改变 | 错侧 1。把标称改成 20 m 就拒绝同一个入口 |
| 单 waypoint，出口在对侧 | 1 步 | `roadShape`，标称 5 m 仍允许 11 m | 横向 10.008 m | 自建预期不应确定过街，原实现画出跨线 1 次。无第二步判转向 |
| 相邻平行步，中间缺一段 | 2 步、1 个断口 | `sdkLeg` 合并时去掉连续重复点，未保留断口 | 两步各约 19.97 m，合并后多 10.008 m | 新增连接 1 条。原始两步都向东，`roadTurn` 产出右转。无可靠通行证据 |
| 折返 | 2 步 | 无 | 0 | 错侧 0，保留 A → B → A，进度切在返程 |
| 无几何、单点未补足 | 各 1 步 | `sdkLeg` 拒绝非零步骤 | 无可用几何 | 不生成通行指令。仅有顺序的 UI 用虚线，同坐标端点不画线 |
| E5 与服务吸附点模拟 | 1 次查询、2 步、3 顶点 | 用自建的不同请求点和路网点检查模型，再由 `PolylineEncoder` 取整 | 东西向路段横向最大 0.534 m，南北向 0.466 m，二维最大 0.709 m | 错侧 0，左转保留。两个步骤首点分别验证，原始起终点仍独立 |
| 相距约 10 m 和完全重叠 | 3 个独立 ID、5 次点击 | 比较 24 dp 半径内的屏幕距离与图层次序 | 没有改写业务点 | 5 次命中列表均符合预期，重叠组可分别访问 |

实验的 `WalkingEvidence.stroke()` 对已有完整 waypoint 的步骤只画原来那段，逐步绘制，不跨断口。单点补出的线最多作虚线提示。缺少几何时不补行程端点。此处只验证了绘制候选，未改变正式算路结果、进度、播报、定位或到达规则。即使渲染改为分段，路网中断时能否引导仍需单独判定。

**显示与位置要分开看。** 在夹具纬度、平视及发现页逻辑缩放下，相距约 10 m 的两点在 z13、15、17、19 分别相隔 0.61、2.45、9.81、39.24 dp。普通线宽参数为 5，已走 4，待走 7。按 5 dp 的示意宽度，z15 的半线宽已能碰到另一侧，中心线仍可能正确。这是平面投影和线宽模型，原生设备上需复核像素比例、画笔和路缘。没有把它当作实拍画面。

**待真机与现场。** 田子坊外围、江滨路酒店附近和开阔对照路口各 0 份有效现场样本。改善、持平、退化暂无可计样本，三处均无法判断，现场横向误差、错侧次数和转向变化均未测。没有用两条疑似同机位的差值做校准，保留各自 ID 和坐标。

真实复核只在独立许可和费用边界满足后进行。按匿名路口和道路侧别记录同一次查询，先在内存比较 SDK 原始步骤 B 和应用处理线 C，再用获准的 A 路径核对。未经跨源批准，A 与其他底图只比较自有控制点。无可靠现场坐标时只记录左右侧和相对差异。不存响应、轨迹、底图截图、定位或密钥。现行检索的 `GeoPoint.node()` 和 `LatLng.wgs84()` 使用项目既有 `Bd09` 近似变换，其与供应商转换的差异及许可仍待确认。

## 2　往返能否留在刚才看的街区

**已验证（自建数据）**　样例的业务状态持有 WGS-84 相机。平移、双指缩放、旋转和惯性先更新相机，按照完整地图的请求包络做判定，再决定哪张图可以收到命令。半屏卡和系统栏只影响视觉中心。选中镜头可见时用原坐标和 ID，否则用内容中心。每个方向以锚点附近东西、南北各一对自有控制点验证局部比例和残差。跟随锚点仅测模型。未启用空白取点和倾斜切入，真实百度试验只允许正北平视。

| 对照 | 每方向样本 | 锚点 P95 | 周边最大残差的 P95 | 局部比例相对误差 P95 |
| --- | ---: | ---: | ---: | ---: |
| 浮点屏幕投影模型 | 50 | 0 dp | 0 dp | 0.00015% |
| 整数屏幕投影模型 | 50 | 0.1095 dp | 0.1958 dp | 0.2053% |
| 真机 MapLibre ↔ 百度 | 0 | 待测 | 待测 | 待测 |

两行模型来自 `BusinessCameraTest` 的同一批 20 次静止和 30 次移动旋转往返，取最近秩 P95。静止 20 次后业务锚点累计变化 0 dp，原因是始终保留原始业务坐标。这里没有测量百度的坐标变换、图幅或实际屏幕。另用两套假适配器验证初始偏差 12 dp、缩放比例偏差 18% 的校正、连续五次接近一屏的平移、无选中点、绕指尖缩放、半屏变化及状态恢复。缩回读取平移后的中心。外国或港澳台目标、模拟边界甩动均未向街道假引擎发送越界命令。50 次切换往返的生命周期测试总计创建 101 个视图，页面关闭后释放 101 个。

**已验证（故障）**　全图留白、旧相机、过期帧和未装好图层不能提交。200 ms 静置、3 s 超时和 30 s 抑制期用假时钟验证。手势打断、同帧撤回、退后台、主题或尺寸变化、复用旧回调、关闭后回调、失去覆盖和不允许两图同挂分别测试。选中 ID、卡片和本地搜索草稿保存在页面。这个样例只有一个自建镜头和短步行线，没有引入路线检索、网络定位、语音、到站或行程写入操作。真实业务页面的筛选、导航进度和重复请求仍需 P3、P4 验证。

**待供应商确认、待真机**　没有可批准真实请求的 `ReviewedTrial` 实现。送入 SDK 前检查的闭合视口与预取网格不是同一概念。设备上的真实越界请求数、账单、冷热耗时和失败率、无内容帧、帧时间、Java / native 内存及 PSS 均无百度实测数据。没有启用新的收费服务。正式版未包含实验视图，不改变离线包和原来的全球地图选择。

### 单独的模拟器回归

**已验证**　全新临时 Android 8.0 x86_64 模拟器，1080 × 1920、420 dpi，宿主显卡，OpenGL ES 3.1，默认动画。普通包和独立包分别安装各自的测试组件，未连接或修改个人手机。全球图使用真实 MapLibre 纹理视图和内存样式，街道图使用自建离线视图。没有百度地图 SDK 渲染或瓦片服务参与。测试明确检查独立包没有联网和定位权限。

| 最终版本交接方向 | 首次挂载 | 50 次热切换 P95 / 最慢 | 锚点 P95 | 周边残差 P95 | 局部比例误差 P95 |
| --- | ---: | ---: | ---: | ---: | ---: |
| MapLibre → 自建街道 | 24 ms | 45 / 49 ms | 0.555 dp | 0.190 dp | 0.2984% |
| 自建街道 → MapLibre | 331 ms | 240 / 275 ms | 0.404 dp | 0.404 dp | 0.00015% |

首次挂载按每个引擎在该页面第一次创建计，非进程冷启动。耗时从满足静置条件后开始挂载，直到屏幕锚点、比例、图层、相机和完整帧通过后切交互权。50 轮共 100 次热切换，超时 0，宿主没有活动图层的绘制次数 0。计数无法识别纹理内部的空白。初始两次挂载也计入后，关闭页面共创建和释放各 102 个视图。单页稳态只有 1 个。此前一轮与构建并行时返回全球图最慢 1,443 ms，P95 为 525 ms。单独复测旧图保留修正前为 203 ms。样本没有控制主机负载，不据此比较实际引擎性能。

最终窗口采到 1,486 帧，P95 为 58.81 ms，超过 16.67 ms 的有 505 帧（34.0%），丢失报告 0。此为应用窗口帧耗时，不能代表地图纹理帧率。切换延迟达到了样例目标，流畅度仍有问题。每次就绪后各采样一次内存，单位为 KiB。没有对真机上的长期泄漏作结论。

| 100 个样本 | 首个 | 峰值 | 最后 20 个均值 | 末个 |
| --- | ---: | ---: | ---: | ---: |
| PSS | 212830 | 245647 | 233382 | 232861 |
| Java 已用堆 | 24218 | 29599 | 26394 | 25697 |
| native 已分配堆 | 31897 | 42736 | 35144 | 31381 |

**失败与复测**　初次模拟器只报告 OpenGL ES 2.0，普通地图测试失败 21 项。按仓库的 `-feature GLESDynamicVersion` 启动，核实设备能力为 3.1 后，同一批 21 项全部通过。保留原来的 OpenGL 3.0 最低要求。离线实验的 5 项仪器测试均通过，包括来源按钮与卡片边距、镜头点击和连续平移、状态恢复、直搜日本和撤回、超时与打断、50 次往返。视觉内容、真实震动与误开、后台实测和禁用系统动画下的结果仍需单独验收。

## 3　实现位置和自动验证

| 文件或目录 | 用途 |
| --- | --- |
| `BaiduSdkRoutesTest.kt`、`RouteMapLayers.kt`、`StreetDrawingTest.kt` | 定位首个错误边和 E5 量化影响，复用正式的折线、虚线与进度切分逻辑 |
| `app/src/basemapCore`、`app/src/testDebug` | 两套假引擎、业务相机、策略、几何、时序和合成步行数据。普通包只在单元测试编译这些类 |
| `app/src/basemap`、`MapLibreMapView.kt` | 独立单页、手势、绘制、来源点按和原生视图实现。普通页面只开放既有来源辅助函数给实验复用 |
| `AppContainer.kt`、`BaiduAndroidSearch.kt`、`AndroidBaiduInitializer.kt`、`BaiduSdkSession.kt`、`BaiduRouteConsent.kt`、`AppSettingsStore.kt` | 串行初始化、BD09LL、用途授权和分别撤回，定位生命周期独立。并发与迟到回调见 `BaiduSdkSessionTest.kt` |
| `app/build.gradle.kts`、`app/src/online`、`TelemetryConsentController.kt` | 普通包保留原 Firebase 运行时，实验包移除联网、定位和自动初始化，使用空遥测实现 |
| `app/src/testBasemap`、`app/src/androidTestBasemap`、`TestAnitabiRunner.kt`、`BaiduSdkLiveTest.kt` | 离线页面回放、仪器测试和统计。禁止实验包进入已有的在线测试 |
| `.github/scripts/audit-baidu-sdk.py` 及其测试 | 校验包名、角色、权限、SDK 类、原生库 ABI、区域文件和初始化入口。默认按正式包严格审计 |

**已验证**　JDK 17，Android SDK 37，Build-Tools 37.0.0，仓库 Wrapper。初始含并行改动的工作树有 2,876 项普通单测通过。第一笔提交 `d21f035f` 只在普通 Debug 单测引入 JTS，不引入百度 Map。最终本机有原路线政策区域文件，完整 SHA-256 与[来源记录](REGION_DATA_PROVENANCE_v0.2.5.md)匹配，没有因缺资产跳过的本机单测。该资产的许可与精度不能推定适用于请求视口。

| 验证 | 通过 | 失败 | 跳过 |
| --- | ---: | ---: | ---: |
| 普通 Debug 单测 | 2913 | 0 | 0 |
| 实验单测，含同一批常规测试和 5 项 Robolectric | 2918 | 0 | 0 |
| 普通地图仪器测试，含另两个原生地图和适配器类 | 36 | 0 | 0 |
| 实验仪器测试，含往返压力项 | 5 | 0 | 0 |
| 百度 APK 审计脚本测试 | 8 | 0 | 0 |
| 发现页审计、变更分组、后端兼容与其他脚本测试 | 96 | 0 | 0 |
| 仅 Linux 的 APK 角色脚本测试，在 Windows 按脚本跳过 | 0 | 0 | 9 |

两种变体均覆盖 `BaiduSdkRoutesTest` 14 项、`BaiduSdkSessionTest` 5 项、`StreetDrawingTest` 3 项、`RouteLookTest` 6 项、`TerritoryRegionClassifierTest` 8 项、`NearshoreTest` 4 项和 `ui.discovery` 369 项。测试数不跨变体相加。普通、实验及 Release Lint 各 0 错误、55 个警告和 1 个提示。既有 SDK 在隔离 R8 压缩检查中仍报告缺少栈映射表的警告。没有上传映射文件。

普通与实验均锁定 MapLibre Native OpenGL 13.0.2，百度 Search 9.0.4、Location 9.7.0、base 9.0.4、common 1.0.43。实验独有 Map 与 Util 9.0.4。官方 `CoordinateConverter` 位于 Util。无导航 SDK。Debug APK 约 107 MiB，实验 APK 约 200 MiB，以该次增量产物为准，均不可发布。两种 APK 和各自仪器组件的包名、调试签名一致性、Manifest、DEX 及普通／实验角色按用途核对。两份应用 APK 的 `zipalign -c -P 16 4` 均通过，四个 ABI 的原生库文件总数分别为 36 和 40。新增地图库四份均满足 16 KiB ELF 对齐。既有 32 位的 `libc++_shared.so` 和 `libmaplibre.so` 为 4 KiB，64 位库检查通过。[16 KiB 页设备运行](https://developer.android.com/guide/practices/page-sizes)仍待验证。两份调试 APK 的五个既有建连超时调用均为 1,100 ms，没有扩大插桩。

独立包没有已验证的专用 AK、后台费用约束、视口资产或真实缩放曲线。未连接配对真机。没有测量线上请求量、入账金额、跨源真实路线、双栈网络和真实 SDK 的全局隐私撤回，不能把本轮数据外推为可上线能力。

## 4　复现与设备入口

按[构建说明](BUILD.md#独立的地图切换样例)构建普通、独立包及对应测试组件。先查依赖，未加项目属性时不注册实验变体。

```powershell
git status --short
git rev-parse HEAD
.\gradlew.bat :app:dependencies --configuration debugRuntimeClasspath
.\gradlew.bat :app:dependencyInsight --configuration debugRuntimeClasspath --dependency com.baidu.lbsyun
.\gradlew.bat -PANITABI_BASEMAP_LAB=true :app:dependencies --configuration basemapRuntimeClasspath
.\gradlew.bat -PANITABI_BASEMAP_LAB=true :app:dependencyInsight --configuration basemapRuntimeClasspath --dependency com.baidu.lbsyun
.\gradlew.bat :app:lintRelease
.\gradlew.bat :app:minifyReleaseWithR8 -x :app:uploadCrashlyticsMappingFileRelease
```

实验数据在单元测试 XML 的 `SYNTHETIC_CAMERA` 行和仪器输出的 `BASEMAP_SYNTHETIC` 行。只保留聚合值。实验开关默认关闭，关闭时销毁候选及街道图，按当前业务相机回到允许的概览。构建时去掉 `-PANITABI_BASEMAP_LAB=true` 即移除实验入口、街道适配器及依赖。

在个人手机上只按[已配对无线设备约定](BAIDU_SDK_MIGRATION.md)操作。下列占位符替换为已唯一核实的无线目标。先确认两个 APK 都使用同一份本机调试证书，已装独立包的签名必须匹配。无配对目标、签名不同或设备不明确时停下。不要授予定位权限、安装普通包、批量运行所有测试、清数据或卸载。当前不含真实百度试验许可。

```powershell
adb -s WIRELESS_SERIAL install -r app/build/outputs/apk/basemap/app-basemap.apk
adb -s WIRELESS_SERIAL install -r app/build/outputs/apk/androidTest/basemap/app-basemap-androidTest.apk
adb -s WIRELESS_SERIAL shell am instrument --user 0 -w -e basemapCycles 50 -e class cn.anitabi.navigator.ui.basemap.BasemapHandoffInstrumentedTest cn.anitabi.navigator.baidutest.test/cn.anitabi.navigator.TestAnitabiRunner
```

不传 `-e basemapCycles 50` 会跳过压力项。五个普通回归类只在单独的发布测试环境执行，包名为 `cn.anitabi.navigator.test`。包括 `ui.map.RouteMapInstrumentedTest` 及 `ui.discovery.map` 下的 `DiscoveryNativeTapInstrumentedTest`、`DiscoveryNativeViewportSelectionInstrumentedTest`、`DiscoveryCameraFlightNativeTest` 和 `DiscoveryUserLocationNativeInstrumentedTest`。

真机验收需在同一设备、主题、负载与网络下与原版对照。每方向至少 30 次热交接，首帧 P95 目标 800 ms，锚点与局部比例 P95 目标分别为 8 dp 和 5%，静止 20 次累计目标为 12 dp。50 次往返中反复前后台、禁用系统动画另测。逐项核对实际图像内容、首次与最慢交接、超时率、帧耗时、内存趋势、存活监听、导航与费用变化。真机确认前不把这些目标写成验收结论。

## 5　授权、费用及上线边界

**待供应商确认**　以下核对截至 2026-12-31，须与实际订单、发行范围、地图审核和授权材料逐项比对。未进入生产控制台修改配置，也没有用测试调用来探测账单。

- [百度海外地图说明](https://lbsyun.baidu.com/docs/android/androidsdk/guide/create-map/showmap/abroad)说明境外底图可直接访问并按网格请求计费。未开通境外 POI 不能证明底图禁用。仅靠 [地图事件](https://lbsyun.baidu.com/docs/android/androidsdk/guide/interaction/event)、[状态与留白](https://lbsyun.baidu.com/docs/android/androidsdk/guide/interaction/method) 或加载完成后使用的 [setMapStatusLimits](https://lbsyun.baidu.com/docs/android/androidsdk/theupdatelog) 无法确认构造首帧、预取和惯性期间的请求上界。尚无可用的后台硬限额或境外禁用凭据。
- [百度服务条款](https://lbsyun.baidu.com/docs/pcsa/law/open/law)第 2.3、3.3、3.5、6.6、7、11.6 条涉及配额、内容展示、审核、署名、隐私和境外最终用户等。需核实境外用户书面通知及决定、两图互斥或短时同挂、第三方路线显示、自定义导航、悬浮图、缓存和离线。既有百度路线在全球图上显示的授权另行复核。[Gradle 接入](https://lbsyun.baidu.com/docs/android/androidsdk/guide/create-project/androidstudio)与 Google 渠道分别确认，按[隐私自查](https://lbsyun.baidu.com/docs/pcsa/compliance/inspectionguide)复核各用途，结合 [LICENSE](../LICENSE) 复核分发许可。实验 APK 不作为正式附件。
- [百度坐标转换](https://lbsyun.baidu.com/docs/android/androidsdk/guide/tool/coordinate)要求用 SDK 的转换方法。[Web 转换服务](https://lbsyun.baidu.com/faq/details?id=2282&title=2513)不支持转回 GPS。百度候选只从自有 WGS-84 点正向转换到适配器私有的 BD09LL 类型，不用原路线逆算重建浏览位置。原生控件、回调和坐标以锁定依赖的编译与设备表现为准，另见 [MapLibre Android API](https://maplibre.org/maplibre-native/android/api/)。
- 从 [Mapbox 产品条款入口](https://www.mapbox.com/legal/product-terms)核对了 2026-10-20 的[通用版](https://cdn.prod.website-files.com/609ed46055e27a02ffc0749b/6ad79764a359d21b46049ea4_Mapbox%20Product%20Terms%20%28October%2020%2C%202026%29.pdf)及[日本版](https://cdn.prod.website-files.com/609ed46055e27a02ffc0749b/6ad797ac5537d9e5d213d606_Japan%20Product%20Terms%20%28October%2020%2C%202026%29.pdf)。两份第 2.3 条（第 6 页）均限制中国大陆境内最终用户访问使用 Mapbox Maps 的应用，境外用户查看中国区域另有规定。服务对象和当前视口是两项独立条件。实际主体、地区协议、订单和例外需另核。第 1.4、1.9、2.8 条还涉及标志、反馈、查询及缓存。复核全球概览、回退、离线和 `GlanceMap` 的独立快照请求。
- [Streets v8](https://docs.mapbox.com/data/tilesets/reference/mapbox-streets-v8/) 的 CN worldview 不代表地图通过审核。结合[《地图管理条例》](https://xzfg.moj.gov.cn/front/law/detail?LawID=421)复核实际审核和备案要求。当前普通应用未绘制 Mapbox 字标，需按[署名指南](https://docs.mapbox.com/help/dive-deeper/attribution/)逐图复核标志、文字、反馈和链接。实验的 MapLibre 标志及来源按钮只验证自建图上的交互。百度标志和审图信息另做真机核对。[Vector Tiles API](https://docs.mapbox.com/api/maps/vector-tiles/)按瓦片请求核账，没有月活降费结论。
