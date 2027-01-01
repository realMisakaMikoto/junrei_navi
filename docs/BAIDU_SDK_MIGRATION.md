# 百度 Android SDK 接入与验收记录

下文是普通包检索和定位的历史记录。新建的[联网地图测试](BASEMAP_LIVE.md)有单独的包名、AK、授权和验收证据。从 v0.6.14 起，正式版保留 Search、Location，并为大陆底图加入 Map 和 Util。v0.6.16 调整了内陆概览和河口的覆盖判定。符合条件的原图会保留到目标图就绪。各用途分别征求同意，不含百度导航 SDK。[离线地图样例](BASEMAP_STUDY.md)无联网权限。两种地图实验均禁止复用下文的在线检索测试入口。

本次迁移基于 v0.6.6。合并源代码不会发布 APK，也不会启动旧服务的 7 天倒计时。下文的本地测试与费用核对记录保留了验收当时的状态。应用变更见 [v0.6.8 发布说明](RELEASE_NOTES_v0.6.8.md)。

## 1. 应用和权限

1. 在[我的应用](https://lbsyun.baidu.com/apiconsole/key)选择 **Android 应用**。服务端 AK 和浏览器 AK 不适用。登记 `cn.anitabi.navigator`，分别填写实际发布证书和本机调试证书的 SHA-1。参阅[获取 Android 密钥](https://lbsyun.baidu.com/docs/guide/android-guide/create-project/ak)。更换证书需要重新核验。
2. 在基础服务中选择 Android 地图 SDK、Android 定位 SDK，以及地图 SDK 的步行、骑行、驾车、驾车 v2、市内公交、跨城公交和公交路线规划。应用只集成地图检索和基础定位。无需开通导航、鹰眼轨迹、实时公交或付费网页服务。偏航和到达由手机本地判断，手帳和行程进度不依赖云端轨迹。
3. 按[构建说明](BUILD.md)把 Android AK 配置到工作区根目录的 `local.properties`，不提交该文件。切勿把服务端密钥打包。Manifest 中的 Android AK 可从安装包读取，安全边界是包名、证书和服务范围。调试版的第三方鉴权错误可能含有完整 AK，只记录状态码，不上传原始日志。
4. 使用 [地图 SDK](https://lbsyun.baidu.com/docs/android/androidsdk/index) 的检索组件 9.0.4 和 [定位 SDK](https://lbsyun.baidu.com/docs/android/android-locsdk/index) 9.7.0。路线授权和定位授权彼此独立。拒绝、撤回、缺少 AK 或无法判断地区时，保持系统定位和行程数据可用。地点搜索及车来了有独立的调用路径和开关。

## 2. 范围与限制

- 对起点和每个目的地离线判区。国内规则沿用既有的大陆及指定专用区，三种路线设置均直连手机 SDK。可选网络定位仅适用于大陆。由手机系统维持原有位置更新，百度网络定位约每 4 秒补充一次。境外沿用 Google、Transitous 及原有地区规则。混合或未知地区不查询。
- 应用内部为 WGS-84，路线接口使用 BD-09 经纬度，定位按 SDK 返回的坐标类型转换。外部地图只接收用户明确选择打开的地点或路段。路线失败不自动跳转。
- 道路采用本地排序和实际有向路段比较。先得到完整基线，再尝试两次以内的相邻交换，每次最多三段，额外比较共用三秒。不会调用在线矩阵。公交复核停留与实际换乘，无法确认发车和到达时间时保留原顺序。
- [综合公交](https://lbsyun.baidu.com/docs/android/androidsdk/guide/route/transit)的同城分组包含备选方案，跨城分组包含连续子步骤。缺少可信站序时不生成站名。当前 `MassTransitRoutePlanOption` 不提供指定出发时刻的参数，排程时间只作为本地估算起点。只有具体日期和可接续的班次才用于倒计时。
- 旧高德行程标记用于读取历史数据。重新查询国内行程使用百度。默认地图仅保存在应用内。逐段导航先确认目的地，再提交进度。取消选择、复制地点和找不到可用地图均不推进下一段。

## 3. 费用和发布条件

[百度默认配额说明](https://lbsyun.baidu.com/faq/details?id=2294&title=2597)列出 Android 地图、定位 SDK 不限制日配额，并发仍有限制。项目负责人确认当前为无收入的公益用途。发布前按[平台条款](https://lbsyun.baidu.com/docs/pcsa/law/open/law)第 2.3、2.9 和 3.2.2 条复核账号权益、用量与并发限制。按第 3.3、3.5 和 6.6 条核对路线在 MapLibre 底图上的展示、必要的审核或备案以及来源标识。项目的 [LICENSE](../LICENSE) 原链接例外没有列出百度 SDK，分发前请权利人核对。没有确认前不发布，不开通收费项。

核验时在[我的额度](https://lbsyun.baidu.com/apiconsole/quota)和[开发者权益](https://lbsyun.baidu.com/apiconsole/quota/privilege)核对服务类别。分别记录查询前和统计入账后的用量、流量包和应付金额。Web API 和 JS API 的表格不能代替移动端 SDK 的计费凭据。展示为 0% 可能包含四舍五入或统计延迟。不得靠压测探测并发上限。

## 4. 可重复的本机测试

普通测试使用替身数据，不会自动执行下列在线用例。构建及测试命令如下，Windows 可用 `gradlew.bat`。

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug :app:lintRelease
python3 .github/scripts/test-audit-baidu-sdk.py
python3 scripts/check-backend-compatibility-test.py
cd backend
npm ci
npm run build
node --import tsx --test --test-concurrency=3 tests/*.test.ts
```

本机后续设备验收使用 Android 的[无线调试](https://developer.android.com/tools/adb#connect-to-a-device-over-wi-fi)。只通过已配对的无线 ADB 连接真机。用 `adb devices -l` 核实目标和在线状态，每条命令用 `-s` 指定同一台手机。找不到目标或存在歧义时停止，不切换到 USB 或模拟器。不要记录配对码、设备序列号或局域网地址。

- 装有正式版的个人手机只测试独立包 `cn.anitabi.navigator.baidutest` 及其配套测试组件 `cn.anitabi.navigator.baidutest.test`。两者以同一份调试证书签名，测试 AK 仅绑定独立包。不得在个人手机上运行下面针对原包名的命令、全量设备测试、卸载或清数据。不要用脚本授予定位权限、改写系统设置或注入模拟位置。
- 以下原包名的命令仅供单独的开发测试手机，须先确认上面没有正式版数据，再安装同一构建的调试包和测试包。`WIRELESS_SERIAL` 指配对成功后 ADB 列出的无线调试目标。先只运行一条公开地标步行路线。只在鉴权成功后分别改为 `BIKE`、`DRIVE`、`TRANSIT`，公交偏好可选 `RECOMMENDED`、`LESS_WALKING` 和 `FEWER_TRANSFERS`。定位测试仅在设备主人同意、定位开关及精确权限已开启、国内有真实网络信号时执行。它只使用网络定位，不将卫星或模拟坐标当作网络定位成功。

```sh
adb -s WIRELESS_SERIAL shell am instrument --user 0 -w -e baiduLive routes -e mode WALK -e preference RECOMMENDED -e class cn.anitabi.navigator.data.network.baidu.BaiduSdkLiveTest#routes cn.anitabi.navigator.test/cn.anitabi.navigator.TestAnitabiRunner
adb -s WIRELESS_SERIAL shell am instrument --user 0 -w -e baiduLive location -e class cn.anitabi.navigator.data.network.baidu.BaiduSdkLiveTest#networkLocation cn.anitabi.navigator.test/cn.anitabi.navigator.TestAnitabiRunner
```

只保留 `BAIDU_TEST` 汇总和最终断言结果。检查 [地图鉴权错误](https://lbsyun.baidu.com/docs/android/androidsdk/guide/addition-func/errorcode)与[定位错误](https://lbsyun.baidu.com/docs/android/android-locsdk/guide/addition-func/error-code)。`240` 需要核对 AK 类型和服务。定位 `62` 表示缺少有效定位依据，`167` 表示服务端定位失败。两者都不能单独证明 AK 无效。

## 5. 过渡与恢复

[兼容后端说明](../backend/README.md#seven-day-compatibility-window)列出完整流程。预部署保持 `ANITABI_BAIDU_SDK_RELEASE_AT` 为空。正式签名 APK 已公开可下载且证实可覆盖安装的 UTC 时刻才是 T。固定记录 T 和 T＋168 小时，重启与回滚不得改写。截止前保留原有限制，截止后官方国内 v2 路线、矩阵、导航预留和 v3 路线、矩阵在调用上游及预留额度前返回 426。检查旧网页路线开关关闭，高德状态为 `retired`，地点和车来了开关不变。

旧设备须联网刷新策略才会停用旧网页路线。旧版个人密钥、自建服务器、旧定位组件不受此开关控制。若费用或核心体验出现异常，暂停分发，保留行程、重试和手动打开地图功能，使用同签名更高版本修复。不要自动切回旧服务，不要要求用户卸载。

## 6. 本轮验收

2026 年 12 月 29 日先在 Android 8、Android 17 模拟器检查兼容性，随后切换到 Android 17 ARM64 真机。后续本机设备测试使用无线 ADB。第一阶段保留 v0.6.6 正式版，另装独立测试包。它用调试证书和独立 Android AK，调用与应用相同的地区资产、路线和定位代码。测试页只显示统计，不读取原版行程，不向真实用户位置算路。第二阶段用原包名和正式证书覆盖升级，仅在机内比对原有数据。

| 编号 | 已核验 | 仍待复核 |
| --- | --- | --- |
| A01 | 公开文档列明境内非商业使用免费。测试日和次日均未见订单或已购流量包 | 控制台没有单列国内 Android 用量和结算明细。正式分发时复核适用条款、并发和版本 |
| A02 | 模拟器和 ARM64 独立包均通过 3 种设置 × 4 种方式。各 12 个组合使用真实百度检索，其他路线服务的创建入口均设为失败断言。偏航只重算剩余地点 | 在正式签名主应用中分别授权后复核实际算路与行程恢复 |
| A03 | 本地用例覆盖境外、日本公交、混合和未知地区，旧版后端退役不影响境外 | 专用区域实地覆盖情况 |
| A04 | 位置权限、同意、撤回、重复和过期数据有自动化检查。真机发现服务端文本时间被按手机时区解析，偏差一小时。改按北京时间解释，保留 10 秒上限 | 有、无 Google 服务及室内外长时间对照 |
| A05 | 步行样例 9 个步骤、122 个折线点。真实换乘有 2 段乘车，17 个中间站都有坐标。少换乘样例为 1 段、20 个中间站 | 实地转向、跨城和到站提醒 |
| A06 | 两站步行实际查询 4 段，剩余一站重算通过。单测覆盖手排、固定终点、环线、超时、换乘与限流 | 长途实地用时 |
| A07–08 | 自动化检查授权、选择、默认和清除、取消和重试。真实导航服务检查下一站预览、重复点击和旧请求拒绝 | 多个第三方地图版本实际接收落点 |
| A09 | 调试签名模拟器从 v0.4.2 原地升级，检查数据库及旧设置迁移。ARM64 真机以原包名和正式签名从 0.6.6（37）原位升级至本地候选 0.6.7（38），升级及首次启动后数据一致 | 单独验证历史备份文件导入和恢复 |
| A10 | 本地后端通过 319 项测试，兼容检查脚本通过 7 项测试。可控时钟覆盖切换边界、重启与独立服务。线上现有 /v3/policy 与 /v3/health 只读检查通过，旧版路线仍开启 | 新后端部署后再次验证健康和过渡策略 |
| A11 | 验收时未配置起算时间 | 发布后才进行正式 168 小时过渡和退役复核 |

### 构建及设备检查

Android 调试包与测试包均构建成功。2,812 项本地单元测试全部通过，调试版和发布版 Lint 各有 34 条警告，均无错误。调试包通过清单、SDK 类、签名及地区资产检查。发布版 R8 压缩成功，第三方库存在栈映射表警告。检查压缩后字节码，保留了路线检索、初始化、定位客户端和定位服务，未检出旧高德定位类。本机正式签名候选包也通过了最终 APK 签名、Manifest、DEX、地区资产与 SDK 检查。

### 正式签名覆盖安装

2026 年 12 月 29 日，经无线 ADB 在当前手机用户下以 `install -r` 覆盖安装。正式包名 `cn.anitabi.navigator` 不变，旧安装、新包及固定签名证书的 SHA-256 一致，均使用单一 RSA 4096 签名。设备 APK 与本机候选包的 SHA-256 一致，应用 UID、首次安装时间及数据目录保持不变。

经设备主人同意，使用仅供本次升级的临时同签名校验组件。该组件没有申请权限，行程数据始终留在手机内。它只读访问业务数据，在应用私有目录临时保存加盐摘要，只输出比对结论。升级前两次、升级后正常启动前及启动后均通过核对。

- 行程和进度覆盖 `tour_plans` 全部行。手帳索引、照片文件、当前草稿与通用设置均一致。两次均不存在的项目也会判为一致。没有导出内容或解密个人 Key。
- 旧高德授权按设计失效，百度路线和百度定位没有自动取得授权。临时校验记录、手机核验组件和本机已签名的核验组件均已清理。
- 冷启动与清理后的第二次启动都显示主界面，观察到渲染帧，未发现该进程的致命崩溃。未在此阶段使用手机的真实位置算路。
- 0.6.7（38）仅为本地正式签名验收编号。未发布、未推送或修改公开版本。按[应用内更新逻辑](APP_UPDATE.md)，这台测试手机后续通过应用内更新时，版本名和版本码都要更高。

### 独立测试包的无线 ADB 复测

2026 年 12 月 29 日，Android 17 ARM64。自动化组件只以独立测试包为目标。独立包不初始化 Firebase，界面用合成行程。此阶段没有改动手机上当时的 v0.6.6 正式版。测试中一次切到后台中断了行程页用例，整组重跑后通过。下表仅统计每组最后一次完整执行。

| 用例 | 通过 | 范围 |
| --- | ---: | --- |
| 公交界面 | 14/14 | 线路来源、站点、时刻表、换乘与大字号 |
| 设置和迁移 | 47/47 | 两项独立授权、选择和清除默认地图、拒绝、设置、密钥与数据库迁移 |
| 规划与恢复 | 49/49 | 地点顺序、出发时间、错过班次、进度和保存行程 |
| 导航 | 48/48 | 步行与乘车的提示、卡片、操作及状态切换 |
| 合计 | **158/158** | 不包括下述真实请求 |

另用公开地标在线查询，SDK 鉴权返回 0。官方、个人密钥、自建服务三档设置下，驾车、骑行、步行、公交全部通过。12 组均使用百度，每组只有一次检索。两站步行的基线与局部优化共查询 4 段，完成第一站后重算只返回剩余一站。测试没有向外部地图发送真实目的地，也未在个人手机上自动开关权限、修改剪贴板或模拟位置。

### 独立测试包的真机网络定位

首次验证中 SDK 返回 161，但手机采用的时区使采样时间被判为一小时前。隔离测试中还观察到一次 506，已复查控制台的 Android 定位选项已开启。单次结果不能说明服务频率限制的具体数值。

[百度时间字段说明](https://lbsyun.baidu.com/faq/details?id=2270&title=2458)指出网络位置使用服务端时间。客户端优先使用有效的纪元时间戳。大陆网络位置只有文本时间时按北京时间解析。时效和去重规则不变。这项实测完成于切换无线 ADB 之前。修复后，同一部手机的独立包在 **261 毫秒** 内收到首个新鲜的 161 样本，采样距接收约 262 毫秒，SDK 报告误差半径为 **40 米**，应用已接纳并停止定位。这个半径是定位服务的估计值，未与实测坐标对比。验收记录未保存真实位置或周边网络列表。无线复测只验证了定位授权与界面，未重复采集手机位置。

### 费用和分发复核

2026 年 12 月 29 日及次日复查均未在[订单页](https://lbsyun.baidu.com/apiconsole/order)发现订单，[额度页](https://lbsyun.baidu.com/apiconsole/quota)未列出配额流量包。额度页分为 Web API、JS API 和 SDK。SDK 分类只列出境外底图和全景，无法据此判断国内网络定位和路线检索的实际结算金额。九张相关 Web API 图表的测试日读数均为 0，但次日复查时应用栏为空，也未列出 Android 类型。这些数字不能用来证明 SDK 零调用或零费用。

核对过 Maven Central 发布的[路线检索](https://repo.maven.apache.org/maven2/com/baidu/lbsyun/BaiduMapSDK_Search/9.0.4/)、[定位](https://repo.maven.apache.org/maven2/com/baidu/lbsyun/BaiduMapSDK_Location/9.7.0/)、[base](https://repo.maven.apache.org/maven2/com/baidu/lbsyun/base/9.0.4/)、[common](https://repo.maven.apache.org/maven2/com/baidu/lbsyun/common/1.0.43/) 和 [protobuf](https://repo.maven.apache.org/maven2/com/baidu/lbsyun/protobuf/1.0.7/) 元数据，5 份 POM 与 5 个 AAR 均与本地依赖逐字节一致。POM 均列出 Apache License 2.0。5 份源码包中均没有 `META-INF` 以外的文件。按 [Apache 基金会的说明](https://www.apache.org/licenses/GPL-compatibility.html)，Apache 2.0 与 GPLv3 兼容。仍应核实许可是否完整覆盖 AAR、内含库及原生二进制，确认 [GPLv3 第 1、6、7 条](../LICENSE)涉及的对应源码及必要的授权。单凭原项目链接例外未列出百度，无法判定最终许可结论。

另需复核 [百度隐私合规自查指南](https://lbsyun.baidu.com/docs/pcsa/compliance/inspectionguide) 与[平台服务条款](https://lbsyun.baidu.com/docs/pcsa/law/open/law)。当前候选在两项授权弹窗分别链接百度政策。设置页链接仓库公开主分支的隐私文件，发布前要核对链接指向的说明与候选实际行为同步，并确认地图标注及审图、备案要求。

### 复测命令

复测三种路线设置时，仅在上文所述的专用开发手机上对原包名的调试版运行以下命令。每种组合调用一次 SDK，完成后再检验两站步行排序及剩余一段重算。普通 CI 不执行在线查询。

```sh
adb -s WIRELESS_SERIAL shell am instrument --user 0 -w -e baiduLive plans -e class cn.anitabi.navigator.data.network.baidu.BaiduSdkLiveTest#plans cn.anitabi.navigator.test/cn.anitabi.navigator.TestAnitabiRunner
```
