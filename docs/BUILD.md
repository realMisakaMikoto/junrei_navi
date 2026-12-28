# 从源码构建巡礼手帳

本文面向希望自行编译应用的开发者。普通用户请直接从项目的 [GitHub Releases](https://github.com/realMisakaMikoto/anitabi/releases) 下载 APK。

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

Google Routes、高德 Web 服务和 Transitous 只由后端调用，Android 工程里没有它们的 Key。高德 Web 服务 Key 和数字签名私钥只允许由后端的只读 secret 文件注入。

高德定位 SDK 用的是另一把 Android Key：`ANITABI_AMAP_API_KEY`（Gradle 属性、环境变量或 `local.properties`）。它在高德控制台绑定包名 `cn.anitabi.navigator` 和签名证书的 SHA1，随 APK 发布。没有它也能构建，这时高德定位关闭，只用手机系统和 Google 的定位；签名对不上时，设置里的“定位检查”会显示高德错误码 7。

v0.2.5 Release 还要求把经过许可、地图审核和双人复核的地区资产放在不提交的生产输入位置 `app/src/main/assets/approved_regions/territory_regions_v1.json`。格式见 [地区数据格式](REGION_DATA_FORMAT_v1.md)，v0.2.5 固定来源、原始/派生哈希和可重复构建方式见 [生产地区数据来源记录](REGION_DATA_PROVENANCE_v0.2.5.md)。没有该资产时 Debug 构建仍可用于不含真实边界的单元测试，但地区规划必须 fail closed；Release 构建会拒绝继续。不得以测试夹具、Natural Earth 中国边界或矩形代替生产资产。

服务账号 JSON 只能放在服务端，绝不能进入 Android 工程、APK 或 Git。

## 构建 Debug APK

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
```

生成的 APK 位于 `app\build\outputs\apk\debug\app-debug.apk`。

## 内部联调 APK

`v0.2.5 Internal Test` 的 `build-signed-apk` 操作使用受保护变量 `ANITABI_V025_TEST_BACKEND_BASE_URL`。必须先部署可访问的 v3 测试后端，再构建手机测试包；仅有旧版本接口返回 200 不表示当前路线可用。

工作流在恢复签名材料之前执行 `scripts/check-backend-compatibility.py`，以无鉴权 GET 检查 `/v3/policy`、`/v3/health`：地区版本必须与 APK 资产一致、最低应用版本兼容、Google、高德和 Transitous 均已启用且数据库与地区数据就绪。接口不存在、重定向或不匹配时停止构建。检查不会发送坐标、令牌或消耗路线额度；它只验证接口和配置，真实路线仍需另做联调。

该流程不创建正式 Release。普通 CI 的 Debug 产物用于自动化测试；缺少 Mapbox 令牌、生产地区资产或配套后端时，不能把“构建成功”当成可供真实路线测试的交付结果。

## 正式签名

从 v0.4 起 APK 不再包含 Google Navigation SDK 和高德的地图、导航、搜索 SDK。v0.4.2 之后 APK 带有高德定位 SDK（`com.amap.api:location`，只含 `armeabi-v7a` 和 `arm64-v8a` 的原生库）和 Google Play 服务的融合定位；高德定位 SDK 是不带规则的普通 jar，它的 R8 规则写在 `app/proguard-rules.pro` 里。MapLibre、OkHttp、Firebase、Google Play 服务和 kotlinx.serialization 自带消费方规则。`.github/scripts/audit-apk.sh` 会拒绝含有 Navigation SDK 类、高德地图/导航/搜索 SDK 类或服务端密钥标记的 APK，只放行高德定位 SDK 的包。从 v0.5.0 起 APK 里有 Google Routes、高德 Web 服务和 Transitous 的地址，只在用户选了“自己的 Key”时使用；源码审计保证只有 `data/network/direct` 会用到它们。发布工作流和内部测试工作流仍可构建 v0.4 以前的候选提交，这时会运行候选提交自带的 Navigation SDK 与高德 R8 检查。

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
- `ANITABI_AMAP_API_KEY`（高德定位 SDK 的 Android Key；留空时高德定位关闭）
- `ANITABI_NAVIGATION_API_KEY`（仅在重新构建 v0.4 以前的候选提交时需要）
- `ANITABI_V025_APPROVED_COMMIT`
- `ANITABI_V025_REGION_DATA_URL`
- `ANITABI_V025_REGION_DATA_BEARER_TOKEN`（仅在私有下载端要求 Bearer Token 时设置）
- `ANITABI_V025_REGION_DATA_SHA256`
- `ANITABI_V025_REGION_DATA_VERSION`

`vX.Y.Z-rc.N` 标签会创建预发布版本，`vX.Y.Z` 标签会创建稳定版本。发布工作流会运行后端和 Android 测试、后端镜像构建、Release Lint、R8、源码与 APK 密钥审计、签名验证和 SHA-256 生成。

v0.2.5 还受 [双地图发布门禁](V0.2.5_RELEASE_GATE.md) 约束。全部门禁完成后，复核人须把其中机器可读状态改为 `releaseGateStatus: READY`，并在启用“必须复核、发起人不得自批”的 `v0.2.5-release` GitHub Environment 中登记精确候选提交、私有 HTTPS 地区资产地址、完整文件 SHA-256 和 `regionDataVersion`。标签必须直接指向获批提交；工作流会先下载到忽略目录，再独立验证提交、传输大小、完整文件哈希、文档内部校验值和版本。当前门禁为 `BLOCKED`，不得填写这些生产值或发布标签。

发布前请执行 [发布检查清单](RELEASE_CHECKLIST.md)。
