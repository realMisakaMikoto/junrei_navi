# 搭建自己的路线服务器

从 v0.6.8 起，应用只把境外路线交给自建服务器。国内路线在手机上使用百度 Android SDK，无需向服务器提供百度 Android AK。服务器保留高德配置仅供旧版客户端兼容。以下涉及高德的选项和额度只适用于旧版。

只给自己一台手机用的话，不必搭服务器，把 Key 直接填进应用更简单，见 [申请自己的 Key](KEYS.md)。服务器适合这些情况：几个人共用一份额度，或者不想把 Key 放在每台手机上。

## 要准备什么

- 一台一直开着的 Linux 服务器，1 核 1 GB 内存就够，装好并启动 [Docker](https://docs.docker.com/engine/install/)（25 以上，带 Docker Compose）。
- 一个域名，解析到这台服务器。应用只接受 HTTPS 地址，所以不能用 IP 地址，也不能用家里局域网的 `http://` 地址。
- 80 和 443 端口空着，并且能从外面访问。已经有反向代理或隧道的不需要这一条。
- 要用哪家就准备哪家的 Key，申请方法见 [KEYS.md](KEYS.md)。一把都没有也能用，但只能查日本的公交。

服务器要能连上所用的 Google 或 Transitous 服务。选择可访问这些服务的部署位置。

## 安装

```bash
git clone https://github.com/realMisakaMikoto/junrei_navi.git
cd junrei_navi/backend/own
./setup.sh
```

脚本会依次问你：

1. **HTTPS 怎么来。** 选 1，它会自动申请并续期证书。选 2，由你自己的反向代理或隧道负责。
2. **域名。** 只填域名，例如 `routes.example.com`。填错了就删掉 `.env` 再运行一次，Key 和连接码都会保留。
3. **Google Key 和旧版兼容选项。** 粘贴时屏幕上不显示。只服务新版时跳过高德 Key。没有相应 Key 可按回车。

几分钟后它会打印一行连接码，形如：

```text
https://routes.example.com#一长串字符
```

在手机上打开应用的“设置 → 路线服务”，选“自己的服务器”，粘贴这一整行，再点“测试”。测试会告诉你服务器开通了哪几家。

**连接码等于钥匙**，有它的人都能用你的额度。请私下发给别人，不要贴到公开的地方。

## 给朋友用

每个人单独发一个连接码，以后可以单独作废：

```bash
./setup.sh add 小明
./setup.sh remove 小明
./setup.sh codes
```

`codes` 会重新显示全部连接码。增加或作废时服务器会重启几秒。看到“已作废”才算作废。

## 更换 Key 和更新

Key 在 `backend/own/secrets/` 里，`google-api-key` 和 `amap-web-key` 各放一把，清空文件就是关掉这一家。改完再运行一次 `./setup.sh`。

更新服务器：

```bash
git pull
./setup.sh
```

应用提示“你的服务器没有正常回答”时，先试试更新服务器。

## 已有反向代理或隧道

安装时选 2。服务器只在本机的 `127.0.0.1:8787` 上接受请求，把你的域名转到这里即可。需要换端口时，在 `.env` 里加一行 `ANITABI_HOST_PORT=端口`，再运行 `./setup.sh`。

转发时必须带上 `X-Forwarded-Proto: https`，否则服务器会拒绝请求。Nginx 的例子：

```nginx
location / {
    proxy_pass http://127.0.0.1:8787;
    proxy_set_header X-Forwarded-Proto https;
    proxy_set_header X-Forwarded-For $remote_addr;
}
```

Caddy 和 Cloudflare Tunnel 会自动带上这个头，不用另外设置。

## 用量上限

| 服务 | 上限 | 说明 |
| --- | --- | --- |
| Google | 路线和排序每月各 9,000 次 | 低于 Google 每月各 10,000 次的免费额度 |
| 高德 | 坐标转换、城市查询、距离、路线每天各 1,200 次、每月各 36,000 次 | 合计低于个人认证开发者每月 150,000 次的免费额度 |
| Transitous | 每天 500 次 | 它由志愿者运营，请不要调高 |

到了上限服务器就停止查询，不会产生费用。Google 和高德的次数记在 `backend/own/data/` 里，删掉会从零算起；Transitous 的次数在服务器重启后从零算起。同一把 Key 在别处的用量它不知道，所以仍建议在 Google 控制台给 Routes API 设每日上限。

## 它保存和看到什么

- 服务器会收到境外路线的起终点、出行方式和时间参数，再用自己的 IP 地址向 Google 或 Transitous 查询。旧客户端的国内请求仍可按服务器配置使用高德。项目提供的服务器程序不保存路线。
- 日志只记录请求种类、结果和大致耗时，不含坐标、访问码和 IP 地址。
- 访问码和 Key 以明文放在 `secrets/` 里，只有运行服务器的用户和 root 能读。
- 选了“自己的服务器”以后，应用查路线时不再联系官方服务器，也不做匿名登录，查不到时也不会换回官方服务器。

## 常见问题

| 提示 | 怎么做 |
| --- | --- |
| 连不上你的服务器 | 用手机浏览器打开 `https://域名/health`，看到 `ok` 才算通。打不开就检查域名解析、端口和 `docker compose ps` |
| 服务器不认这个访问码 | 连接码没有复制完整，或已经作废。用 `./setup.sh codes` 重新显示 |
| 你的服务器没有正常回答 | 域名指到了别的网站，反向代理没有带上 `X-Forwarded-Proto: https`，或服务器版本太旧 |
| 你的服务器没有开通某一家 | 在 `secrets/` 里填上这家的 Key，再运行 `./setup.sh` |
| 你的服务器没能从某一家拿到路线 | 多半是 Key 不对，或服务器连不上这一家。[KEYS.md](KEYS.md) 列出了 Key 常见的问题 |

在 `backend/own` 里运行 `docker compose logs api` 可以看服务器的日志。停用服务器用 `docker compose --profile caddy down`。要彻底删除，就改用 `docker compose --profile caddy down -v`，再删掉整个文件夹。

服务端的实现说明见 [backend/README.md](../backend/README.md#a-users-own-server)。
