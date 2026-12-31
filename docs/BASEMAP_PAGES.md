# 业务页地图切换实测 · v0.6.13

2026-12-31。以 v0.6.12 的 `4275fd81aeb77ad3ee147efc81639e5fbe7e072e` 为基线。普通包版本码 45，保留原有的 MapLibre 数据源选择、街区下载、算路服务、定位和到达判断。独立包 `cn.anitabi.navigator.baidutest` 的业务页使用原生 MapLibre 纹理、自建街道模拟器和自建上海行程。总开关初始关闭。它没有联网和定位权限，不能用配置打开真实百度底图。

## 1　路口偏差

[三组现场对照和全部合成样本](BASEMAP_STUDY.md#1路口错位能否靠更换底图改善)的结论未变。入口偏侧、单 waypoint 出口偏侧各 1 例，`roadShape` 都补出约 10.008 米的跨侧线。另有 1 处步骤断口在合并时多出约 10.008 米和一次右转。E5 的 3 个自建顶点最大二维差为 0.709 米，转向不变。换底图无法删除已经多出的边。业务页共享的绘制描述保留既有的分段、进度和缺失几何时的虚线。正式路线没有采用未经现场验证的补点改法。

**待现场和供应商确认**　田子坊外围、江滨路酒店附近、开阔路口各 0 份有效现场真值，3 处均无法判断改善、持平或退化。没有把两个疑似同机位的点当作校准依据。没有改写 Anitabi ID 或坐标。只有在明确展示、转换、请求范围及费用约束后，才能在内存中拿同一次查询的原始步骤与处理后折线做真实对照。

## 2　改动及其作用

| 位置 | 用途 |
| --- | --- |
| `ui/map/RouteCamera.kt`、`RouteLook.kt`、`MapLibreRouteCamera.kt`、`GuidanceCamera.kt` | 保存 WGS-84 目标和比例，读旧五字段及带版本的六字段。业务层共用步行跟随、回正和朝向插值。原生相机留在 MapLibre 内。 |
| `RouteMap.kt`、`RouteMapHost.kt`、`RouteDrawing.kt`、`RouteMapLayers.kt` | 规划、已保存行程、日程和导航沿用同一入口。两边绘制同一份已走、待走、后续、公交、编号、定位与精度圈描述。未改变 Room 路线格式。 |
| `StopProjection.kt`、`NavigationStopTaps.kt`、`NavigationRoute.kt`、`DaySheet.kt`、`DayMarkers.kt`、`SheetScaffold.kt` | 按同一版投影处理编号和 24 dp 命中。日程只绘一组编号。图库、选中 ID 和卡片留在页面。等待卡片稳定。半开日程按真实可见区域取景。 |
| `navigation/GlanceWindow.kt` | 独立包的小窗只显示方向、距离和文字，不创建 MapSnapshotter。普通包沿用原有小窗。 |
| `ui/discovery/map/` 下的 `DiscoveryMapHost`、`DiscoveryMapState`、`DiscoveryMap`、两份适配器契约与实现、`DiscoveryDotFrame`、`DiscoveryMapTaps`、`DiscoveryMapViewport`、`DiscoveryMapCamera`、`DiscoveryFlightRunner` 及 `ui/map/MapLibreMapView.kt` | 视图创建和样式就绪归渲染端。页面持有筛选后的索引、全图快照、已消费命令和最新相机。旧视图、动画和选区结果失效。全球图保留矢量瓦片，密集点击检查全部候选。 |
| `src/basemapCore` 下的 `BasemapCamera`、`BasemapPolicy`、`PageCameras`、`StreetDots`、`SwitchCoordinator` | 独立场景许可、同一路段跟随锁、路线尺度、全视图覆盖前置检查、分批投影和静置期限。普通应用不编入这些类。 |
| `src/basemap` 的 `BasemapActivity`、`StudyPages`、`StudyTrips`、`StudyBook`、`StudyData`、`PageRuntime` | 业务入口、逐项开关、演示同意、自建素材、内存 Room 以及独立包缓存里的演示日程。手动前进才改变演示的导航进度。 |
| 同目录的 `RoutePages`、`RoutePageOverlay`、`PagePaint`、`DiscoveryPages`、`PageDiscoveryAdapter`、`DiscoveryPageOverlay` | 编号、路线、镜头和图层绘制。街道端按可见区加边距查询，绘制、碰撞、点击和选区复用同一帧。无底图截图能力。空白选点和倾斜强制使用全球图。 |
| 同目录的 `SampleController`、`SampleDeck`、`SampleSurfaces`、`LabGestures`、`GlobalSurface`、`BaiduStreetSurface` | 每页独立交接、加载撤销、单一手势所有者、首帧和来源控件。真实百度实现仅编译，当前无真实许可入口。 |
| `app/build.gradle.kts`、`android-ci.yml`、`audit-baidu-sdk.py` 及其单测 | 限定场景、审计包角色和权限。CI 构建、测试和审计独立包，不上传独立包。 |
| `src/test`、`testDebug`、`testBasemap`、`androidTest`、`androidTestBasemap` | 路线相机与图层、批量命中、选区、命令、撤回、悬浮窗和实机交接。 |
| README、隐私说明、NOTICE、构建说明、地图契约、发布检查清单、版本说明和 `site/content.json` | 区分普通包与独立包，保持下载、校验和回退入口一致。 |

## 3　复现与关闭

按[独立构建说明](BUILD.md#独立的地图切换样例)用 JDK 17、Android SDK 37、Build-Tools 37.0.0 和仓库 Wrapper 构建。路线预览与日程、步行跟随、发现页、骑行平视、驾车平视、公交分别对应 `WALK_PREVIEW`、`WALK_FOLLOW`、`DISCOVERY`、`CYCLE`、`DRIVE`、`TRANSIT`。只有本地构建允许的场景才能开启。已检查仅允许步行两项、空列表全部关闭、非法场景拒绝构建及默认六项。普通构建的任务列表没有 `assembleBasemap`。

1. 在独立包点「业务页」。步行预览里打开总开关，首次停稳后同意演示。拖动地图，关闭开关，再打开。选择「已保存行程」和「日程」核对卡片和重叠编号。
2. 在「步行跟随」看全程、回到跟随、前进两次，点同坐标编号，放大并翻到下一张。关闭开关，检查卡片里的镜头和站次。骑行、驾车和公交从「选项」逐项开。骑驾切到倾斜时观察回退。
3. 在「发现」从东亚转到田子坊，拖动、筛选、加入草稿，直接选下北泽或沼津。查看参考图，点按放大、长按打开地点、在图上起拖平移。地图切换不增加返回栈层级。
4. 「选项」可模拟街道超时、重试、切换主题或撤回。在上方关闭总开关会释放街道视图及候选，按当前业务位置回到概览。构建时去掉 `-PANITABI_BASEMAP_LAB=true` 可完全去除实验入口与新增 SDK。正式包的回退须修复后用同一签名和更高版本码覆盖安装，保留用户数据。

[无线设备约定](BASEMAP_STUDY.md#4复现与设备入口)同样适用。单独核对设备、用户、已装独立包和两个待装 APK 的签名后才覆盖安装独立包。个人手机仅按类运行下面的离线测试。不使用批量部署、清数据、自动授权或系统设置修改。

```powershell
$runner = 'cn.anitabi.navigator.baidutest.test/cn.anitabi.navigator.TestAnitabiRunner'
adb -s WIRELESS_SERIAL shell am instrument --user 0 -w -e class cn.anitabi.navigator.ui.basemap.BusinessPagesInstrumentedTest $runner
adb -s WIRELESS_SERIAL shell am instrument --user 0 -w -e class cn.anitabi.navigator.ui.basemap.DiscoveryHandoffInstrumentedTest $runner
adb -s WIRELESS_SERIAL shell am instrument --user 0 -w -e basemapCycles 50 -e class cn.anitabi.navigator.ui.basemap.BasemapHandoffInstrumentedTest $runner
```

## 4　交接与故障证据

**已验证，离线组合。** Android 17 真机（API 37、arm64）和 Android 8 模拟器（API 26、x86_64、GLES 3.1）均为 MapLibre 纹理与本地模拟街道交接。每端各 50 次往返，每方向各 50 次热切换。下表从满足静置条件起计至提交可交互视图。首挂指本页首次创建，不包含进程冷启动。锚点和周边控制点均为 P95，比例为局部米/像素的相对变化。

| 设备与交接目标 | 首挂 ms | 热 P95 / 最慢 ms | 锚点 / 周边 dp | 比例变化 |
| --- | ---: | ---: | ---: | ---: |
| 真机 → 全球图 | 87 | 82 / 89 | 0.086 / 0.086 | 0.00015% |
| 真机 → 模拟街道 | 25 | 29 / 30 | 0.086 / 0.0001 | 0.00014% |
| 模拟器 → 全球图 | 318 | 177 / 253 | 0.404 / 0.404 | 0.00015% |
| 模拟器 → 模拟街道 | 26 | 28 / 41 | 0.555 / 0.190 | 0.2984% |

每台设备的常规热交接失败 0/100，宿主无活动地图的绘制次数为 0，各创建并释放 102 个视图。窗口统计如下。报告丢失与画面丢帧分开统计，16.67 ms 为固定参照，未取得纹理实际帧率。模拟器不能代替手机性能。

| 窗口指标 | 真机 | 模拟器 |
| --- | ---: | ---: |
| 收集帧数 / 丢失报告 | 3046 / 108 | 1543 / 0 |
| 窗口帧耗时 P95 | 12.11 ms | 41.64 ms |
| 超过 16.67 ms | 42（1.38%） | 285（18.47%） |

每端收集 100 个内存样本。单位 KiB。单次未见 OOM，末尾均值高于开头的项目仍要做更长时间、相同负载下的回归。

| 内存 | 首样本 | 峰值 | 末 20 次均值 | 末样本 |
| --- | ---: | ---: | ---: | ---: |
| 真机 PSS | 437435 | 546479 | 450686 | 442099 |
| 真机 Java 堆 | 44292 | 99005 | 50506 | 61785 |
| 真机 native 堆 | 50895 | 102482 | 61066 | 62392 |
| 模拟器 PSS | 196286 | 237343 | 224806 | 227519 |
| 模拟器 Java 堆 | 24691 | 29777 | 26963 | 24187 |
| 模拟器 native 堆 | 32170 | 43248 | 36582 | 31039 |

- 纯相机模型连续静止 20 次往返后锚点累计位移为 0，另外 30 次含平移与转动。模拟整数投影和浮点投影的锚点 P95 分别为 0.109 dp 和 0 dp。设备测试另测选中与取消、沿街平移、缩回后的新中心、搜索草稿和恢复。
- 每端以 50,000 个自建点验证批量绘制与命中。局部 128 个重叠点均返回，主题和总开关改变后仍复用全图数据快照。普通包单独核对原生矢量点上的 128 个 ID 和从上到下的顺序。
- 发现页验证筛选及草稿保留、旧选区作废、直搜下北泽和沼津、手势打断、图片点按与长按、从图上起拖。海外飞行的街道端相机命令为 0，完成通知为 1。模拟切换不调用算路、语音和位置服务，未采集真实导航服务事件。
- 步行验证看全程与回到跟随、编号和图库翻页、无图提示、已保存行程和日程。切图时保持同一宿主及原站次。故障覆盖超时、同帧撤回、迟到回调、切换中关闭、主题变化和连续暂停恢复。独立小窗在 Robolectric 中反复打开，无快照地图。
- 从独立包启动入口单独走查。首次业务页显示总开关关闭，打开后停稳再提示，同意后进入街道模拟，关闭就回全球图。按一次返回键离开业务页。

**失败与修正。** 真机曾发现半开日程把编号中心遮在卡片上沿以下 61 px。卡片占 76% 高度，叠加高状态栏后触发了为全屏卡片准备的取景逻辑。改为按半开时的实际空间取景，验证编号在卡片外，真实触摸可按顺序打开两个不同 ID。另修复状态标签引发的高度变化、切换计时提前唤醒、过滤后新批次没有刷新选区、来源按钮过于靠边。首次授权测试过早点击被防连点保护拦下，改为等弹窗挂载并经过保护期。复测确认未决定、拒绝和加载中关闭都不会留下街道视图，重新同意和撤回生效。

## 5　构建结果与开放范围

| 验证 | 通过 | 失败 | 跳过 |
| --- | ---: | ---: | ---: |
| 普通 Debug 单测 | 2930 | 0 | 0 |
| 独立包单测（含共用测试） | 2936 | 0 | 0 |
| 普通包 API 26 原生地图 7 个类 | 38 | 0 | 0 |
| 独立包 API 26 仪器测试 | 21 | 0 | 0 |
| 独立包 API 37 真机仪器测试 | 21 | 0 | 0 |
| 百度组件与发现构建审计脚本单测 | 34 | 0 | 0 |
| Windows 下依赖 Linux 的 APK 角色脚本用例 | 0 | 0 | 9 |
| 网站和更新部署脚本 | 14 | 0 | 0 |

普通与独立单测分别包含 `BaiduSdkRoutesTest` 14 项、`BaiduSdkSessionTest` 5 项、`StreetDrawingTest` 4 项、`RouteLookTest` 7 项、`RouteCameraTest` 20 项、`TerritoryRegionClassifierTest` 8 项、`NearshoreTest` 4 项和发现页 375 项。两个变体的共用测试不相加。使用本机经校验的算路资产运行区域测试。它不能授予底图请求许可。9 项 Linux 角色测试由 Android CI 的 verify 作业执行。

普通包的 MapLibre Native OpenGL 13.0.2、百度 Search 9.0.4、Location 9.7.0 保持原版。仅独立包解析 Map 和 Util 9.0.4。普通与独立调试 APK 分别为 36 和 40 份原生库，覆盖四个 ABI。两者通过 Manifest、DEX 和 16 KiB ZIP 对齐检查，全部 64 位库和新增的四份地图库均满足 16 KiB ELF 对齐。已有的 32 位 `libc++_shared.so` 和 `libmaplibre.so` 仍为 4 KiB。既有的五个连接超时调用仍为 1,100 ms。普通、独立和 Release Lint 均为 0 错误、55 个警告、1 个提示。

**待供应商确认和真实环境验证。** 真实百度图没有联网测试，未获取请求日志或账单，不能把命令计数当作实际网格请求数，也不能据此给出费用或路口改善幅度。仍缺可用视口面与精度证据、账号权益及渠道确认、请求前境外限制或费用硬上限、双源展示与署名审核、经批准的正向转换和比例曲线、真实独立撤回语义。真实百度地图上的双向误差、确认画面无白屏、禁用系统动画、低内存与锁屏导航、真实公交换乘、双栈网络和 16 KiB 页设备仍需实测。参阅[发布检查清单](RELEASE_CHECKLIST.md)。未将任一业务模式切入正式百度底图。
