# 巡礼手帳 v0.5.0

## 本次更新

设置里多了“路线服务”，可以选路线向谁查：

- **官方服务器**：默认选项，和以前完全一样，不用填写任何东西。查询次数由所有用户共用。
- **自己的 Key**：手机直接向 Google 和高德查询，用你自己申请的 Key，额度只归你用。日本的公交来自 Transitous，不用 Key。申请方法见 [KEYS.md](https://github.com/realMisakaMikoto/junrei_navi/blob/main/docs/KEYS.md)。
- **自己的服务器**：向你或朋友搭建的服务器查询，粘贴一行连接码就能用。搭建方法见 [SELF_HOST.md](https://github.com/realMisakaMikoto/junrei_navi/blob/main/docs/SELF_HOST.md)。

选了后两种以后，查路线时不再联系官方服务器，也不做匿名登录。查不到时只会说明原因，不会悄悄换成别的服务。

同一页还可以填自己的 Mapbox 令牌。不填就继续用应用自带的地图。

Key 和连接码加密后只存在手机上，粘贴后只显示末尾四位或服务器的域名，不会进入备份和日志。

不想换的话什么都不用做：更新后仍使用官方服务器，已保存的行程不受影响。

## 兼容与已知限制

Android 8.0（API 26）及以上，需要支持 OpenGL ES 3.0；应用版本 `0.5.0`，版本代码 `20`。沿用既有签名证书，从 v0.4.x 或 v0.3.1 都可以直接覆盖安装，不要先卸载。已经装了 v0.4.2 或更高版本的手机会自己找到并下载这一版，你只需在系统弹窗里点“更新”。

- “自己的 Key”和“自己的服务器”是新功能，还没有用真正的 Google Key 和高德 Key 查过路线，只用模拟的回答测过。日本的公交在模拟器里实际查过。遇到问题可以随时换回官方服务器。
- 尚未在真机上验证。
- 高德要选“Web服务”类型的 Key，不要选“Web端(JS API)”，后者用不了。
- 应用按这台手机的用量计数，Google 的路线和排序每月各到 9,000 次就停。重装后从零算起，同一把 Key 在别处的用量也不计入，建议同时在 Google 控制台设上限。
- 自己的服务器必须有域名和 HTTPS，不能用家里局域网的 `http://` 地址。放在中国大陆的服务器通常连不上 Google。
- 搜索作品、地点图片和检查更新仍直接访问 Bangumi、Anitabi 和 GitHub，和路线服务的选择无关。
- 其余限制与 [v0.4.4](https://github.com/realMisakaMikoto/junrei_navi/blob/main/docs/RELEASE_NOTES_v0.4.4.md) 相同。

用自己的 Key 时，Google、高德和 Transitous 会直接收到手机的 IP 地址和路线的坐标；用自己的服务器时，这些坐标会发给那台服务器，由它去查询。数据的处理方式见[隐私说明](https://github.com/realMisakaMikoto/junrei_navi/blob/main/PRIVACY.md)。

本版按维护者 2026-12-20 的发布指令发布，官方服务器没有变动。
