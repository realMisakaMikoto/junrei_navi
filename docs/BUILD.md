# 从源码构建巡礼手帳

本文面向希望自行编译应用的开发者。普通用户请直接从项目的 [GitHub Releases](https://github.com/realMisakaMikoto/junrei_navi/releases) 下载 APK。

## 环境

- JDK 17
- Android SDK Platform 37
- Android Build-Tools 37.0.0
- Android Platform-Tools

## 本地配置

在项目根目录创建不提交的 `local.properties`，配置 Android SDK 路径。需要在本机查看地图时，再放入 Mapbox 公开访问令牌：

```properties
sdk.dir=C:\\Users\\your-name\\AppData\\Local\\Android\\Sdk
ANITABI_MAPBOX_PUBLIC_TOKEN=pk.your-public-token
```

也可以把令牌作为 Gradle 属性或环境变量提供。以下任选一种，不要提交实际令牌；Gradle 属性和环境变量优先于 `local.properties`：

- 在用户级 `~/.gradle/gradle.properties` 中设置对应属性。
- 构建时传入 `-PANITABI_MAPBOX_PUBLIC_TOKEN=...`。
- 设置同名环境变量。

令牌必须是 `pk.` 开头的公开令牌，只开放 `styles:read`、`fonts:read` 和瓦片读取权限，最好再按包名限制使用范围，并在 Mapbox 账户里设置用量告警。它会随 APK 分发，不能带任何写入或私有数据权限。v0.6.0 缺少令牌时可使用 OpenFreeMap 街道底图，首次取图需要联网。

从 Firebase 项目下载 Android 配置到不提交的 `app/google-services.json`。应用包名必须为 `cn.anitabi.navigator`，并启用 Firebase Anonymous Auth。

Firebase 项目 ID 必须与应用所连接的后端相匹配，否则匿名 Token 会被拒绝。第三方自行构建时，若要使用完整路线功能，需要部署自己的配套后端（应用使用 v3 接口），通过 Gradle 属性或环境变量 `ANITABI_BACKEND_BASE_URL` 设置 HTTPS 地址，并按 [`backend/README.md`](../backend/README.md) 配置同一个 Firebase/Google 项目。官方生产后端不接受任意自建 Firebase 项目签发的 Token。

新客户端在手机上查询国内路线。使用个人 Key 或自建服务器时也沿用这一规则。境外路线才根据设置选择官方、个人 Key 或自建服务器。服务器的服务账号、旧版高德 Web Key 和数字签名私钥禁止放入 APK。

在[百度地图开放平台](https://lbsyun.baidu.com/apiconsole/key)登记 Android 应用，核对包名 `cn.anitabi.navigator`、实际测试及正式证书的 SHA-1、Android 地图和定位 SDK 权限。用 `./gradlew :app:signingReport` 查看本地签名。将 `ANITABI_BAIDU_API_KEY=你的AndroidAK` 单独写入忽略提交的根目录 `local.properties`，也可通过同名 Gradle 属性或环境变量提供。AK 随包分发，不要用服务端密钥替代。调试包缺少 AK 时国内 SDK 不可用，正式打包需要 AK。不要上传调试版的原始系统日志。

[验收记录](BAIDU_SDK_MIGRATION.md)列出了最小联调步骤和发布条件。个人公益用途也应核对实际权益、费用、展示和分发许可。请勿为测试开通收费服务。

v0.2.5 Release 还要求把经过许可、地图审核和双人复核的地区资产放在不提交的生产输入位置 `app/src/main/assets/approved_regions/territory_regions_v1.json`。格式见 [地区数据格式](REGION_DATA_FORMAT_v1.md)，v0.2.5 固定来源、原始/派生哈希和可重复构建方式见 [生产地区数据来源记录](REGION_DATA_PROVENANCE_v0.2.5.md)。没有该资产时 Debug 构建仍可用于不含真实边界的单元测试，但地区规划必须 fail closed；Release 构建会拒绝继续。不得以测试夹具、Natural Earth 中国边界或矩形代替生产资产。

服务账号 JSON 只能放在服务端，绝不能进入 Android 工程、APK 或 Git。

## 构建 Debug APK

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
```

生成的 APK 位于 `app\build\outputs\apk\debug\app-debug.apk`。

### v0.6.18 正式应用的大陆底图

`app/src/basemapCore` 提供相机与策略，`src/streetMap` 提供地图宿主，`src/streetOnline` 提供权限、区域和请求检查，`src/streetPages` 接入实际页面。默认源码构建使用 `src/standardMap`，不含百度 Map 与 Util。独立试验样例和自建路线只进测试构建，正式应用的包名、签名、Android AK、区域数据和核准范围须逐项核实。

只检查正式页面及缺少服务资格时的回退可运行以下命令，无需传入任何联网核准参数。

```powershell
.\gradlew.bat -PANITABI_STREET_MAPS=true :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug
$analyzer = "$env:LOCALAPPDATA\Android\Sdk\cmdline-tools\latest\bin\apkanalyzer.bat"
python -B .github/scripts/audit-baidu-sdk.py --variant streetDebug --require-16k --apk app/build/outputs/apk/debug/app-debug.apk --apkanalyzer $analyzer
```

发行维护者在明确核实正式应用服务范围、发行与用户资格、基础地图启用、长江口及杭州湾内水判定、切换期间双视图短时共存、境外请求被拒或强制零费用限制后，才可在本地受控签名流程中增加三个参数。

```powershell
$street = @('-PANITABI_STREET_MAPS=true','-PANITABI_STREET_REVIEW=mainland-v1','-PANITABI_STREET_BILLING=zero-charge-cap')
.\gradlew.bat @street :app:lintRelease :app:minifyReleaseWithR8 -x :app:uploadCrashlyticsMappingFileRelease
```

服务端明确禁用境外底图时，最后一项也可写为 `overseas-blocked`。这些参数只声明已核实的条件，不会改变账号或自动同意。使用同组参数运行已核准的正式签名任务，最终 APK 审计使用 `--variant streetRelease --require-16k`。正式包只读 `ANITABI_BAIDU_API_KEY`，全球图沿用 Mapbox 公开令牌及离线优先策略。无核准的源码构建不能冒充联网正式版。

用户可在「设置 → 隐私 → 在中国大陆范围内自动使用百度地图」撤回底图同意。构建级关闭时移除三个 `ANITABI_STREET_*` 参数并以原签名、更高版本码构建，恢复单一全球地图，不改行程数据。百度路段在非百度图上仍隐藏线条。

需按页面缩小开放范围时，可附加 `-PANITABI_STREET_SCENES=WALK_PREVIEW,WALK_FOLLOW,DISCOVERY`。场景还支持 `CYCLE`、`DRIVE`、`TRANSIT`。省略这一参数时包含全部六项。空白取点和倾斜相机始终不进入百度。百度路段平视跟随，可切换「朝前」与「朝北」。

### 正式页面的独立实测版

`fieldTest` 只在显式开启时注册。它使用正式版的首页、数据、Mapbox 公开令牌、百度基础地图、真实定位和手帳导航，启用相同的 R8 压缩，仅打包 ARM64。设备专用 AK 必须绑定 `cn.anitabi.navigator.baidutest` 及本机调试证书，且已核实测试区域、发行对象、全球图来源、双视图交接与境外费用限制。准备好上文的公开令牌和批准的区域资产，在被忽略的 `local.properties` 里单独配置 `ANITABI_BAIDU_DEVICE_TEST_KEY`。不可传入正式签名参数或为此把密钥写入 CI。

```powershell
$deviceMaps = @('-PANITABI_FIELD_TEST=true','-PANITABI_STREET_MAPS=true','-PANITABI_STREET_REVIEW=mainland-v1','-PANITABI_STREET_BILLING=overseas-blocked')
.\gradlew.bat @deviceMaps :app:assembleFieldTest -x :app:uploadCrashlyticsMappingFileFieldTest
$apk = 'app/build/outputs/apk/fieldTest/app-fieldTest.apk'
python -B .github/scripts/audit-baidu-sdk.py --apk "$apk" --variant fieldTest --require-16k --apkanalyzer "$analyzer"
```

安装前使用 Android Build-Tools 的 `apksigner verify --print-certs` 核对调试证书。本轮核对桌面名称「巡礼手帳 · 实测版 r8」和版本 `0.6.18-r8`，防止把早先的同版本码安装包当成本次实测版。与正式版并存，沿用独立测试包的安装位置，直接覆盖同签名的旧样例，测试包中的数据和同意状态可能保留。所有定位由使用者在设备上自行授权。该包不启用 Firebase 统计和崩溃上报，不查找正式包的旧 Firebase 会话，不自动安装正式更新。独立包的授权和行程不迁移到正式版。

先验证拒绝定位也可搜索上海和成都，选中上海街区后完全退出再打开，确认直接显示百度。再搜日本并定位返回，检查实际署名与触摸。使用下节脚本测试这个包时额外指定 `--field-test`，仅用于预置自建位置的专用模拟器。最终发布仍要另测正式签名包。本机测试 APK 不得附在 PR 或公开发行页。

### 签名包定位回归

每次发版都核对发布 APK，先按[发布清单](RELEASE_CHECKLIST.md)用真实首页操作。下面的检查只用于本地核准的联网测试，不能放进普通 CI。它会触发地图请求，不能用在个人手机上。

1. 准备一台全新的 API 37 模拟器，名称形如 `junrei-weak-position-gui-37`。另测一次从上一正式版直接升级。核对安装包的签名和 SHA-256。使用默认系统动画，网络保持正常。只在该模拟器上配置 Android 的 `gps` 和 `network` 测试提供者，预置自建上海街区点（北纬 31.235、东经 121.483，精度 900 米）。
2. 在应用内自行确认底图用途和系统定位，关闭百度网络定位、算路和遥测。打开上海市区，点「定位」后等百度署名出现，选择附近镜头并加入行程，收起卡片。保留「定位」按钮，勿打开导航。
3. 把示例序列号改为该模拟器，传入本次审计通过的 APK。工具核对虚拟设备身份和已装 APK 内容，使用屏幕上的按钮拖图并定位三次，交替注入 650 至 2600 米的自建精度数据。工具不会安装应用、创建提供者、修改权限或代点弹窗。输出只含摘要。结束后移除自建模拟器。

```powershell
python -B scripts/verify-street-locate.py --serial emulator-5664 --avd junrei-weak-position-gui-37 --apk "$apk" --reviewed-map
python -B -m unittest discover -s scripts/tests -p test_street_locate.py
```

脚本检查署名、原生视图身份和输入权。另在独立联网包运行 `LivePagesInstrumentedTest#homeLocateUsesRealStreetTilesAndKeepsThemAcrossWeakFixesAndJapanReturn`，检查相机确实到了目标、切图没有空帧、拖图后能回到同一个点。默认拖图后再定位 3 次。给这个用例单独传入 `-e locateRepeats 12` 可做 12 轮同城定位，每 4 轮记录一次原生堆与 PSS，并检查地图视图没有重建。模拟精度无法验证实际地铁定位效果。

### 签名包返回检查

使用同样的专用模拟器，从桌面入口打开本次审计过的安装包。导入自建的境内待出发行程，打开已存预览，等百度标识出现，再拖到选定的路口。示例中的行程名要换成此时屏幕上的测试标题。此模式不要求系统定位，不注入位置，不启动导航。若是独立实测版，加 `--field-test`。

```powershell
python -B scripts/verify-street-locate.py --serial emulator-5664 --avd junrei-weak-position-gui-37 --apk "$apk" --reviewed-map --return-page "测试行程"
```

脚本连续按三次 Home，再唤回同一任务，核对进程、Activity、百度原生视图、来源和当前卡片。耗时从发出唤回指令到首次观察到启用的百度视图。另用下文的独立联网包检查实际绘制和拖动，分别操作系统的最近任务、锁屏和其他应用。不要在个人设备使用这些工具。

### 独立的联网底图

见[独立联网包实测和复现](BASEMAP_LIVE.md)。使用 `-PANITABI_BASEMAP_LIVE=true` 注册 `basemapLive`。仅在获得测试范围许可、绑定独立包 AK、验证私有区域文件且已限制境外计费后传入相应的审查参数。只传构建开关可验证无 AK 回退，不会自动同意任何用途。请勿向 CI 提供联网参数。

联网与离线实验共用测试包名和本机调试签名，每次仅安装一个。普通构建不注册实验任务。联网包仅额外接入基础地图与坐标工具，不集成百度导航 SDK，不申请定位权限。手帳原有导航和公交换乘逻辑不变。百度路线只在百度底图绘制。实验包不能用作正式发布。

### 独立的离线地图切换样例

普通构建不注册实验变体。保留现有 JDK、SDK 和 Wrapper，单独传 Gradle 项目属性即可构建两个调试签名 APK。实验变体不使用 Firebase 项目，基础配置仍按上文准备。不需要地图令牌或正式签名。普通和实验的仪器构建分两次执行，避免混用 `testBuildType`。首次运行实验单测时，Robolectric 会从 Maven Central 下载 API 35 测试框架。APK 本身没有联网权限。

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug
.\gradlew.bat -PANITABI_BASEMAP_LAB=true :app:testBasemapUnitTest :app:assembleBasemap :app:assembleBasemapAndroidTest
.\gradlew.bat -PANITABI_BASEMAP_LAB=true :app:lintBasemap --max-workers=1
python .github/scripts/test-audit-baidu-sdk.py
$analyzer = "$env:LOCALAPPDATA\Android\Sdk\cmdline-tools\latest\bin\apkanalyzer.bat"
python .github/scripts/audit-baidu-sdk.py --variant debug --apk app/build/outputs/apk/debug/app-debug.apk --apkanalyzer $analyzer
python .github/scripts/audit-baidu-sdk.py --variant basemap --apk app/build/outputs/apk/basemap/app-basemap.apk --apkanalyzer $analyzer
```

实验包路径为 `app/build/outputs/apk/basemap/app-basemap.apk`，测试组件为 `app/build/outputs/apk/androidTest/basemap/app-basemap-androidTest.apk`。独立包名 `cn.anitabi.navigator.baidutest`，测试包名在其后加 `.test`。只用本机调试证书。启动「巡礼手帳 · 地图实验」，打开「自动切换实验」，点「田子坊」并同意演示。拖动数个街区后逐级缩小，或直接搜索「下北泽」「沼津」。从概览开启「模拟超时」再进入上海即可检查保留原图和重试。关闭实验开关会释放街道视图，保留当前业务相机。构建时去掉项目属性即可完全排除实验。

点「业务页」进入同一组页面。左上角菜单可切换步行预览、已保存行程、日程、步行跟随、发现、骑行、驾车和公交。顶部总开关独立于单点样例，初始关闭。「选项」可单独关闭某个场景、撤回演示同意、模拟超时或重试。步行预览、日程、步行跟随和发现默认允许在总开关打开后试用。其他出行方式需逐项打开。倾斜和空白选点保持全球图。

用本地构建参数限制场景，例如只测试步行预览和跟随。省略 `ANITABI_BASEMAP_SCENES` 会保留全部演示开关，空字符串关闭全部业务场景。该参数对正式构建无效。跑全部仪器用例时使用上方的默认构建。

```powershell
.\gradlew.bat -PANITABI_BASEMAP_LAB=true '-PANITABI_BASEMAP_SCENES=WALK_PREVIEW,WALK_FOLLOW' :app:assembleBasemap
```

离线 `basemap` APK 无联网和定位权限，不打包正式算路区域数据或 AK，使用自建示意图。操作步骤、设备约定和结果见[地图实验记录](BASEMAP_STUDY.md)和[业务页回归记录](BASEMAP_PAGES.md)。不要用 `connectedAndroidTest` 在个人手机上部署。

### 无代理连接验证

百度定位和检索通过各自的 Android SDK 运行。首次网络定位使用[百度提供的速度优先选项](https://lbsyun.baidu.com/docs/android/android-locsdk/theupdatelog)，保留原来的时间戳、重复样本和来源检查。构建脚本只对 SDK 的五处 URLConnection 建连调用设置单个地址 1,100 毫秒的连接上限。这样系统可以及时尝试下一条解析结果。读取超时、HTTPS、服务地址和鉴权流程保持原样。升级百度依赖时复查 `BaiduConnectTimeout` 中的类名、调用点和压缩后的 DEX，重新在 IPv4 及双栈网络上实测。

本地只检查压缩结果可运行 `./gradlew :app:minifyReleaseWithR8 -x :app:uploadCrashlyticsMappingFileRelease`。单独传 `--offline` 仍可能触发 Crashlytics 的映射上传任务。正式签名仍使用下方受保护的流程。

官方签名包可能使用带路径前缀的路线地址。认证只连接预设官方 HTTPS 域名根路径的 `/v3/auth/anonymous`。联调要使用相同的路线地址，分别检查首次访问、旧版身份有效、旧 SDK 请求超时、跨进程续期及停用拒绝。个人密钥和自建服务不经过此入口。

## 内部联调 APK

`v0.2.5 Internal Test` 的 `build-signed-apk` 操作使用受保护变量 `ANITABI_V025_TEST_BACKEND_BASE_URL`。必须先部署可访问的 v3 测试后端，再构建手机测试包；仅有旧版本接口返回 200 不表示当前路线可用。

工作流在恢复签名材料之前执行 `scripts/check-backend-compatibility.py`。无鉴权 GET 核对 `/v3/policy` 和 `/v3/health` 的地区版本、最低版本、数据库、Google、Transitous 等状态。过渡前后都检查 `clientSources` 中的 `baiduRoutes`、`baiduPlaces` 和 `chelaile` 三项均为明确的布尔值。兼容期需要旧高德服务可用。退役后只接受旧服务策略已禁用、`baiduRoutes=false` 且健康状态为 `retired` 的一致组合。检查不会发送坐标、令牌或消耗路线额度。真实路线另做联调。

该流程不创建正式 Release。普通 CI 的 Debug 产物用于自动化测试；缺少 Mapbox 令牌、生产地区资产或配套后端时，不能把“构建成功”当成可供真实路线测试的交付结果。

## 正式签名

从 v0.6.8 起，应用包含百度地图检索 SDK、百度定位 SDK 和 Google Play 服务的融合定位。R8 规则见 `app/proguard-rules.pro`。在正式签名 ARM 包上复查 JNI、定位服务、证书鉴权和日志。`.github/scripts/audit-baidu-sdk.py` 核对最终 APK 的 Manifest 和 DEX，检查 Android AK 格式、定位服务不可导出、所需百度类和旧版高德 SDK 残留，不打印 AK。

离线街道的固定 HTTPS 来源限定在 `data/offline/OpenMapTiles.kt`。源文件检查限制请求位置，APK 检查仅接受离线服务在 DEX 中使用的固定地址和地图版本查询路径，拒绝资源内的旧样式地址。改动此来源时应同时核对缓存、地图署名、隐私说明和反例测试。

升级 MapLibre 后，除这些静态检查外，还应在正式签名包中实际打开地图，核对底图、点位、路线和持续渲染，不能把启动成功当作地图验收。

本项目的官方发布 APK 必须沿用公开版本的 RSA-4096 固定签名。第三方构建可以使用自己的签名，但不能覆盖安装官方版本。私钥和密码只能位于工作区外或 GitHub Actions 加密 Secrets 中。Gradle 会拒绝缺少完整签名参数、Mapbox 公开令牌或已批准地区资产的 Release 构建。

GitHub Actions 使用以下加密 Secrets：

- `ANITABI_KEYSTORE_BASE64`
- `ANITABI_STORE_PASSWORD`
- `ANITABI_KEY_ALIAS`
- `ANITABI_KEY_PASSWORD`
- `ANITABI_GOOGLE_SERVICES_JSON_BASE64`
- `ANITABI_MAPBOX_PUBLIC_TOKEN`
- `ANITABI_BAIDU_API_KEY`（从 v0.6.8 起使用的百度 Android AK，按签名登记）
- `ANITABI_BAIDU_VERIFIED_COMMIT`（正式发布工作流使用的受保护变量，填写验收通过的完整提交号）
- `ANITABI_AMAP_API_KEY`（仅按原流程重建旧版时使用）
- `ANITABI_NAVIGATION_API_KEY`（仅在重新构建 v0.4 以前的候选提交时需要）
- `ANITABI_V025_APPROVED_COMMIT`
- `ANITABI_V025_REGION_DATA_URL`
- `ANITABI_V025_REGION_DATA_BEARER_TOKEN`（仅在私有下载端要求 Bearer Token 时设置）
- `ANITABI_V025_REGION_DATA_SHA256`
- `ANITABI_V025_REGION_DATA_VERSION`

预发布标签使用 `vX.Y.Z-rc.N`，稳定版本使用 `vX.Y.Z`。当前 `release.yml` 仅接受 v0.2.5 的手动任务，推送其他标签不会生成 APK。后续版本须从已合并的提交构建普通签名包，复核 Release Lint、R8、源码与 APK 审计、签名和 SHA-256。附件名称和校验规则见[应用更新](APP_UPDATE.md)。发布后检查 `Release APK Compatibility` 和官网清单。

v0.2.5 还受 [双地图发布门禁](V0.2.5_RELEASE_GATE.md) 约束。全部门禁完成后，复核人须把其中机器可读状态改为 `releaseGateStatus: READY`，并在启用“必须复核、发起人不得自批”的 `v0.2.5-release` GitHub Environment 中登记精确候选提交、私有 HTTPS 地区资产地址、完整文件 SHA-256 和 `regionDataVersion`。标签必须直接指向获批提交；工作流会先下载到忽略目录，再独立验证提交、传输大小、完整文件哈希、文档内部校验值和版本。当前门禁为 `BLOCKED`，不得填写这些生产值或发布标签。

发布前请执行 [发布检查清单](RELEASE_CHECKLIST.md)。
