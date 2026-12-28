# Transitous 路由使用沟通记录

Transitous 官方政策要求项目为 FOSS/非营利，并要求正确的 User-Agent、正式 API 地址和可见的数据来源链接；对于可能造成较高负载或对负载有疑虑的用法，官方建议提前联系。政策没有要求等待明确批准后才能启用。

以下原始说明已于 2026-07-29 通过官网列出的 Matrix 社区发送，用于主动告知项目的低频路由用途。联系是负载沟通记录，不是应用功能的审批门槛。原消息最后错误地把“获得批准”写成启用条件；这是发送者对政策的误读，不是 Transitous 的要求，已在 v0.1.3 中纠正。

## v0.6.0 复核

2026-12-28 查阅了 [Transitous 使用政策](https://transitous.org/api/)。站间箭头和到站提醒使用已有路线中的站序、坐标与时刻，在手机上计算。它们不会逐站轮询 Transitous。离线地图来自 OpenFreeMap，导出文件排除第三方路线。用户主动预览调整后的行程可能查询新的路线，仍受原有请求限制。数据来源见 [Transitous 的来源清单](https://transitous.org/sources/)。

## 沟通内容（产品品牌名已更新）

Subject: Permission request for low-volume routing use by 巡礼手帳

Hello Transitous maintainers,

I am developing 巡礼手帳, a personal, non-commercial Android pilgrimage navigation app. The source code is public under GPL-3.0-or-later at https://github.com/realMisakaMikoto/anitabi, and APKs are distributed for free through GitHub Releases only.

The app would use `https://api.transitous.org/api/v6/plan` only after explicit user actions:

- at most 8 selected stops per tour;
- sequential point-to-point requests to build one itinerary;
- cached generated tours for offline continuation;
- rerouting only after arrival, a missed connection, or sustained deviation;
- at least 60 seconds between deviation reroutes;
- no bulk data download, background crawling, analytics, advertising, or commercial use;
- User-Agent: `AnitabiNavigator/0.1.2 (https://github.com/realMisakaMikoto)`.

The public transit feature is disabled by default and will remain disabled unless you approve this routing usage. Please let me know whether this usage is acceptable and whether you require additional limits or attribution.

Thank you,

realMisakaMikoto / https://github.com/realMisakaMikoto

## 后续处理

1. 保存维护者提出的附加限制，并落实到代码、发布检查清单和文档。
2. 不公开对方不希望公开的个人信息。
3. 每次发布重新检查 <https://transitous.org/api/>；如果政策或项目请求负载变化，重新评估并主动沟通。

## v0.4：改由后端调用

v0.2.1 到 v0.3.1 不使用 Transitous。从 v0.4 起，日本行程的公共交通重新使用 Transitous，但请求改由项目后端发出，手机不直接访问 Transitous：

- 只调用 `https://api.transitous.org/api/v6/plan`，每段行程一次点对点查询；
- User-Agent 为 `AnitabiNavigatorBackend/0.4 (+https://github.com/realMisakaMikoto/junrei_navi)`，可用 `ANITABI_TRANSITOUS_USER_AGENT` 覆盖；
- 默认关闭，部署时以 `ANITABI_TRANSITOUS_ENABLED=1` 打开；后端每日自限 2,000 次查询（`ANITABI_TRANSITOUS_DAILY_LIMIT`），所有用户共享；
- 公交行程不会因为偏离路线自动重算。离开一个地点之后，或要坐的车没赶上时，导航会把后面的路再查一次；用户手动刷新后续公交、继续中断的行程时也会查（2026-12-25 按实际行为更正：从 v0.4 起就是这样，这里原来写成“只在用户手动刷新或恢复时查询”）；
- 应用界面在使用 Transitous 的行程上显示「公共交通数据：Transitous 及其开放数据来源 · transitous.org」。

负载或用法与上面不同时，应在发布前重新告知维护者。

## v0.5：少数用户直接调用

默认仍由项目后端调用，以上各条不变。用户改选“路线服务”后，日本公交的请求改由他们自己发出：

- 选“自己的 Key”：手机直接调用同一个 `plan` 接口，User-Agent 为 `AnitabiNavigator/<版本>`，带项目地址；每台手机每天最多 200 次。
- 选“自己的服务器”：由自建的后端调用，User-Agent 与项目后端相同；每台服务器每天最多 500 次。
- 查询方式、触发时机、请求间隔和界面上的署名都与 v0.4 相同。从 v0.5.1 起多一种触发：离行程的起点还远，或最后要补去它时，导航会查一次去那里的路。

预计总量不会增加，只是同样的查询分散到更多来源。是否需要另行告知维护者，由项目维护者在发布后决定。
