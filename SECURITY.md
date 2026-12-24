# 安全策略

## 报告安全问题

仓库目前没有公开的私密联系地址。如需报告漏洞，请先新建一个不含漏洞细节的公开 Issue，只说明希望与维护者私密沟通，并等待维护者提供后续渠道。不要在公开 Issue、截图或日志中粘贴 Token、API Key、服务账号文件、VPS 凭据、签名材料、密码或精确家庭位置。

报告时请尽量提供应用版本、Android 版本、可重复步骤和已经脱敏的错误类型，不要提供真实坐标、动画名称、搜索词或路线正文。

## 客户端与服务端密钥边界

- APK 里的地图令牌只有一个 Mapbox 公开访问令牌（`pk.`），只开放样式、字体和瓦片读取权限，并在 Mapbox 账户里设置用量告警。它不得具有任何写入或私有数据权限。从 v0.4 起 APK 不再包含 Google Navigation Android Key。从 v0.4.3 起，APK 带有高德定位 SDK 用的 Android Key；它和服务端的高德 Key 是两把，只对本应用的包名和签名证书有效。
- 从 v0.5.0 起，用户可以在应用里填写自己的 Google、高德、Mapbox Key 和自建服务器的连接码。它们用 Android Keystore 加密保存，只发给各自所属的服务，不进入日志、异常信息、崩溃报告和备份。连接码只接受 HTTPS 地址，请求不跟随跳转。官方登录令牌不会发给自建服务器。
- 只有 `data/network/direct` 可以直接访问 Google Routes、高德 Web 服务和 Transitous，由源码审计检查。
- Firebase Android 配置不作为服务端凭据使用，并由源码审计阻止误提交。
- Google 服务账号私钥只保存在受限的服务端或部署密钥位置，不进入 APK、源码、Git、应用日志或发布附件。
- 项目的高德 Web 服务 Key 与数字签名私钥只从后端只读 secret 文件注入，不进入 APK、源码、Git、日志、备份或发布附件。
- Transitous 不需要密钥；后端、手机和自建服务器都以标明项目身份的 User-Agent 调用，并按日自限查询次数。
- 自建服务器（`backend/own/`）的访问码和 Key 只放在它自己的 `secrets/` 目录里，已在 `.gitignore` 和 `.dockerignore` 中排除；访问码按摘要、以固定时间比较。
- Release keystore 必须位于项目工作区外。GitHub Actions 只从加密 Secrets 恢复到临时目录。
- 丢失固定签名私钥后无法为现有安装提供可覆盖升级的 APK，因此必须保存受保护的离线备份。

## 数据与隐私边界

- 应用使用 Firebase 匿名鉴权，不要求邮箱、姓名或密码。
- Firebase Analytics 和 Crashlytics 默认关闭，分别取得用户同意后才启用，并支持撤回。
- 路线请求默认只把 WGS-84 坐标、模式、优化目标和时间发送到项目自建 HTTPS API；用户改选自己的 Key 或服务器后，只发给所选的一方，失败时不换用其他方式。对项目 API，Android 不能选择提供方；Android 与后端使用同版本、经批准的地区数据独立判定完整行程。
- 中国大陆/官方地图专用区只允许高德，日本公交只允许 Transitous，其他行程只允许 Google。地区缺失、损坏、版本不符、边界不确定、重叠或跨提供方行程均在计费和上游调用前失败；任何提供方或坐标系不一致的响应都会被丢弃。后端只返回 WGS-84。
- 地图瓦片由 Android 直接从 Mapbox 加载，Mapbox 会收到设备 IP 和浏览范围；具体见隐私政策。
- Google、高德与 Transitous 的路线矩阵、折线、步骤、预计时间和公交详情仅保存在进程内存中，不持久化到 Room、SharedPreferences、文件或备份。持久化坐标保持 WGS-84。
- 应用的行程持久化只保存用户选择的作品、巡礼点、起终点、顺序、设置、完成状态和导航状态；从“当前位置”规划的行程，起点就是规划时用户所在的位置。本机还会保存导览与遥测同意设置、公共数据缓存和 Firebase 匿名鉴权状态；应用关闭 Android 系统备份与设备迁移。
- 服务端日志不得记录 Token、原始 IP、坐标、动画名称、搜索词、请求正文、上游 URL、Key、签名或任何提供方响应正文。HMAC-IP 限速状态必须有空闲淘汰和硬容量上限。
- Google 月度及高德日/月计费额度在 SQLite 中按提供方与类别原子预留；配置缺失、账本损坏、恢复回退或全局计费关闭时对应上游必须 fail closed。Google 另有每台设备每天的上限，设备只以服务器密钥对匿名 UID 计算的 HMAC 摘要记录。调高 Google 的上限前，必须先在 Google Cloud 设好预算提醒和每日配额（见 [Google 用量与付费](docs/GOOGLE_QUOTA_BILLING.md)）。Transitous 不计费，它的每日自限只在后端进程内存中计数。
- 官方服务器把 Google 的步行、驾车和骑行结果在 SQLite 里最多缓存 30 天，以密钥摘要为索引，不含请求坐标和用户标识；公交从不缓存。缓存在账本旁边单独的文件里，不进入备份，坏了也不影响账本。

详细数据处理方式见 [隐私政策](PRIVACY.md)。

## 发布要求

每个公开 APK 必须通过测试、Android Lint、R8 Release 构建、源码与 APK 密钥审计、固定签名验证、SHA-256 校验以及 [发布检查清单](docs/RELEASE_CHECKLIST.md)。v0.2.5 在 [双地图发布门禁](docs/V0.2.5_RELEASE_GATE.md) 状态不是精确的 `READY`、受保护 Release Environment 未批准或未钉住标签提交，或生产地区资产缺失/校验不符时，标签工作流必须拒绝发布。

从 v0.4 起 APK 不再包含高德的地图、导航和搜索 SDK，也不再包含 Google Navigation SDK；APK 内容审计会拒绝含有这些类的安装包。高德的 SDK 里只有定位 SDK 可以随 APK 发布（v0.4.3 起）。
