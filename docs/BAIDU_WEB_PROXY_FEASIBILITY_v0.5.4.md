# 百度地图网页端反代作为中国大陆导航的可行性报告

| 项目 | 内容 |
| --- | --- |
| 评估对象 | 巡礼手帳（Anitabi Navigator），包名 `cn.anitabi.navigator`；首轮评估时为 v0.5.4，v0.5.7 起按本报告接入 |
| 评估日期 | 2026-12-27（首轮只读评估；同日完成正式可行性测试、离线复算与 v0.5.7 接入） |
| 评估方式 | 首轮：只读源码与文档审阅、四路独立复核、公开网页低频探测、百度开放平台官方资料核查。随后：服务器一次性容器按批准门槛正式实测（12 组公共地标 × 4 种出行方式 × 3 轮，另做高德对照），并按严格门槛离线复算 |
| 最终结论 | **首轮（只读评估）：不将 `map.baidu.com` 消费级网页整页反代作为中国大陆导航主链路。** 经 2026-12-27 正式可行性测试与离线复算，v0.5.7 只在官方服务器上接入步行、骑行、驾车和市内公交（默认关闭，仅新版 App 发 `X-Anitabi-Baidu: 1` 且行程应使用高德时生效）；2026-12-27 晚些时候按维护者指令改为**百度地图网页来源优先、仅百度不可用时由高德兜底**（旧版 App、开关关闭、自带 Key、自建服务器仍走高德）。百度成功时响应 `provider` 为 `"BAIDU"`，高德回答（含兜底）时为 `"AMAP"`；跨城公交不接。整页反代、WebView、JSAPI 代理与 URI 外跳均未采用。详见第 13 节 |
| 变更范围 | 首轮仅新增本报告，未改动业务代码、配置、依赖、数据库或测试；v0.5.7 起文档随实现更新（PRIVACY、README、NOTICE、部署文档、前端设计记录与版本号），本报告补充正式测试与接入结论 |

> **2026-12-27 修订说明**：首轮探测中“匿名请求未能取得路线”的判断已更正——根因是请求缺少网页附带的 `seckey` 参数；补上页面超时降级占位 `seckey=-1,-1` 后，`qt=walk`、`qt=cycle`、`qt=nav`、`qt=bt`、`qt=bsl` 等都能匿名取得路线与线路详情。第 2–12 节保留首轮评估的记录与推理，其中与接入现状冲突之处（如 §3.3、§3.4、§4.3、§8、§10 的当时判断）以本表和文末“第 13 节”为准。

> **2026-12-27 晚些时候修订**：按维护者指令，官方服务器上带 `X-Anitabi-Baidu: 1` 的新版 App，中国大陆的步行、骑行、驾车和市内公交改为**百度地图网页来源优先**；百度不可用（未配置或已暂停、失败、超时）或回答没有路线时，再由高德在剩余请求预算内兜底。旧版 App（不带该请求头）、开关关闭、自带 Key、自建服务器仍走高德；路线矩阵、跨城公交以及带到达时间、车种或路线偏好的公交不经过百度。正式测试数据与门槛结论不变，最终形态见 13.1 与 13.8。

## 1. 摘要

1. **消费级网页整页反代：生产环境 No-Go。** `map.baidu.com` 是多域、带会话与客户端风控的完整 Web 应用，不是稳定路线接口。它带来的协议适配、会话与 Cookie 管理、签名变化、验证码、条款和持续维护成本，远高于其收益。
2. **它也不能补上“导航”。** 百度公开的 JSAPI 文档提供地图展示、检索和路线规划；逐向诱导、后台语音、偏航重算属于 Android 导航 SDK 和百度地图 App。把网页塞进 WebView 最多得到一套独立的前台路线预览，不能直接驱动本项目的本地导航引擎。
3. **接入成本不是换一个 URL。** 本项目要求统一的 WGS-84 路线合同、路线矩阵、四类出行方式、逐步转向与公交详情，并由客户端的 `NavigationEngine` 持续消费；新增百度来源需要独立的 `BAIDU` provider、协议转换、旧客户端兼容和完整测试。
4. **唯一获百度文档认可且与“反代”相关的模式，是 JSAPI 的 AK 代理。** 它只代理 `api.map.baidu.com` 的官方 JSAPI 服务请求，由自有服务器注入浏览器端 AK 并设置 `BMAP_PROXY_URL`；不是镜像 `map.baidu.com` 网页，也不消除 AK、配额和条款约束。
5. **按目标选择路线：**
   - 想沿用项目当前的单地图和应用内导航，同时获得百度路线数据：评估 **后端接官方 Direction v2 + RouteMatrix**。
   - 只是希望用户在中国大陆用百度自己的导航：增加 **官方 URI 外跳百度地图 App**。
   - 想让用户看百度网页地图与路线方案：可单独评估 **官方 JSAPI 代理 + 受控 WebView**，但不作为当前导航主链路，也不称为“网页端反代”。

## 2. 范围、方法与限制（首轮只读评估）

- 通读了项目说明、产品约束、路线合同、Android 路线与导航链路、后端路由与配额、外部地图接管、隐私与安全文档、部署与出站策略。
- 对百度公开网页与脚本进行了低频只读观察；未登录、未提交账号信息、未尝试通过验证码、未伪造身份、未做压力测试。
- 查阅了百度地图开放平台的服务条款、路线规划、批量算路、开发者权益、JSAPI、Android 导航 SDK 和 URI API 官方文档；资料访问日期均为 2026-12-27。
- 未构建 APK、未运行应用、未在 Android 真机或中国大陆网络验证路线质量、可达性和验证码触发率。网页实测来自当前非中国大陆网络，只用于证明页面结构与接入边界，不用于推断大陆现网可用率。
- 同日随后进行的正式可行性测试改在服务器一次性容器中发起，按批准门槛实测四类出行方式并做高德对照，方法和结果见第 13 节；该测试只记录公共地标与统计，不记录个人 IP、密钥或令牌值。

## 3. 项目现状

### 3.1 产品与架构

巡礼手帳是原生 Android 应用：Kotlin、Jetpack Compose、Room 和 MapLibre，底图为 Mapbox 矢量瓦片，全球使用同一张 WGS-84 地图。应用会按作品或行程搜索巡礼点，选择出行方式，生成路线后默认在应用内导航，包括道路转向提示、公交时间线、语音、通知和偏航重算。[README.md](../README.md)（22–40 行）

当前路线主流程可以概括为：

```text
Android（WGS-84 点位、出行方式、时间选项）
  → 项目路线服务（地区判定、提供方选择、配额、鉴权）
  → 当前地区的官方路线提供方
  → 归一化路线 / 矩阵（统一 WGS-84）
  → TourPlanner → NavigationEngine / NavigationService
```

主要约束如下：

- **中国大陆及中国官方地图专用区 → 高德**。港澳台、日本和其他地区 → Google；日本公交 → Transitous（官方服务器也可能先询问 Google 网页来源）。[RegionalRouting.kt](../app/src/main/java/cn/anitabi/navigator/core/model/RegionalRouting.kt)（20–43 行）、[JourneyProviderResolver.kt](../app/src/main/java/cn/anitabi/navigator/core/region/JourneyProviderResolver.kt)（22–43 行）
- 客户端不能直接指定官方服务器的提供方；客户端会校验响应的 `provider`、`coordinateSystem` 和地区数据版本，不符即视为无效响应。[BackendApi.kt](../app/src/main/java/cn/anitabi/navigator/data/network/backend/BackendApi.kt)（27–32、83–89、162–171 行）
- 路线服务有三种模式：官方服务器、用户自己的 Key、用户自己的服务器。三种模式共用同一个 `TourPlanner` 和路线合同。[AppContainer.kt](../app/src/main/java/cn/anitabi/navigator/AppContainer.kt)（155–200 行）、[README.md](../README.md)（42–52 行）
- 导航中偏航、补去起点、漏乘公交和手动刷新后续公交，都会以当前位置重新请求路线并校验来源；公交另有刷新策略。[NavigationService.kt](../app/src/main/java/cn/anitabi/navigator/navigation/NavigationService.kt)（466–480 行）、[TransitRefreshPolicy.kt](../app/src/main/java/cn/anitabi/navigator/core/navigation/TransitRefreshPolicy.kt)（37–60 行）
- 后端会独立判定地区、固定上游地址和响应解析，并对高德/Google 的额度进行预留；缺少配置或账本异常时对应提供方保持关闭。[service.ts](../backend/src/routing/service.ts)（40–116 行）、[backend/README.md](../backend/README.md)（18–22、50–54 行）

### 3.2 外部地图兜底

只有无法生成路线且用户主动选择“用外部地图打开”时，行程才会改为逐段交给外部地图：

- 中国大陆使用 `amapuri://route/plan/...`，并传 WGS-84 坐标与 `dev=1` 让高德处理坐标；
- 其他地区使用 Google Maps URL；
- 外部地图 App 自行算路和导航；本应用只交出当前分段，并用自身定位判断是否到达当前站。[ExternalMapLauncher.kt](../app/src/main/java/cn/anitabi/navigator/navigation/ExternalMapLauncher.kt)（27–49 行）、[ExternalMap.kt](../app/src/main/java/cn/anitabi/navigator/core/model/ExternalMap.kt)（19–33 行）、[PRIVACY.md](../PRIVACY.md)（83–87 行）

### 3.3 项目中已有的 Google 网页来源

项目确实使用了一个非官方 Google 地图网页接口，但它被有意限制为**受控旁路**，不能直接推导出“可以反代百度消费级整站”：

- 只用于 Google 区域的道路，以及开启开关后的日本公交，不作为中国大陆高德区域的替代；
- 只用于补充官方 Google 路线来源；官方路线先给出结果时仍优先采用官方结果；
- 不带 Google 账号或 Cookie，不声称自己是浏览器，不处理验证码；遇到 3xx、403、429、非 JSON 或结构变化时自动暂停并退避；
- 网页接口没有矩阵，排序只能用直线估算；
- （首轮评估时）客户端没有 WebView，也没有百度代码；v0.5.7 起客户端增加了 `MapProvider.BAIDU` 的显示与规划分支，仍然没有 WebView，也不直接调用百度。

依据：[google.ts](../backend/src/web/google.ts)（27–31、67–100 行）、[source-guard.ts](../backend/src/web/source-guard.ts)（19–25、61–164 行）、[google-request.ts](../backend/src/web/google-request.ts)、[v3.ts](../backend/src/routing/v3.ts)（117–127、211–222、262–283 行）、[GOOGLE_QUOTA_BILLING.md](GOOGLE_QUOTA_BILLING.md)（53–56 行）。

### 3.4 隐私、安全与部署边界

- 当前隐私说明把中国大陆路线请求的接收方写为高德，并披露了自建服务器、自带 Key 和 Google 网页旁路的请求内容。[PRIVACY.md](../PRIVACY.md)（29–35、49–58 行）
- 服务端密钥不进 APK；服务端高德 Key、签名私钥与 Android 高德定位 Key 分离；只有 `data/network/direct` 可以直接访问外部路线服务。[SECURITY.md](../SECURITY.md)（9–19 行）
- 应用已关闭明文流量。[network_security_config.xml](../app/src/main/res/xml/network_security_config.xml)
- 生产出站按六台固定主机设计默认拒绝，且文档明确说明主机清单本身不是防火墙，需要部署层实际执行。[egress-hosts.json](../backend/deploy/egress-hosts.json)、[EGRESS_POLICY.md](../backend/deploy/EGRESS_POLICY.md)（3–13 行）
- 从 v0.4 起 APK 不再包含 Google Navigation SDK 或高德地图/导航/搜索 SDK，只保留高德定位 SDK。[BUILD.md](BUILD.md)（57–61 行）

## 4. 对百度地图消费级网页端的核查（首轮）

### 4.1 只读实测结果

以下结果采集于 2026-12-27 08:05–08:15 UTC。

| 项目 | 实测结果 | 含义 |
| --- | --- | --- |
| `https://map.baidu.com/` | HTTP 200；HTML 引用 8 个百度/CDN 主机；响应设置 `BAIDUID`、`BAIDUID_BFESS`，`Domain=.baidu.com` | 不是单域、无状态的 API，换域后 Cookie 与会话上下文变化 |
| 页面运行配置 | 配置了 `api.map.baidu.com`、`map.baidu.com`、四个 `maponline0–3.bdimg.com` 瓦片域及其他静态、全景、登录域 | 资源覆盖 HTML、脚本、样式、图标、栅格/矢量瓦片、全景和用户态服务，不是只代理一个入口即可 |
| 页面会话状态 | 页面运行时注入不透明 `window.AUTH`，两次请求不同；初始化包包含 ACS 签名与 `getAcsToken`/`getSign`，请求链路会附加 `auth` | 页面依赖运行时令牌体系，签名、验证码和请求格式会随版本变动 |
| 验证码组件 | 主页资源加载 `Vcode`、`JigsawVerification` | 存在人机校验能力；本次未触发完整路线交互，但足以说明不能把消费级页面当作稳定后端接口 |
| 内部路线查询 | 脚本以 `qt=nav` / `qt=walk` 等形式请求同源页面接口，起终点编码进 `sn`/`en` 字段；首轮按公开脚本参数做匿名低频请求得到 HTTP 200、`application/javascript`、606 字节、`result.count=0`，无 CORS 头 | 不是文档化 JSON API。首轮没取到路线的根因是请求缺少页面附带的 `seckey`；补上页面超时降级占位 `seckey=-1,-1` 后，`qt=walk`/`qt=cycle`/`qt=nav`/`qt=bt` 等都能匿名取得路线与折线，`qt=bsl` 可取线路详情（见第 13 节）。仍随上游改版而无通知，只作受控兜底 |
| 带参 `/direction` | 带 `origin`、`destination`、`mode`、`region`、`coord_type=wgs84`、`output=html`、`src` 时返回 302；本次观察到的重定向目标是 `http://map.baidu.com/...` | 它是带参页面入口，不是 JSON 路线接口；重定向到明文 HTTP 对启用 `usesCleartextTraffic=false` 的 WebView 路径构成额外技术摩擦 |
| 路线组件跳转 | 导航转换和步行路线包会生成 `baidumap://map/direction?...`，再包装为客户端下载/唤起页面；有“发送到手机”类交接 | 百度网页自身的路径是导流到百度地图 App，不是提供可嵌入的持续导航会话 |
| 后台能力 | 抽查桌面 `NavWalk`、`NavTrans`、`NavList`、`NavCard`、`lineTurnControl` 等模块，未观察到 `watchPosition`、`getCurrentPosition`、语音播报或偏航重算实现；抽查范围内未见 Service Worker 注册或 WebSocket | 服务端/移动端导航能力不能从整页反代中获得；Service Worker 和 WebSocket 目前不是主要阻断点，但不能保证后续版本不引入 |

### 4.2 整页反代的主要阻断点

1. **Cookie 与会话不可简单换域。** 原样透传 `Domain=.baidu.com` 的 Cookie 到自有域会被浏览器拒收；改为自有域 host-only 后，脚本若继续直连百度各子域，仍无法带上原 Cookie。保留原域则要处理 CORS 和第三方 Cookie 限制；服务端共用 CookieJar 会造成用户会话和风控信誉混合，按用户隔离则要建设完整会话代理。
2. **动态多域和脚本改写不可持续。** 页面引用多个静态域、瓦片域、全景域和登录域；脚本还包含动态生成的请求地址、运行时令牌和签名。只改写 HTML 无法覆盖 JS 内动态地址；全量改写则要维护脚本、CORS、Referer、Cookie、压缩、Range、资源哈希与回调地址，任何上游版本变更都可能断链。
3. **认证与风控随上游单方变化。** 浏览器端 AK 有 Referer 白名单；百度文档支持的是 JSAPI 服务代理，而不是消费级网页镜像模式。把大量用户请求集中到同一服务器出口，还会放大验证码与封禁的爆炸半径。
4. **网页提供的不是可依赖导航会话。** 路线规划结果不等于逐向语音、后台保活、偏航重算和锁屏播报。Android 导航 SDK 才有专门的导航诱导、偏航规划、重新算路与语音接口；WebView 中页面切到后台会被节流甚至挂起，不能替代本项目的前台定位服务。
5. **路线数据结构和坐标不统一。** 网页内部响应使用内部 `routes/legs/sections` 等结构，并出现墨卡托坐标转换；官方 Direction API 才使用文档化的 `steps`、`distance`、`duration`、`instruction`、`turn_type_id` 等字段。百度官方接口输入可接受 WGS-84，但返回坐标只有 BD09LL 或 GCJ-02 可选，需要后端转换后再交给客户端。
6. **没有 SLA，也没有可承诺的配额。** 网页内部接口可能无通知改版，官方不提供稳定性或配额保证；将其放在大陆主链路上，会把所有用户的导航可用性绑定到未公开行为。

### 4.3 首轮判断：不能直接接入当时的导航主链路

- 首轮时本项目自定义的路线合同只接受 WGS-84，枚举中没有 `BAIDU`；`MapProvider` 只有 `GOOGLE`、`AMAP`、`TRANSITOUS`。v0.5.7 起已新增 `BAIDU`：后端只在官方服务器上为带 `X-Anitabi-Baidu: 1` 的新版中国大陆行程优先提供它（百度不可用时由高德兜底），App 只接受 `AMAP` 行程里的 `BAIDU` 段，坐标仍统一为 WGS-84（见第 13 节）。[RegionalRouting.kt](../app/src/main/java/cn/anitabi/navigator/core/model/RegionalRouting.kt)、[backend/src/contract.ts](../backend/src/contract.ts)
- `NavigationEngine` 当前通过 `leg.provider != MapProvider.GOOGLE` 判断转向提示采用“当前步终点命名”还是“下一步起点命名”；接入新提供方时必须显式归一其步骤语义，不能假定默认分支适用。[NavigationEngine.kt](../app/src/main/java/cn/anitabi/navigator/core/navigation/NavigationEngine.kt)（685–714 行）
- `TourPlanner` 统一用于官方服务器、自带 Key、自建服务器三条来源。若把大陆全局映射改成百度，却没有同时支持自带 Key 直连和自建服务器的百度能力，后两条路径会缺失大陆能力。
- 旧版客户端会按请求时的 `expectedProvider` 校验响应。把大陆响应改为新的 `BAIDU`，会让旧版客户端判为无效响应；需要版本门槛、分阶段 rollout 或新的合同版本，不能直接替换。
- 现有网页来源没有矩阵接口，而当前多点行程依赖矩阵完成顺序优化；若只解析网页路线，还需要另建排序方案，或接入官方 RouteMatrix。

## 5. 接入项目所需的改动量

### 5.1 如果新增官方百度主源

以下工作适用于“百度官方 Web 服务 API 进入应用内导航”，不适用于消费级网页抓取：

| 层面 | 必须处理的工作 |
| --- | --- |
| 后端合同与配置 | 在 `contract.ts` 增加 `BAIDU` 及 policy/health 字段；新增配置、密钥读取、启动校验、日志事件；为官方服务器和自建服务器明确支持或拒绝策略 |
| 后端路由 | 新建百度客户端：Direction v2 的驾车/步行/骑行/公交、路线矩阵、超时/并发/限速/错误映射、WGS84 输入、GCJ-02 输出转 WGS84、steps/maneuver 归一；驾车最多 18 个途经点；10×10 步行/骑行矩阵须按 50 对拆分 |
| 后端额度 | 路线与矩阵按不同配额桶记账；矩阵按起终点对数计费；新增对应日/月限额和自建服务器限额。不要把现有 Google 30 天共享缓存照搬到百度 |
| 后端部署 | 更新 `egress-hosts.json`、部署文档、在线冒烟和回滚开关；确认生产出站防火墙实际执行 |
| Android 模型与网络 | `RegionalRouting.kt` 增加枚举与大陆映射；`RoutingProviders.kt` 增加来源、署名和响应归一；`BackendApi.kt` 允许并验收 `BAIDU`；`DirectRoutesApi.kt`、`OwnServerRoutesApi.kt` 增加对应实现或明确不支持；`AppContainer.kt` 组合新实现 |
| Android 规划与导航 | 解除 `TourPlanner.kt` 中仅按 `AMAP` 写的公交能力限制；增加或替代按 provider 判断的能力字段；核对 `TurnKind.kt` 与 `NavigationEngine.kt` 的步骤语义、提示时机和公交线路处理 |
| Android UI 与兼容 | 补充来源、额度、错误、署名、外部地图映射文案；核对 `StoredTourV2` 与 `TourRepository` 对旧行程的兼容；通过最低 App 版本或新合同版本隔离旧客户端 |
| 测试与文档 | 后端增加客户端解析、v3 分发、无静默换源、额度预留、元数据校验、部署主机测试；Android 增加地区、规划、矩阵、公交、转向、重算、旧存储和文案测试；更新 README、SECURITY、PRIVACY、NOTICE、构建/发布检查 |

相关代码位置：[RoutingProviders.kt](../app/src/main/java/cn/anitabi/navigator/core/routing/RoutingProviders.kt)（26–34、509–542 行）、[BackendApi.kt](../app/src/main/java/cn/anitabi/navigator/data/network/backend/BackendApi.kt)（378–400 行）、[DirectRoutesApi.kt](../app/src/main/java/cn/anitabi/navigator/data/network/direct/DirectRoutesApi.kt)（45–50 行）、[AppContainer.kt](../app/src/main/java/cn/anitabi/navigator/AppContainer.kt)（155–200 行）、[v3.ts](../backend/src/routing/v3.ts)、[quota/ledger.ts](../backend/src/quota/ledger.ts)。

### 5.2 如果仅增加“用外部百度地图打开”

这是最小的有效改动，不需要反代、不需要后端，也不需要改 provider、矩阵、公交解析、坐标系主链路或 Room schema：

1. 在 [ExternalMap.kt](../app/src/main/java/cn/anitabi/navigator/core/model/ExternalMap.kt) 增加 `ExternalMapApp.BAIDU_MAPS`。若替换大陆默认外部 App，把 `AMAP.externalMapApp` 指向百度；若同时保留高德和百度，需要增加用户选择状态、规划页按钮与错误/预览文案。
2. 在 [ExternalMapLauncher.kt](../app/src/main/java/cn/anitabi/navigator/navigation/ExternalMapLauncher.kt) 增加百度地图 URI 与四种模式映射；先尝试百度 App，再按验证结果决定是否使用官方 Web 页面兜底。
3. 在 [ExternalMapCopy.kt](../app/src/main/java/cn/anitabi/navigator/ui/copy/ExternalMapCopy.kt)、[PlannerCopy.kt](../app/src/main/java/cn/anitabi/navigator/ui/copy/PlannerCopy.kt) 和相关预览/错误提示中补齐百度名称、失败页和用户说明。
4. 更新 [ExternalMapLauncherTest.kt](../app/src/test/java/cn/anitabi/navigator/navigation/ExternalMapLauncherTest.kt)、[ExternalMapTest.kt](../app/src/test/java/cn/anitabi/navigator/core/model/ExternalMapTest.kt)、[ExternalMapFallbackTest.kt](../app/src/test/java/cn/anitabi/navigator/ui/planner/ExternalMapFallbackTest.kt)，以及 README、PRIVACY、NOTICE 中“用外部地图打开”的接收方说明。
5. 用真机验收：安装/未安装百度 App、四种出行方式、WGS-84 点位不偏移、中文与特殊字符目的地名称、无路线、无网络、返回本应用和到达确认。

外部导航仍沿用当前机制：本应用只交出目的坐标、出行方式与名称，百度 App 自行规划路线和语音导航；本应用不读取百度的路线或转向，只保留自己的分段接管、悬浮窗和到达判断。

## 6. 百度官方方案核查

### 6.1 Web 服务 API

| 服务 | 能力与限制 | 对本项目的影响 |
| --- | --- | --- |
| [Direction API v2](https://lbsyun.baidu.com/docs/webapi/directionv2/direction-api-v2) | 支持大陆公交、骑行、驾车，文档也列有步行接口；驾车支持最多 18 个途经点和多条备选路线；骑行/步行仅起终点；公交支持同城和跨城。输入可用 WGS84，返回可用 GCJ-02 或 BD09LL，不直接返回 WGS84。 | 可转换为项目合同并交给本地 `NavigationEngine`；不是完整的后台导航会话，仍需自研定位、语音、到达和重算。 |
| [RouteMatrix v2](https://lbsyun.baidu.com/docs/webapi/routematrix/routchtout) | 仅驾车、骑行、步行，不含公交；不返回路径和转向；驾车一次最多 100 对，步行/骑行一次最多 50 对；按路线对数计配额。 | 驾车 10×10 可用一次；步行/骑行 10×10 需拆分。适合多点排序，但不能替代路线详情。 |
| [小客车标准导航 Web API](https://lbsyun.baidu.com/docs/webapi/api_navigate/passenger-car-apinavigate) | 文档有行中刷新、偏航重算与路线规划接口，但 [路线规划参数](https://lbsyun.baidu.com/docs/webapi/api_navigate/api_navigate-route_plan)说明 `state` 用于车机导航且需高级权限；公开权益表未给出手机端适用性和完整价格。 | 不能作为手机步行/骑行/公交导航的现成替代；若考虑驾车标准导航，须先确认权限、计费和设备场景。 |
| [JSAPI 4.0](https://lbsyun.baidu.com/docs/jsapi/jsapi4/index) | 浏览器地图与展示 API；支持四类点对点路线规划、路线结果面板、实时路况图层和定位；驾车最多 10 个途经点；没有批量矩阵，也没有完整导航会话。默认 BD09，可配置 GCJ-02。 | 适合自有网页前台展示，不足以成为当前原生导航核心。 |

### 6.2 个人开发者配额

[百度地图开发者权益页](https://lbsyun.baidu.com/solutions/privilege)（页面标注更新时间为 2026 年 10 月）列出的默认配额如下；同一账号下 AK 共用配额，实际以控制台为准。

| 服务 | 个人开发者（次/日；QPS） | 企业试用（次/日；QPS） | 企业授权版（次/日；QPS） |
| --- | ---: | ---: | ---: |
| 路线规划、轻量路线、批量算路 | 5,000；3 | 100,000；30 | 300,000；200 |
| JSAPI 驾车/步行/骑行/公交路线规划 | 5,000；3 | 100,000；30 | 300,000；200 |
| 实时路况 | 2,000；3 | 5,000；20 | 5,000；20 |
| 地点检索 | 100；3 | 2,000；30 | 50,000；200 |
| 静态图 | 5,000；3 | 100,000；30 | 6,000,000；1,000 |

服务端 Web API 使用服务端 AK，可配 IP 白名单或 SN 签名，不应把服务端 AK/SK 放入手机端。若官方共享服务器承担数百名用户，个人 5,000 次/日的共享配额远小于当前项目的共享容量设计，必须单独评估额度、计费和熔断。

### 6.3 官方 JSAPI 的 AK 代理

百度地图文档明确提供[使用代理保护 AK](https://lbsyun.baidu.com/docs/jsapi/jsapi4/guide/concepts/proxy) 的方式：

- 前端通过自有域名下的 `/_BMapService/...` 加载 JSAPI，不携带 AK；
- 自有反向代理向 `api.map.baidu.com` 转发请求时注入浏览器端 AK，并设置 `BMAP_PROXY_URL`；
- 前端在加载脚本前设置 `window._BMapSecurityConfig.serviceHost = 'https://your-domain/_BMapService/'`；
- 百度文档称瓦片、检索等后续服务请求也会走该 `serviceHost`。

因此，“可以在自有域名下反代百度地图”这一表述只在这个范围内成立：**代理的是百度官方文档规定的 JSAPI 服务请求，目的是隐藏浏览器 AK，不是代理 `map.baidu.com` 消费级网页或其内部接口，也不意味着没有配额。**

它的限制是：

- 仍须申请百度开发者账号、浏览器端 AK、配置 Referer 白名单并承担配额；
- 仅适用于 JSAPI 能做的地图展示和路线规划；10 个途经点上限，没有矩阵、没有持续后台导航；
- 只能作为独立 WebView/网页路线预览存在，无法自然复用项目现有 MapLibre 地图、本地导航步骤语义、公交时刻和行程数据；
- 如果由项目共享服务器向所有用户提供该代理，还需额外的鉴权限流和防滥用，否则任何人可直接消耗项目 AK 配额。

### 6.4 Android 导航 SDK 与 URI API

- **[Android 导航 SDK](https://lbsyun.baidu.com/docs/android/android-navsdk/index)**：提供专业驾车导航、实时路况、路线规划、场景化引导和语音播报，并声明非营利产品可直接使用、商业用途参考使用须知。它需要引入百度的地图与导航 SDK，是另一个原生地图/导航体系，和项目当前“单一 MapLibre 地图、无外部导航 SDK”的产品选择相冲突，不是网页反代方案。
- **[Android 地图 SDK 的步行与骑行导航](https://lbsyun.baidu.com/docs/android/androidsdk/guide/navigation/walknavi)**：同样属于原生 SDK 导航，和项目当前导航引擎是两套实现。
- **[URI API](https://lbsyun.baidu.com/docs/webapi/mapadjustment/uri)**：官方文档确认可调起百度 App 或 Web 地图进行地图展示、路线规划和公交/驾车/步行导航；[Android 参数文档](https://lbsyun.baidu.com/docs/webapi/mapadjustment/uri/andriod)列出 `origin`、`destination`、`coord_type=wgs84`、`mode=driving|walking|riding|transit` 和必选 `src`。URI 方式不需要 AK（以当期文档为准），但必须有百度地图 App 才能执行 App 导航；`src` 是统计必选参数，缺失不保证服务。路线、语音、偏航与重算均由百度 App 自己处理，结果不回传给本项目。

### 6.5 官方条款与授权边界

[百度地图开放平台服务条款](https://lbsyun.baidu.com/docs/pcsa/law/open/law)（页面更新时间 2026-08-05）中的相关条款：

- **§2.2**：只可使用平台官方文档列明开放的功能和数据，不得直接存取、技术手段抓取或使用内部数据、图片、程序、模块或其他服务功能。
- **§3.3.2、§3.3.3**：禁止利用抓取工具、插件、外挂或非授权第三方工具获取原始数据；禁止未经许可预读取、缓存、下载、复制、存储或镜像服务内容。
- **§3.3.4**：禁止复制、翻译、修改或创造内容衍生品，禁止为服务创造或提供封装，包括在向他人提供的应用接口中使用或提供服务内容。
- **§5.2、§6.6**：若使用开放平台服务展示结果，须完整展示百度在结果中投放的广告，不得删除、遮蔽或修改审图号、版权标识、商标等权利声明。
- **§7.3**：须在隐私政策显著处披露使用百度服务，并提供百度地图开放平台隐私政策的链接，确保用户阅读确认。
- **§2.3、§2.6**：非商业目的可申请免费配额；商业目的使用服务或通过服务直接、间接获益须事先获得百度书面许可。

[技术服务授权页](https://lbsyun.baidu.com/cashier/auth)当前展示的商用授权已调整为“技术服务授权”，说明为仅限公司申请、个人暂不支持，并给出基础版 5 万元/年、尊享版 10 万元/年的标价（以百度最终商务确认为准）。即使接入官方 Web 服务 API，以下问题仍需向百度书面确认：

1. 本项目免费开源运营、由项目共享服务器转发结果，是否构成商业目的；
2. 后端把百度返回的路线归一化后分发给 App，是否落入 §3.3.4 的“封装/再提供”；
3. 自建服务器和自带 Key 用户是否受同一授权范围覆盖；
4. 是否允许在服务端保存任何路线结果，以及允许的保留期限。

**结论：** 不要把现有 Google 30 天共享缓存设计直接复制到百度。最保守的接入是路线正文只保留在当前请求和进程内存，不持久化、不共用缓存；共享官方服务器接入百度前，先完成书面授权确认。

## 7. 安全、隐私与运维评估

| 领域 | 消费级网页反代的问题 | 官方 Web API/URI 方案的控制点 |
| --- | --- | --- |
| 凭据与会话 | 页面 AUTH、Cookie 和多域令牌混在一起；共享 CookieJar 会跨用户污染；若代理要保存登录态，还会带来账号和风控关联问题 | Web API 用服务端 AK + IP/SN 校验，AK 不进 APK；URI 方案不使用项目密钥 |
| 出站与 SSRF | 整页反代要跟随大量静态、瓦片、全景和重定向域，容易把代理变成任意上游请求入口 | 固定 `api.map.baidu.com`，只允许固定路径和参数，禁止任意 URL、内网、环回和自动跟随重定向 |
| 数据与隐私 | 坐标、精确位置、IP、Cookie 可能经过新的第三方；页面定位和页面脚本带来额外数据流 | 仍需更新隐私说明和接收方；服务端不记录坐标、原始 IP、Token 和响应正文；外部 URI 只交当段目的地 |
| 配额与并发 | 网页没有公开配额和 SLA；共享出口会共用风控信誉，验证码或 403 会影响全部用户 | 官方配额可配置并记账；`SourceGuard` 式内存计数不能跨实例，若作为主源必须持久化或共享计数，并支持熔断 |
| 内容完整性 | 内部字段随版本变化，坐标可能是 BD09/墨卡托，解析错误或内容被改写会直接导致错误导航 | 只用官方 JSON 字段，严格验证 legs、steps、端点、折线、距离、时长、时间；异常一律失败关闭 |
| 可观测性 | 风控、验证码和 DOM 变化不一定以错误码出现；排障需要脱敏指标和快速降级开关 | 记录提供方、类型、结果、延迟和熔断状态，不记录坐标、URL、Token、原始 IP 或响应正文 |
| 回滚 | 上游变更后可能瞬时全线不可用；没有官方降级约定 | 以独立 provider 和开关隔离；失败时不静默把百度结果标成 AMap/Google，保留原有高德/Google/Transitous 路径 |

[开放平台隐私政策](https://lbsyun.baidu.com/docs/pcsa/compliance/openprivacy)要求开发者向最终用户告知并取得处理相关个人信息的授权。当前项目的隐私说明只披露了高德、Google、Transitous、Mapbox 等现有接收方；任何百度方案都需要同步修改应用内说明、第三方清单和发布材料。

## 8. 推荐方案

### 8.1 推荐顺序（首轮评估）

以下为 2026-12-27 首轮评估的建议。同日随后的正式可行性测试和离线复算之后，维护者决定在官方服务器上以受控方式接入百度地图网页来源（默认关闭），先按“高德优先、百度兜底”实现，当晚改为**百度优先、仅百度不可用时调用高德兜底**；其中“不以网页来源启动任何正式功能”的判断已被这一决定取代，实际形态与结果见第 13 节。

1. **默认保持现状：大陆使用高德。** 在没有真实用户规模下的失败率、覆盖缺口或额度压力证据前，新增第三套大陆路线提供方增加维护和授权成本，不扩大地区覆盖。先把问题定义为“高德具体在哪些路线、哪些模式下不够用”。
2. **需要百度导航体验：增加官方 URI 外部接管。** 这是最小改动、最稳妥的路径；不反代，不新增服务端接收方，也不影响当前路线服务。
3. **需要百度路线数据进入应用内：只评估官方 Web 服务 API。** 先确认授权和商务边界，再独立新建 `BAIDU` provider，保留统一 MapLibre 地图与本地导航；不要先接入项目共享官方服务器。
4. **需要百度网页地图展示：只评估官方 JSAPI 的 AK 代理 + 独立 WebView 页面。** 它可作为路线方案预览或试验功能，但不是当前 `NavigationEngine` 的替代品，也不作为中国大陆导航主链路。
5. **不以整页反代 `map.baidu.com` 启动任何正式功能。** 若为研究目的做 PoC，必须与主应用和共享额度隔离，并满足下一节的止损条件。

### 8.2 外部 URI 接管的建议形态

Android 端可构造如下意图（尖括号为占位符，最终参数以百度当期 URI 文档和真机为准）：

```text
baidumap://map/direction?origin=<lat,lng>&destination=<lat,lng>&coord_type=wgs84&mode=<driving|walking|riding|transit>&src=<source_id>
```

- 起点由外部地图自行定位，还是显式传当前起点，沿用当前外部导航的产品约定；现有高德路径只传目的地和名称。
- `origin`/`destination` 若同时携带名称，按官方格式编码并避免直接拼接用户可输入的特殊字符。
- 未安装百度地图时，再尝试官方 Web 页面入口；本次只读探测看到该入口可能 302 到明文 `http://map.baidu.com/...`，因此在 WebView 中不能盲目跟随，在系统浏览器中也要真机验证。
- 用户点击外部地图后，本应用仍以当前 `ExternalMapEngine` 做分段推进、距离提示和到达确认；不读取百度 App 的路线与转向。

### 8.3 官方 Web API 接入的条件

只有下列条件满足后，才建议开立“应用内百度路线”实现任务：

- 已取得百度书面确认：项目免费分发、共享服务器封装结果、自建服务器/自带 Key 场景均属于允许用途；
- 已明确使用个人配额还是企业授权，以及配额耗尽、封禁、商用授权变化的处理方式；
- 已选定提供方隔离方式：新 `BAIDU` 枚举、最低 App 版本或新合同版本，不让旧客户端收到不认识的 `provider`；
- 已同意不复制 Google 30 天缓存，并完成隐私说明、署名、审图号/广告展示要求的核对；
- 已完成固定公开地标的真机对照，证明百度路线在本项目重视的巡礼点场景下确比高德有不可替代的收益。

技术上优先顺序是：

```text
路线规划：Direction v2（驾车 / 步行 / 骑行 / 公交）
多点排序：RouteMatrix v2（驾车 ≤100 对；步行/骑行拆分为 ≤50 对）
输出处理：返回 GCJ-02 → 后端转 WGS-84 → 归一化 steps/maneuver/transit
应用内导航：继续由本项目 NavigationEngine 负责
```

### 8.4 JSAPI + WebView 的独立试验边界

如果产品明确需要展示百度地图的 Web 体验，可以做一个与现有主地图隔离的试验页：

- 只按官方文档配置 `/_BMapService` 反向代理，服务器端注入浏览器 AK 并设置 `BMAP_PROXY_URL`；
- 前端设置 `_BMapSecurityConfig.serviceHost`，不把 AK 暴露到页面，不复制百度消费者页面的内部资源；
- WebView 启用 HTTPS、限制可访问域、禁用文件访问、禁止在 SSL 错误时继续，不向页面暴露本应用的 Token、Cookie、定位桥或访问码；
- 该页面最多作为路线预览，不承诺后台语音和偏航；若要做完整导航，转 Android 导航 SDK 或外部 URI。

## 9. 若仍要验证网页来源：PoC 门槛

只有在取得百度明确书面许可、并且试验与正式用户流量完全隔离时，才值得进入只读或内部验证；以下任一项失败即 No-Go：

| 门槛 | 通过标准 |
| --- | --- |
| 授权与范围 | 有书面许可和明确的数据处理边界；试验不进入生产额度和共享官方服务器 |
| 会话与凭据 | 上游看不到项目的 Firebase Token、访问码、用户 Cookie、设备键或客户端 IP；不以共享 CookieJar 混合用户身份 |
| 出站与内容 | 固定主机与路径；不跟随任意重定向；拒绝 HTML、超大响应、未知结构、负耗时、缺步、NaN；异常零半成品 |
| 四类路线 | 驾车、步行、骑行、公交均能稳定取得并归一；无路线、跨城、限行、时间选项、并发和网络切换行为明确 |
| 坐标与路线 | 固定公开地标验证 WGS84/GCJ02/BD09 往返、折线连续性、步骤方向、距离和时长；与当前高德和百度 App 做预先登记的样本对照 |
| 矩阵 | 若作为大陆主源，必须覆盖多点排序；不能把网页无矩阵的问题留给客户端直线猜算 |
| 频率与风控 | 只做单请求级低频 smoke，不做压测；遇到 3xx、403、429、登录页、验证码或非预期 Content-Type 立刻停用并记录失败，不尝试通过验证 |
| 隐私与日志 | 用合成坐标、Token、IP 金丝雀检查日志、数据库、缓存、错误页和监控标签，命中数为零；路线正文不持久化 |
| 回滚 | 开关默认关闭；关闭后上游调用为零，原有 Google、高德、Transitous 路径和地区资产不受影响 |
| 导航体验 | 真机验证锁屏、后台、弱网、偏航、语音和进程回收；任何一项依赖网页壳而不可靠，就转原生 SDK 或外部 URI |

## 10. 待确认事项（首轮评估）

以下为首轮评估时的待确认事项，保留原样。与 v0.5.7 接入直接相关的部分已在第 13 节说明：旧客户端不带 `X-Anitabi-Baidu: 1`，不会收到 `provider: "BAIDU"`；自带 Key 与自建服务器不变；百度结果不保存、不缓存；矩阵不接百度。其余事项未随本报告关闭。

1. 项目免费开源且通过共享服务器转发，是否被百度认定为商业目的；§3.3.4 是否适用于后端归一化后的路线再分发。
2. 基础版/尊享版技术服务授权的实际额度、调用范围和是否覆盖开源项目与自建服务器用户。
3. 百度官方 Web API 对项目 `CHINA_OFFICIAL_MAP_ONLY` 区域的具体覆盖；官方文档仅声明路线规划覆盖中国大陆。
4. 官方 Web 服务在真实巡礼点、多段行程、步行/骑行/公交场景下，是否比当前高德带来可量化的路线质量或覆盖收益。
5. 若启用官方百度主源，旧版 App、已保存行程、自带 Key 和自建服务器用户如何平滑升级，最低 App 版本如何设置。
6. 百度官方 Web 页面入口的重定向、WGS-84 落地精度、未安装百度 App 时的回退，需要大陆 Android 真机验收。
7. 若考虑官方小客车标准导航的刷新/偏航接口，需要确认手机端适用性、高级权限、额度和价格。

## 11. 参考资料

### 百度地图官方资料（2026-12-27 访问）

- [百度地图开放平台服务条款](https://lbsyun.baidu.com/docs/pcsa/law/open/law)
- [百度地图开放平台技术服务授权服务协议](https://lbsyun.baidu.com/docs/pcsa/law/open/law-commercial)
- [技术服务授权页](https://lbsyun.baidu.com/cashier/auth)
- [路线规划服务（Direction API）概览](https://lbsyun.baidu.com/docs/webapi/directionv2/direction-api-v2)
- [驾车路线规划](https://lbsyun.baidu.com/docs/webapi/directionv2/webservice-direction/dirve)
- [步行路线规划](https://lbsyun.baidu.com/docs/webapi/directionv2/webservice-direction/walking)
- [骑行路线规划](https://lbsyun.baidu.com/docs/webapi/directionv2/webservice-direction/cycling)
- [公交路线规划](https://lbsyun.baidu.com/docs/webapi/directionv2/webservice-direction/transit)
- [批量算路 RouteMatrix](https://lbsyun.baidu.com/docs/webapi/routematrix/routchtout)
- [开发者权益与配额](https://lbsyun.baidu.com/solutions/privilege)
- [地图 JSAPI 4.0 概述](https://lbsyun.baidu.com/docs/jsapi/jsapi4/index)
- [JSAPI 4.0 路线规划](https://lbsyun.baidu.com/docs/jsapi/jsapi4/guide/lbs/route)
- [JSAPI 4.0 使用代理保护 AK](https://lbsyun.baidu.com/docs/jsapi/jsapi4/guide/concepts/proxy)
- [Android 导航 SDK 概述](https://lbsyun.baidu.com/docs/android/android-navsdk/index)
- [URI API 概览](https://lbsyun.baidu.com/docs/webapi/mapadjustment/uri)
- [URI API Android 端](https://lbsyun.baidu.com/docs/webapi/mapadjustment/uri/andriod)
- [URI API Web 端](https://lbsyun.baidu.com/docs/webapi/mapadjustment/uri/web)
- [百度地图开放平台产品和服务隐私政策](https://lbsyun.baidu.com/docs/pcsa/compliance/openprivacy)
- [小客车标准导航 API](https://lbsyun.baidu.com/docs/webapi/api_navigate/passenger-car-apinavigate)

### 项目内主要依据

- [README.md](../README.md)
- [PRIVACY.md](../PRIVACY.md)
- [SECURITY.md](../SECURITY.md)
- [docs/BUILD.md](BUILD.md)
- [docs/GOOGLE_QUOTA_BILLING.md](GOOGLE_QUOTA_BILLING.md)
- [Android 地区模型 RegionalRouting.kt](../app/src/main/java/cn/anitabi/navigator/core/model/RegionalRouting.kt)
- [Android 路线请求合同 RoutesApi.kt](../app/src/main/java/cn/anitabi/navigator/data/network/backend/RoutesApi.kt)
- [Android 后端客户端 BackendApi.kt](../app/src/main/java/cn/anitabi/navigator/data/network/backend/BackendApi.kt)
- [Android 导航服务 NavigationService.kt](../app/src/main/java/cn/anitabi/navigator/navigation/NavigationService.kt)
- [Android 导航引擎 NavigationEngine.kt](../app/src/main/java/cn/anitabi/navigator/core/navigation/NavigationEngine.kt)
- [Android 外部地图 ExternalMapLauncher.kt](../app/src/main/java/cn/anitabi/navigator/navigation/ExternalMapLauncher.kt)
- [后端 v3 路由分发](../backend/src/routing/v3.ts)
- [后端 Google 网页旁路](../backend/src/web/google.ts)
- [后端网页源保护 SourceGuard](../backend/src/web/source-guard.ts)
- [后端出站主机清单](../backend/deploy/egress-hosts.json)
- [后端出站策略说明](../backend/deploy/EGRESS_POLICY.md)

## 12. 评估记录

| 日期 | 动作 | 结果 |
| --- | --- | --- |
| 2026-12-27 | 通读项目文档与源码 | 确认单 MapLibre/WGS-84 地图、地区固定选择提供方、本地 `NavigationEngine`、外部 URI 接管与受控 Google 网页旁路 |
| 2026-12-27 | 四路独立复核 | 分别覆盖网页反代技术、项目适配、百度官方接口与授权、安全隐私运维，结论一致 |
| 2026-12-27 | 公开网页只读探测 | 观察多域资源、Cookie、AUTH、验证码组件、内部路线查询、带参 `/direction` 重定向及路线组件 App 唤起；未登录、未处理验证码 |
| 2026-12-27 | 形成报告 | 仅新增本报告；未改业务代码、依赖、配置或数据库，未提交 commit |
| 2026-12-27 | 正式可行性测试 | 服务器一次性容器，12 组公共地标 × 4 方式 × 3 轮 = 144 个主请求全部 HTTP 200、`result.error=0`，三轮无 3xx/403/429/验证页；高德对照 48 次中 43 成功、5 缺失；详见第 13 节 |
| 2026-12-27 | 按批准门槛离线复算 | 只用既有产物重新计算，未发起新请求：道路三方式的阻断项为端点吸附和源转向码一致率，转向改由折线几何推导；公交城内首选方案通过，跨城 p09、p10 不接 |
| 2026-12-27 | v0.5.7 接入 | 官方服务器接入受控的百度地图网页来源（`ANITABI_WEB_BAIDU_ENABLED` 默认关闭）；新增 `BAIDU` 提供方、`X-Anitabi-Baidu: 1`、出站主机 `map.baidu.com:443`、在线冒烟脚本与文档更新；最初的顺序为高德优先、百度兜底，当晚修订为百度优先 |
| 2026-12-27 晚些时候 | 顺序修订（维护者指令） | 官方服务器上带 `X-Anitabi-Baidu: 1` 的新版中国大陆步行、骑行、驾车和市内公交改为百度优先；百度不可用（未配置、暂停、失败、超时、无路线）时再由高德在剩余请求预算内兜底；旧版 App、开关关闭、自带 Key、自建服务器仍走高德；正式测试数据与门槛结论不变（见 13.8） |

## 13. 正式可行性测试与接入结论（2026-12-27）

### 13.1 最终判定与接入形态

正式测试按维护者批准的严格门槛执行，并在不发起新请求的前提下用既有产物离线复算（`REPORT_APPROVED.md`）。原始百度源数据四路均未达到“全部门槛通过”：道路三方式的阻断来自坐标吸附和转向码语义不一致（不是解码错误）；公交城内首选方案通过，失败集中在跨城路线。按计划执行“修解析再测”：后端对道路步骤改用折线几何推导转向（见 13.4），公交只接市内首选方案。修复后交付给 App 的转向与折线由同一份几何产生，端点偏差逐点有说明；据此 v0.5.7 接入步行、骑行、驾车和市内公交，跨城公交不接。

| 方式 | 原始源数据严格门槛 | 阻断项 / 通过项 | 接入决策 |
| --- | --- | --- | --- |
| 步行（walk） | FAIL | 端点吸附 >100 m：p03、p06、p12；源转向码 vs 折线一致率 89.51% < 95%。可达性、时延、接缝、折线长度、对高德距离中位均通过 | 接入（百度优先来源）。转向改由步骤折线几何推导后交付 App；行程端点保留用户请求的坐标（与高德同规则）；百度不可用时高德兜底 |
| 骑行（cycle） | FAIL | 端点吸附 >100 m：p03、p06、p12；转向码一致率 84.80% < 95%；其余基础门槛通过 | 接入（百度优先来源），转向同上；百度不可用时高德兜底 |
| 驾车（nav） | FAIL | 端点吸附 >100 m：p03、p06、p09、p12；转向码一致率 90.67% < 95%；其余基础门槛通过 | 接入（百度优先来源），转向同上；百度不可用时高德兜底 |
| 公交（bt） | FAIL | 城内首选方案通过：首选公交 36/36 方案、69/69 段字段齐全且有真实折线，首选总时间对高德中位差 11.48%；跨城公交 p09 路线合理性 FAIL、p10 车站↔折线起点 198.9 m FAIL；备选选项无 `geo` | 只接入市内公交的首选方案（百度优先来源，百度不可用时高德兜底）；跨城公交不接。到达时间、限定车种、路线偏好等现有规则照旧 |

v0.5.7 的最终形态（2026-12-27 晚些时候按维护者指令修订）：**官方服务器上百度地图网页来源优先、高德兜底**。

- 仅官方服务器；仅在 `ANITABI_WEB_BAIDU_ENABLED=1`（默认 0，只有 `"1"` 打开）；仅当新版 App 在请求里带上 `X-Anitabi-Baidu: 1` 且该行程按地区应使用高德（`expectedProvider` 为 `AMAP`）。
- 步行、骑行、驾车和市内公交先问百度。百度未配置或已暂停（来源被拦截、连续失败后的停用期），或请求失败、超时、回答没有路线时，服务器在剩余请求时间内改向高德查询同一条路线；请求里带到达时间、车种或路线偏好时直接按高德规则处理。请求参数本身无效（`INVALID_ARGUMENT`）不兜底。
- 百度回答的响应 `provider` 为 `"BAIDU"`，由高德回答（含兜底）的响应 `provider` 为 `"AMAP"`；App 按实际来源标“百度地图”或“高德地图”。坐标仍统一为 WGS-84；路线矩阵不接百度，排序继续走高德和现有直线估算。
- 旧版 App（不带 `X-Anitabi-Baidu: 1`）、开关关闭、用户自带 Key 和自建服务器仍走高德，行为不变；跨城公交不经过百度。
- 百度来源是**匿名网页接口** `map.baidu.com`：只发 GET，无账号、无 Cookie、无开发者 AK，请求附带页面超时降级占位 `seckey=-1,-1`。百度收到的是服务器换算后的起终点坐标、出行方式和时间（公交还有出发时间）；看到的是服务器 IP，不是设备。服务器不保存、不缓存百度路线结果；日志只记来源状态事件（`baidu_road_used`、`baidu_transit_used`、`baidu_web_blocked` 等），不含坐标。App 在显示百度路线时注“百度地图”，显示高德路线时注“高德地图”。

### 13.2 测试环境、样本与预算

- 时间：2026-12-27（UTC 08:58–09:07，北京时间 16:58–17:07）。
- 环境：服务器一次性容器（root，`--network host`，基于 `anitabi-api:v3-1793169`，Node v24.14.0），按正式实现的请求格式直接向百度网页接口发起请求，不经过项目路由接口，不接触生产账本。测试脚本与产物只放在本地 scratchpad 和服务器上的临时目录。
- 样本：12 组公共地标 × 4 种方式（walk / cycle / nav / bt）× 3 轮 = **144 个主请求**；另做高德对照 **48 次**。12 组地标为：p01 北京天安门→北京站、p02 上海人民广场→静安寺、p03 镇江金山寺→西津渡、p04 拉萨布达拉宫→大昭寺、p05 海口万绿园→假日海滩、p06 武汉黄鹤楼→龟山电视塔、p07 北京天安门→故宫太和殿、p08 杭州三潭印月→断桥残雪、p09 北京站→天津站（跨城）、p10 广州塔→深圳市民中心（跨城）、p11 上海虹桥站→浦东国际机场、p12 丽江古城→束河古镇。
- 百度请求预算上限 180 次，实际用掉 149 次（1 次预检响应因容器目录权限未捕获 + 4 次 pilot + 144 次主测试），剩余 31 次未再消耗。主请求最小起始间隔 1099 ms，串行、无并发。
- 高德对照 48 次全部用完：43 次成功、5 次缺失——p02 bt `fetch failed`、p12 walk `fetch failed`、p03 bt 无方案（`transits: []`）、p09/p10 walk `OVER_DIRECTION_RANGE`（20803）。缺失不计入百度失败，也不参与中位数。因此高德配对数：walk n=9、cycle n=12、nav n=12、bt n=10。
- 首轮预检因目录权限未捕获响应的那个请求仍计入 149 次预算；144 次主测试全部完整解析。

### 13.3 可达性、稳定性与时延

- 144/144 个主请求返回 HTTP 200、`result.error=0`；三轮各 48/48，均无 3xx、403、429 或验证页。
- 有路成功率：四路均 36/36（p08 也返回了路线，并非无路样本；按计划排除 p08 后为 33/33）。

| 指标（门槛） | walk | cycle | nav | bt |
| --- | --- | --- | --- | --- |
| 服务器耗时 p95（≤3 s） | 971.5 ms | 741.2 ms | 966.7 ms | 904.9 ms |
| 最大单次耗时 | 1121.8 ms | 749.6 ms | 1018.6 ms | 1036.3 ms |
| 步骤/段接缝最大（≤30 m） | 11.99 m | 0 m | 0 m | 站点端点见 13.5 |
| 折线长度与报告距离最大差（≤5%） | 0.453% | 0.594% | 0.369% | 可信段 0.352% |
| 对高德距离差绝对值中位（≤15%） | 2.632%（n=9） | 2.290%（n=12） | 12.653%（n=12） | 3.395%（n=10） |
| 源转向码与折线一致率（≥95%） | 89.51% | 84.80% | 90.67% | 无转向字段 |

折线长度差的中位数：walk 0.117%、cycle 0.109%、nav 0.170%、公交可信段 0.009%。接缝超过 50 m 的为 0；walk 唯一的接缝来自 p10 三轮各一处 11.99 m，cycle、nav 全部为 0。

### 13.4 道路：转向为何不达标，以及几何归一化

- **源转向码一致率不达标。** 按最初的末端→下一起点口径（当前步折线末端约 10 m 弦的航向 → 下一步起点约 10 m 弦的航向）比较：walk 1485/1659 = 89.51%、cycle 837/987 = 84.80%、nav 758/836 = 90.67%，均低于 95%。复核发现该口径有方法偏差：百度把不少转弯弧画在 step 末尾内部，会让真实转弯被误判为直行；改用“主导局部转弯”口径（step 内逐点取前后 10 m 弦，取最大局部转弯角）复核为 walk 86.62%、cycle 72.95%、nav 93.30%，仍低于 95%（nav 剔除掉头/左后方码后为 95.57%，walk/cycle 仍远低于）。把无文档语义的扩展码全部假设为通过，主导口径上界也只有 walk 86.88%、cycle 73.51%、nav 93.38%，结论不依赖排除码处理。
- **根因是源数据里转向码与折线的布局不一致，不是解码错。** 折线长度与报告距离最大差不到 0.6%、接缝 0–11.99 m，证明几何解码正确。但源折线有时把转弯放在步骤末端边界，有时已在步骤内部完成：nav 的“掉头”码 5 在 tail→next-start 口径下只有 6/22 相符、start→start 口径 22/22；nav 的“左转”码 7 为 tail 65/102、start 96/102；而“靠左”码 9 为 tail 330/330。p01 第 5 步（nav，“右转进入建国门内大街”）tail +68° 符合、start −171° 不符；p04 第 3 步（nav，“左转进入林廓北路”）tail 0° 不符、start −90° 符合。指令文本与转向码也呈现同样的混合。
- **产品补救：由折线几何推导转向。** 后端归一化不再直接把百度源转向码交给 App，而是在“当前步末尾 + 下一步开头”的合并窗口内（距边界 30 m 以内、12 m 弦、合并窗口 45 m）定位最大有符号航向变化，按角度映射到现有 maneuver 词和 `TurnKind`：|角|<20° 直行，20–45° 微左/右，45–120° 左/右，120–160° 急左/右，≥160° 调头；最后一步固定为到达；环岛、轮渡等几何表达不了的保留上游语义，缺折线时回退旧映射。几何在客户端同精度（precision-5 量化）的折线上计算，确保交付的转向与折线一致；原 `DRIVE_TURNS` 的渡口码（15/16）、环岛码（14）已按百度枚举修正。单测锁定语义边界与实样本（如驾车 fixture 的 step0/step4 为左转、step5 为右转），并对 walk/cycle/drive fixtures 全量断言 maneuver 与返回折线一致。App 侧 `NavigationEngine` 为 `BAIDU` 设显式分支（与高德一样按步骤终点命名），`turnKindOf` 直接接受 `TurnKind` 名和归一化后的词。
- **端点吸附不修坐标。** walk/cycle 超过 100 m 的端点全部由响应明确返回的 `spt` 吸附解释；nav 响应只回显请求点、不返回 `spt`，其超限端点按同地点步行入口与几何推断为道路/停车场入口吸附（见 13.5）。接入后行程端点仍保留用户请求的坐标，折线保留百度返回的真实几何。

### 13.5 端点、车站偏差（>100 m）

道路三方式（三轮数值相同，取每对最大值）：

| 方式 | 样本 | 地点与端点 | 偏差 | 归因 |
| --- | --- | --- | ---: | --- |
| walk / cycle | p03 镇江金山寺→西津渡 | 起点镇江金山寺 | 432.3 m | POI 入口吸附（源 `spt` 偏移 426.9 m） |
| walk / cycle | p03 | 终点西津渡 | 550.3 m | POI 入口吸附（源 `spt` 偏移 550.3 m） |
| walk / cycle | p06 武汉黄鹤楼→龟山电视塔 | 终点龟山电视塔 | 367.6 m | POI 入口吸附（`spt` 偏移 368.8 m） |
| walk / cycle | p12 丽江古城→束河古镇 | 终点束河古镇 | 132.4 m | POI 入口吸附（`spt` 偏移 132.4 m） |
| nav | p03 | 起点镇江金山寺 | 434.8 m | 推断 POI 入口吸附（距步行 `spt` 12.6 m） |
| nav | p03 | 终点西津渡 | 398.2 m | 推断车行道路/停车场入口吸附（与步行入口相差约 941 m） |
| nav | p06 | 终点龟山电视塔 | 392.5 m | 推断 POI 入口吸附（距步行 `spt` 24.4 m） |
| nav | p09 北京站→天津站 | 终点天津站 | 116.5 m | 推断道路/站区入口吸附 |
| nav | p12 | 终点束河古镇 | 162.9 m | 推断 POI 入口吸附（距步行 `spt` 50.9 m） |

公交：p10 广州塔→深圳市民中心首方案第三段“南沙至深圳前海线（广州蕉门公交总站—深圳前海湾地铁站）”的上车站广州地铁横沥站坐标，距该段折线起点 **198.9 m**（三轮相同）；备选 plan 3 的跨市公交上车站偏差 275.6 m。其余首方案上下车站↔折线端点都在 100 m 内（p95 5.896 m，中位 0.008 m）。

### 13.6 公交：城内首选方案通过，跨城不接

- **字段齐全、有真实折线。** 首选公交 36/36 方案、69/69 段字段齐全：线路名、上下车站、坐标、站数、距离/时间、真实折线均有；把范围放宽到所有 162 个方案的首个选项，162/162 方案、335/335 段同样齐全且有 `geo`。但后续备选选项 82 个、120 段全部没有 `geo`（0/120），所以只取首选方案。
- **时间算术闭合，但等车余量只能推导。** `ext.time` 与 `arrive_time − depart_time` 36/36 完全一致；`ext.time − (Σline.time + Σwalk.time)` 恒为正，分布在 150–2100 s（中位 600 s），36/36 闭合。上游没有显式的等车字段，等车余量由差值得到。接入实现直接采用上游总时长，不把推导出的等车时间当作上游给出的分项。
- **总时间与高德的可比性。** 首选公交总时间对高德的中位差为 11.48%（绝对值，门槛 ≤25%，n=10，带符号 −1.574%）；距离中位差 3.395%（n=10）。该中位数通过，但不能掩盖 p09 的单对异常。
- **跨城公交不接。**
  - p09 北京站→天津站：百度三轮首选 178677 m / 14852 s（4 h 07 min），路径为地铁 10 号线外环→首都机场线→首都机场巴士天津东站线→轨道交通 2 号线，经机场绕行；高德 131583 m / 7080 s（1 h 58 min），经北京南—天津城际列车。距离 +35.8%、时间 +109.8%，属于源路线不合理，FAIL。
  - p10 广州塔→深圳市民中心：首选第三段上车站坐标距该段折线起点 198.9 m，超过 100 m 门槛，FAIL。
  - 两者都不能靠解析修复。百度对跨城公交返回 `result.type=48` 等，归一化层直接拒绝；这类请求不经过百度，仍按原规则由高德处理。城内首选方案中不满足质量门槛的样本也不会强行接入。
- **接入方式。** 百度公交只接受出发时间，不接受到达时间、车种和路线偏好；线路名与途经站名由 `qt=bsl` 线路详情补齐，方案缺折线时先以 `qt=blg` 补齐，仍缺就丢弃该方案。由于交付 App 的百度公交一律带真实折线，客户端不做虚线或直线降级。

### 13.7 未验证与已知边界

- 未在 Android 真机或中国大陆真实用户流量上验证；正式测试只覆盖 12 组公共地标、3 轮和串行低频请求。
- 百度网页接口不是文档化 API，无 SLA、无公开配额；改版、验证码或封禁可能随时发生。因此默认关闭，只作官方服务器上带标记的新版中国大陆行程的优先来源；百度不可用、失败、超时或没有路线时由高德兜底（高德也失败时照实报错），不静默替换成别家；来源被拦截时记 `baidu_web_blocked` 并自动停用一段时间。
- 道路端点可能被百度吸附到 POI 或道路入口（见 13.5），最大偏差 550.3 m（p03 终点西津渡）；跨城公交不接；公交备选方案不使用；公交到达时间、限定车种和路线偏好不走百度。
- 路线矩阵不接百度，排序仍按高德距离或现有估算。
- 用自己的 Key 或自建服务器没有百度来源；旧版 App 不带 `X-Anitabi-Baidu: 1`，不会收到 `provider: "BAIDU"`。

### 13.8 顺序修订说明（2026-12-27 晚些时候）

本节记录在上述正式测试与接入之后、同日晚些时候按维护者指令做出的顺序调整。**正式测试的全部数据、门槛与判定不变**（13.2–13.6），只改官方服务器上的路由顺序：

- 官方服务器上，带 `X-Anitabi-Baidu: 1` 的新版 App 请求中国大陆的步行、骑行、驾车和市内公交时，**百度地图网页来源优先**：先按 13.1 的开关、地区和请求头条件问百度，百度成功即返回 `provider: "BAIDU"`。
- **仅百度不可用时调用高德兜底**：百度未配置（开关关闭或未启用）、已暂停（被拦截或连续失败后的停用期）、请求失败、超时，或者回答没有路线（`NO_ROUTE`）时，服务器在剩余请求时间内向高德查询同一条路线，返回 `provider: "AMAP"`；剩余时间用尽或高德也失败时照实报错。请求参数本身无效（`INVALID_ARGUMENT`）不兜底。
- **旧版 App（不带 `X-Anitabi-Baidu: 1`）、服务器关闭开关、自带 Key、自建服务器仍走高德**，行为与修订前一致；路线矩阵不变（仍走高德或现有估算）；带到达时间、车种或路线偏好的公交，以及跨城公交，不经过百度，直接按原高德规则处理。
- 隐私与数据流不变：百度仍是匿名网页接口（无账号、无 Cookie、无开发者 AK，`seckey=-1,-1`，服务器发送换算后的起终点坐标、出行方式和时间，百度看到服务器 IP），结果不保存、不缓存，日志只记来源状态不含坐标。由于现在是百度优先，满足条件的新版大陆请求会先把起终点坐标发给百度；百度不可用后再向高德查询。
- 地图与署名按实际 provider 显示：百度成功时标“百度地图”，回退高德时标“高德地图”；同一行程里可能混有两家的段。
