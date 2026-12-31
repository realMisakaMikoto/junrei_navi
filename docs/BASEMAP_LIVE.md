# 中国大陆街道底图自动切换与独立测试

v0.6.14（46）基于 v0.6.13 的 `861e32f2ecc745c4a6686ad99c6842795b126b4c`。项目维护者确认了正式包基础地图、境外底图禁用或费用硬限制、发行、展示与服务对象范围。没有修改账号或开通收费服务。本次没有独立取得服务端账单或逐网格请求记录。

## 正式应用

- 首页、规划、已保存行程、日程和手帳导航共用同一套渲染和相机交接逻辑。已下载的街区优先，全球图沿用用户的 Mapbox 令牌、项目公开令牌或 OpenFreeMap。首次符合街道条件且画面静止时询问。拒绝后只能在「设置 → 隐私」主动改回。切换不请求位置权限。
- 业务相机与镜头使用 WGS-84。视口与进入、保持边距须完全符合已校验的大陆面。港澳台、境外、混合视口、失去凭据或离线时不会进入百度。专用区域无获准来源时保留卡片和列表。回到全球图时沿用平移后的相机。
- 百度路段只在百度图上绘制，其他底图保留编号点、文字和进度。导航继续使用手帳的服务、语音和公交换乘逻辑。百度路段正北平视，方向箭头仍可转动。空白处取点、未校准的角度使用全球图。悬浮小窗针对百度路段只显示文字、方向与距离。没有引入百度导航 SDK。
- 新页面如果首张图就是全球图，空缓存时最多等待 10 秒。已打开的页面切换底图、进入百度或失败后回退仍然限时 3 秒。仅相机数值就绪时不接收点击，直到本轮完整帧通过校验并显示到前台。
- 按[构建说明](BUILD.md)核对正式构建与回退。下文的真实联网指标来自独立包，不能代替正式签名 APK 的服务端用量或线上用户数据。

## 独立测试包的使用方法

打开「巡礼手帳 · 联网地图测试」。在半屏卡片开启「大陆街道自动切换」，放大到街区并松手。首次使用需单独同意大陆街道底图。在顶部「隐私」可拒绝或撤回。关闭卡片的开关会立即释放街道图，保留相机和上层状态。开关不代替隐私同意，离线演示的同意不会继承。

- 地图用整幅视口判断覆盖，含卡片下面的区域。可以拖动到任意地区、点城市快捷项，或输入 WGS-84 的纬度、经度。城市名在本地匹配，快捷项不决定分流范围。
- 逻辑缩放达到 13 级、稳定 200 毫秒后，合格视口申请百度街道图。缩到 11 级及以下回到全球图。中间沿用当前合格图，百度来源路线在大于 11 级的合格路段优先申请百度。跨区飞行先退出街道图。大陆以外、港澳台、边界混合或不明确时使用获准全球图，专用区域无已准来源时保留上层内容。已有离线地图优先。超时 3 秒后回退，30 秒内不自动重复尝试失败来源。
- 全球图为 MapLibre + OpenFreeMap。独立包没有 Mapbox 令牌。参阅 [Mapbox 产品条款](https://www.mapbox.com/legal/product-terms)通用版第 2.3 和 3.20 条。最终用户所在地区和地图显示地区要分别核实，实际适用协议与例外仍需检查。
- 「业务页」含步行预览、已保存行程、日程及发现页，使用自建行程和参考图。实际全球图与百度图顺序替换，没有叠图、截图或暗中下载第二套瓦片。无活动地图的间隙显示载入提示，尚不能称为无缝过渡。
- 在预览页的百度图上点「百度步行算路」可单独同意试算一次。起终点为上海两个自建点。应用不请求矩阵、不自动重试、不保存真实结果。清除按钮移除结果。缩放、切图和恢复页面均不会发起新检索。
- 进入「业务页」后，点左上角菜单可选择「步行跟随」「骑行跟随」「驾车跟随」「公交换乘」。独立包使用手帳原来的导航界面和自建进度，通过「前进一段」演练。不能用来实地导航。切回地图不会改动正式包的行程或照片。
- 独立包没有系统定位权限、百度定位服务或百度导航组件。升级测试包无须卸载、清除数据或重新授权位置。底图同意和步行试算同意相互独立。

## 两项独立结论

### 1　路口与路线处理

[离线对照](BASEMAP_STUDY.md)中的三组反例说明，补入不合适的入口或出口、直接拼接断口都可能凭空画出约 10 米的横线。没有据此修改整座城市、合并点位、移动原坐标或调整 GPS 滤波。只要某个路段来自百度，其线条就必须置于百度瓦片之上。旧行程按单段的提供方和历史来源标签识别。全球图不产生这类 GeoJSON，原生图等待该轮校验通过，撤回或失去有效帧就停止画线。虚线、已走和待走线同样受限。小窗不对该段创建 MapLibre 快照或示意线。

经单次授权，在同一台手机同一张百度图内，对同一次步行检索的原始步骤和应用处理结果做投影对照。仅保存下列汇总。原始 BD09LL 直接投影，业务 WGS-84 经 SDK 正向转换。没有将真实百度内容拿到全球图上展示。

| 检查位置 | 样本与结果 |
| --- | --- |
| 输入 | 1 个有向请求，2 个自建端点。原有算路节点转换和地图 SDK 正向转换的最大屏幕差约 0.92 dp |
| 返回 | 3 步、19 个原始 waypoint，没有少于 2 个点的步骤 |
| 补点与拼接 | 共补 6 点。2 处连接的屏幕断口均为 0 dp |
| 整段 E5 | 相对编码前顶点最大偏差约 1.11 dp |
| 步骤首点 | 3 个首点相对原始 waypoint 首点的屏幕位置有变化，最大约 11.95 dp。入口与 waypoint 的语义需要分开看 |
| 同图线形 | 原始顶点到处理后线段的最大最近距离约 0.92 dp，反向约 1.11 dp |
| 切图 | 真实路线在百度图显示，关开后隐藏并恢复。同一份结果只查 1 次 |

以上是屏幕相对差值。可确认的首个差值在输入节点转换。补点会改变步骤首点，沿线改变不能等同于横穿马路或转向错误。无独立道路中心线、现场斑马线或人行道坐标，不能给出实地横向米数、错侧次数或播报提前量。田子坊外围、江滨路酒店附近和开阔路口三个现场组均无可靠真值，改善、持平、退化各 0 组，无法判断 3 组。尚无证据说明更换底图能消除过街偏差。

### 2　相机、来源和导航

设备为 Android 17、API 37、ARM64，屏幕 1280 × 2772，520 dpi，系统页大小 4096 字节。上海、北京、广州、成都、西安均收到百度鉴权、瓦片和原生渲染信号。香港、澳门、台北、宇治、沼津、下北泽回到全球图，测试观察到的额外百度相机命令为零。应用无法由此证明 SDK 内部没有预取或服务端实际计费为零。区域文件的单元测试另覆盖 31 个省级区域的内陆点，以及洞、海岸和排除区。

在上海实测点击编号、连续拖动约 2.8 个屏宽、缩回保持街区中心、搜索下北泽。北京实测绕指尖缩放、中间带和改变卡片高度。预览、已保存行程、日程重叠点、发现页草稿与失效令牌、深浅主题均单独验证。授权撤回后底图停止，恢复同意后重新就绪。模拟位置只用来检查手帳的跟随和换乘界面。独立包未使用手机位置测试真实到站或偏航。

真实底图仅启用正北平视。布局、相机、授权及页面实例共同限定请求和回调，业务相机保留 WGS-84。应用使用完整视图与拖动经过的包络，进入预留 480 dp 加 600 米，保持预留 320 dp 加 400 米。这些预留是测试参数，未测出 SDK 内部的最大预取网格。区域面由私有文件校验后合并，保留孔洞、飞地和内部排除区。定位、语言、SIM、旅程提供方和模拟区域均不能赋予底图许可。官方地图标识和审图信息保留，仍需按机型目视复查遮挡。

### 3　真机测量

以下只统计首次基础地图包在同一部手机上的结果。对东亚概览和上海街区做 50 次静止往返。热切换从满足静置条件计时至可交互帧，不含 200 毫秒静置。首次为本页第一次挂载，未测进程冷启动。两个方向共 100 次通过，20 次静止往返后锚点累计漂移为 0 dp。

| 方向 | 热样本 | 首次 ms | 热 P95 ms | 最慢 ms | 锚点 P95 dp | 周边 P95 dp | 局部比例 P95 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 百度到全球图 | 50 | 183 | 176 | 193 | 0.086 | 0.086 | 0.00015% |
| 全球图到百度 | 50 | 1802 | 992 | 1569 | 0.139 | 1.720 | 0.275% |

**切入百度未达到 800 毫秒目标**。切换时有 250 次没有活动地图的绘制，保留卡片和加载提示。51 次首瓦片和 51 次完整渲染仅能说明画面状态。没有服务端请求网格统计和账单，不能据此推算实际费用。

采集到 4270 帧，采集器另丢失 326 个样本。帧用时 P95 为 20.19 毫秒，287 帧超过 16.67 毫秒。固定阈值的计数无法代替按实际刷新率统计的卡顿率。创建与释放各 102 个视图，50 次往返未出现 OOM，尚不能排除更长时间的内存增长。

| 每轮提交后采样，KiB | 首次 | 峰值 | 后 20 次均值 | 末次 |
| --- | ---: | ---: | ---: | ---: |
| PSS | 665672 | 736755 | 637787 | 660388 |
| Java 堆 | 135357 | 145969 | 82879 | 102008 |
| 原生堆 | 108749 | 159651 | 113489 | 113618 |

## 代码范围

| 文件或目录 | 作用 |
| --- | --- |
| `app/build.gradle.kts`、`src/basemapLive`、`src/basemapOffline` | 隔离网络权限、测试密钥、原生基础地图、离线模拟器和实验入口 |
| `src/basemapCore`、`TerritoryRegionClassifier.kt` | 核验并合并行政区多边形，判断完整视口，验证锚点与局部比例，处理切换时序 |
| `src/streetMap`、`src/streetOnline` | 真实页面与独立包共用的手势、相机、显示图层、受控请求、鉴权和就绪判定 |
| `src/streetPages`、`src/standardMap`、`ui/settings`、`ui/baidu` | 安装版切图入口、无地图组件构建的回退、地图单独同意、撤回和来源标识 |
| `src/basemap`、`src/basemapFixtures` | 独立包专用活动、自建点线、模拟器、场景控制、一次性试算 |
| `AppContainer.kt`、`AppSettingsStore.kt`、`data/network/baidu` | 分开管理底图与路线同意，为单次对照提供仅在内存中有效的回调 |
| `RegionalRouting.kt`、`ui/map`、`GlanceMap.kt`、`GlanceWindow.kt` | 按路段来源保护百度线条和小窗，保留原有路线进度与换乘逻辑 |
| `test`、`testDebug`、`androidTestBasemapLive`、`.github/scripts/audit-baidu-sdk.py` | 单元测试、受控真机测试和构建产物审计 |

## 安装版页面回归

在 API 37 专用模拟器上用 `-PANITABI_STREET_MAPS=true` 构建，未提供 Android AK 或联网核准参数。原有的 7 组地图仪器测试共 38 项通过，覆盖半屏取景、旋转恢复、点按和重叠照片、字体变化、主题、选区、飞行和模拟位置。另有隐私设置、路线同意、换乘、手动到站和已保存行程共 40 项通过。只使用自建数据，未调用百度在线算路或导航。

回归中曾出现相机指令完成后未发送空闲通知、卡片变化导致首张纹理被替换和静止点击重复提交相机的问题。现有测试保留点位、照片页码和相机断言。另在全新模拟器上用 `-netdelay 80` 复现首张全球图尚在载入时点击未生效。修复后在相同的空缓存及延迟条件下，原视图进入前台后一次点开导航站点、翻图、返回均通过。单测另验未提交的候选拒绝点击，以及扩大首次载入预算不改变切图超时。

## 恢复手帳导航后的验证（独立包阶段）

按 `v0.6.13` 标签核对导航服务、导航状态、语音、核心算路、公交进度和规划业务，均无代码差异。`NavigationMapGuidance.kt` 只为百度路段选择已校准的平视画面，保留其他路段的朝向偏好。百度地图只负责符合条件的街道底图，百度检索仍由原有算路政策决定。悬浮小窗保留文字提示，百度路段不会请求另一来源的地图快照。

独立应用和配套仪器包都以覆盖安装方式恢复，未触碰普通包。手机上核对安装文件摘要、包名、系统权限和服务记录，定位权限及运行中的导航和定位服务均为 0。检查 DEX、原生库及依赖树均未发现步骑行或驾车导航组件。实机当时已锁屏，未解锁或重启真实导航。上文联网性能来自基础地图包此前的测量。

| 验证 | 结果 |
| --- | --- |
| 普通 Debug 与联网独立包 JVM 单测 | 各 2940 项通过，无跳过。含检索、路线绘制、切换策略、区域资产及近岸分类。变体间有共用测试 |
| API 37 临时模拟器，普通应用的公交和出行界面 | 37 项通过，其中公交呈现 14、乘车进度 1、手动到站 2、已存行程 20 |
| 同一模拟器，普通应用的地图与发现页 | SwiftShader GLES 3.0 首次通过 33 项，3 项封面和 2 项定位标记像素检查超时。同一 APK 换为宿主 GPU GLES 3.1 后 38 项全部通过。保留软件渲染差异，未降低断言 |
| 离线独立包，API 37 | 21 项通过。覆盖步行跟随、公交换乘、地图打断、切换后操作和 50 次模拟往返 |
| 无 AK 和私有区域文件的联网独立包 | 1 项通过。使用自建步行与公交路段验证进度和底图开关，无定位和真实算路 |
| 审计脚本 | 接入正式包后百度 14、发现构建 25、变更范围 4 项通过。Windows 跳过的 9 项 APK 角色用例改用 Linux Python 全部通过 |

公交测试没有进行真实乘车、车内定位或实时换乘查询。保留原有算法不构成对实际班次、地下定位或到站时机的保证。本节的测试 APK 不公开分发。

## 配置与复现

按[构建说明](BUILD.md)准备 JDK 17、Android SDK 37、Build-Tools 37.0.0 及项目私有文件。使用 Gradle Wrapper。实验 APK 不公开传送，忽略目录中的密钥、资产和二进制文件都不能提交。

1. 在[百度应用控制台](https://lbsyun.baidu.com/apiconsole/key)核对独立 Android 应用、测试包名 `cn.anitabi.navigator.baidutest` 和本机调试签名。测试专用 AK 放到被忽略的 `local.properties`，属性名为 `ANITABI_BAIDU_DEVICE_TEST_KEY`。若 Windows 记事本另加了 .txt 扩展名，仅兼容读取该项。不能用生产 AK、服务端 AK 或浏览器 AK。测试代码不会显示密钥。
2. 核实基础地图与步行检索权限及使用资格。两种地图实验仅额外依赖 [BaiduMapSDK_Map 与 BaiduMapSDK_Util](https://lbsyun.baidu.com/docs/android/androidsdk/guide/create-project/androidstudio) 9.0.4。保留 Search 9.0.4 和 Location 9.7.0。未开通付费服务。
3. 由账号持有人核验服务对象和区域、[境外地图访问](https://lbsyun.baidu.com/docs/android/androidsdk/guide/create-map/showmap/abroad)已被服务端禁止或有强制零费用限制。记录试验前与入账后用量。此次由持有人确认已禁用境外底图，未取得控制台前后账单。参数只记录审查决定，不能配置服务端。另核对[服务条款](https://lbsyun.baidu.com/docs/pcsa/law/open/law)及双方实际协议。第 3.3.3 条涉及脱离服务展示内容等限制，项目单独采用百度路线只能显示在百度地图上的强制规则。
4. 检查本地已获准的 `approved_regions/territory_regions_v1.json`。来源、长度、文件哈希及规范化数据哈希须符合 `MainlandCoverage` 和 APK 审计。缺失或不符会关闭街道分流，不自行补数据。

仅在上面条件真正成立后执行带审查参数的命令。纯回退验证只传 `-PANITABI_BASEMAP_LIVE=true`。

```powershell
$trial = @('-PANITABI_BASEMAP_LIVE=true', '-PANITABI_BASEMAP_REVIEW=mainland-v1', '-PANITABI_BASEMAP_BILLING=overseas-blocked')
$verify = @(':app:testBasemapLiveUnitTest', ':app:assembleBasemapLive', ':app:assembleBasemapLiveAndroidTest', ':app:lintBasemapLive')
.\gradlew.bat @trial :app:dependencyInsight --configuration basemapLiveRuntimeClasspath --dependency com.baidu.lbsyun
.\gradlew.bat @trial @verify
$analyzer = "$env:LOCALAPPDATA\Android\Sdk\cmdline-tools\latest\bin\apkanalyzer.bat"
$apk = 'app/build/outputs/apk/basemapLive/app-basemapLive.apk'
python -B .github/scripts/test-audit-baidu-sdk.py
python -B .github/scripts/audit-baidu-sdk.py --variant basemapLive --require-16k --apk $apk --apkanalyzer $analyzer
```

测试 APK 位于 `app/build/outputs/apk/androidTest/basemapLive/app-basemapLive-androidTest.apk`。普通包和离线包另行构建。用 `zipalign -c -P 16 4` 核对包内对齐。ELF 和 ZIP 审计均不能代替真实 16 KB 系统验证。

使用已配对的无线 ADB，只在核实包名、签名和既有安装后，以 `install -r -t --user 0` 分别更新测试应用和仪器包。不得用 `-g`、清数据、覆盖普通应用或执行会自动卸载包的设备任务。常规 CI 不设置联网参数。执行以下真机命令前确认手机空闲且独立包已同意底图。检索需要另外授权。

```powershell
$runner = 'cn.anitabi.navigator.baidutest.test/cn.anitabi.navigator.TestAnitabiRunner'
$ns = 'cn.anitabi.navigator.ui.basemap'
adb -s $device shell am instrument --user 0 -w -e liveMap reviewed -e class "$ns.LiveSwitchInstrumentedTest#nativeStreetAndGlobalRoundTrip" $runner
adb -s $device shell am instrument --user 0 -w -e liveMap reviewed -e class "$ns.LivePagesInstrumentedTest" $runner
adb -s $device shell am instrument --user 0 -w -e liveMap reviewed -e cycles 50 -e class "$ns.LiveSwitchInstrumentedTest#measuredRoundTrips" $runner
```

撤回测试另需使用者同意。检索对照 `oneAuthorizedSdkWalkStaysOnNativeTiles` 没有单独的用途参数时会跳过。只记录汇总，不保存原始返回、轨迹、截图、日志或令牌。

在临时模拟器验证公交换乘时，只传 `-PANITABI_BASEMAP_LIVE=true`，确认 APK 内没有测试 AK 或私有区域文件。安装该构建和对应仪器包，再运行下列命令。测试使用自建线路和全球图，不请求定位或百度算路。检查进度从接驳步行进入乘车，在开关切换后保留，再继续到末段步行。

```powershell
adb -s $emulator shell am instrument -w -e liveMap global-only -e class "$ns.LivePagesInstrumentedTest#transitUsesTheAppTimelineAcrossWalkingRidingAndTransfer" $runner
```
