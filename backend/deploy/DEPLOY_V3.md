# 部署 v3 后端

## 官方匿名登录与续期

官方 v3 的路线进程继续校验匿名 Firebase 身份、执行限流和额度策略。登录和续期由独立服务处理。自建路线服务不需要部署这部分。

1. 在后端目录用 Node 24 运行 `npm ci` 和 `npm test`。将 `dist/auth/{standalone,session-server,session,firebase}.js`、`dist/errors.js` 和 `dist/rate-limit.js` 复制到独立目录 `/opt/junrei-sessions/sessions/`，保留 `auth/` 子目录。把 [compose.auth.yaml](compose.auth.yaml)、[session-proxy.cfg](session-proxy.cfg)、[nginx-session.conf](nginx-session.conf) 放到 `/opt/junrei-sessions/`。前两份配置使用生产机上已有的 Node 运行时和 HAProxy 镜像，新主机部署时需确认等效镜像及依赖版本。
2. 在该目录下创建独立的 `secrets/`，只放 `project` 和 `firebase_auth_key` 两个文件。前者为与路线服务相同的 Firebase 项目 ID。后者为仅允许生产出口 IP 访问 Identity Toolkit API 和 Token Service API 的专用密钥。只让管理员和容器服务用户读取，不要复用 Android 客户端的密钥，不要提交文件或打印内容。
3. 核对端口和网段，执行 `docker compose -f compose.auth.yaml up -d --no-build`。从会话容器检查[出口限制](EGRESS_POLICY.md)。在官方 API 的 HTTPS server 中加入 `include /opt/junrei-sessions/nginx-session.conf;`。先备份，再运行 `nginx -t` 并平滑加载。服务只在回环地址 8791 监听，路线 API 不换端口。此入口固定挂在官方域名根路径，签名包的路线前缀不影响认证地址。
4. 核对 HTTPS GET `/v3/auth/anonymous` 返回 `{"enabled":true}` 和 `Cache-Control: no-store`。POST 空对象用于匿名登录，续期只传 `refresh`。服务端检查匿名身份、项目和有效期，再返回结果。登录及刷新共用按来源 IP 计算的独立限流，容量为 8，每 30 秒补充 1 次。禁止记录令牌、查询串、请求正文或响应正文。
5. 验证登录、同一身份续期、凭据拒绝、限流和网络中断。手机优先沿用已有 SDK 身份，只有原认证网络超时才会单独建立匿名会话。两份身份不转移权限或合并额度。已知停用、明确拒绝、额度耗尽和取消不触发切换。已签发的会话依赖此服务续期，回滚路线服务时也应保留认证入口及受限密钥。

国内百度路线使用手机 SDK，独立于该接口。调试版的 `RouteTiming` 仅用于查看授权、请求状态和耗时。用公开地标验证路线，不要导出原始设备日志。

## 部署流程

下方第 1 至 5 节保留首次从 v2 升级到 v3 的部署记录。线上现已运行 v3，更新时先看第 6 节。保留原有 Google、高德、Transitous、额度账本、挂载与 v3 最低版本。

| 项目 | 这次的处理 |
| --- | --- |
| v2 实例 `anitabi-internal-v025`（`127.0.0.1:8789`） | 换镜像，新增 3 个环境变量 |
| v1 实例、服务器上的其他容器 | **不碰** |
| nginx | 不改。现有路径已经会把 `/v3/*` 转给这个实例 |
| SQLite 额度账本 | 不改结构、不替换；切换前备份一次 |
| Google、高德密钥 | 沿用服务器上现有的文件。Transitous 不需要密钥 |

2026-12-16 已按这个流程把提交 `118d430` 部署到线上，v2 中断约 3 秒；服务器布局以那次为准。第 3、4 步会再核对一遍。**任何一步的结果和写明的不一样，就停下来，不要往下做。**

不要使用服务器上的 `start-internal-backend.sh`：它会把 `ANITABI_V025_RELEASE_AT` 改成当前时间，也不会带上 v3 的配置。

## 一、在本机构建镜像（PowerShell）

先合并 PR，并启动 Docker Desktop，然后在仓库目录里运行。服务器内存不到 1 GB，所以不在服务器上构建。

### 1. 选定提交并构建

```powershell
git fetch origin
$Sha = git rev-parse origin/main
git grep -c "/v3/policy" $Sha -- backend/src/app.ts
```

最后一行要有输出。没有输出说明 `main` 里还没有 v3，先合并 PR。

```powershell
$Tag = "v3-" + $Sha.Substring(0, 7)
$Work = Join-Path $env:TEMP "anitabi-$Tag"
New-Item -ItemType Directory -Path $Work | Out-Null
git -c core.autocrlf=false -c core.eol=lf archive --format=tar -o "$Work\backend.tar" $Sha backend
tar -xf "$Work\backend.tar" -C $Work
docker build --tag "anitabi-api:$Tag" "$Work\backend"
```

检查镜像，应依次输出 `linux/amd64` 和一个大于 0 的数字：

```powershell
docker image inspect --format "{{.Os}}/{{.Architecture}}" "anitabi-api:$Tag"
docker run --rm --network none "anitabi-api:$Tag" grep -c /v3/policy dist/app.js
```

### 2. 上传

把 `$Server` 换成你平时登录这台服务器用的地址或 SSH 别名。不要把真实地址写回本文件。也不要用 `docker save | ssh`：Windows PowerShell 的管道会损坏二进制数据。

```powershell
$Server = "<用户>@<服务器>"
docker save -o "$Work\image.tar" "anitabi-api:$Tag"
scp "$Work\image.tar" "${Server}:/root/anitabi-api-$Tag.tar"
"TAG=$Tag"
(Get-FileHash "$Work\image.tar" -Algorithm SHA256).Hash.ToLower()
```

记下最后两行：标签和校验值。然后登录服务器：

```powershell
ssh $Server
```

## 二、在服务器上准备（root，bash）

### 3. 载入镜像

把第一行换成刚才记下的标签。校验值必须和本机一致。

```sh
TAG=v3-xxxxxxx
sha256sum "/root/anitabi-api-$TAG.tar"
```

```sh
docker load -i "/root/anitabi-api-$TAG.tar" && rm "/root/anitabi-api-$TAG.tar"
df -h /
free -m
docker ps --format '{{.Names}}  {{.Image}}  {{.Ports}}'
ss -ltn | grep ':8792 ' || echo "port 8792 is free"
```

`anitabi-internal-v025-api-1` 应在运行，端口是 `127.0.0.1:8789`。第 5 步会在 8792 端口短暂多跑一个容器：端口要空闲，可用内存（`available`）要不低于 250 MB，否则先不要继续。8790 由服务器上的其他程序使用，不要占用。

### 4. 记录现状，写好 v3 配置

这一步只读取现有容器，并新建几个文件，不改动正在运行的服务。分两段运行。

先写好后面都要用的变量和命令：

```sh
umask 077
STATE="/root/anitabi-deploy-$TAG"
mkdir -p "$STATE"
OLD=$(docker ps -q -f label=com.docker.compose.project=anitabi-internal-v025 -f label=com.docker.compose.service=api)
cat > "$STATE/vars.sh" <<EOF
cd /opt/anitabi-api-internal-v025
TAG='$TAG'
STATE='$STATE'
LIVE=anitabi-internal-v025
CANDIDATE=anitabi-v3-candidate
export ANITABI_GOOGLE_PROJECT_ID='$(docker exec "$OLD" printenv ANITABI_GOOGLE_PROJECT_ID)'
export ANITABI_V025_RELEASE_AT='$(docker exec "$OLD" printenv ANITABI_V025_RELEASE_AT)'
export ANITABI_HOST_PORT=8789
old_stack() { docker compose -f backend/compose.yaml -f compose.internal.yaml "\$@"; }
new_stack() { docker compose -f backend/compose.yaml -f compose.internal.yaml -f compose.v3.yaml "\$@"; }
live_container() { docker ps -q -f "label=com.docker.compose.project=\$LIVE" -f label=com.docker.compose.service=api; }
mounts_of() { docker inspect -f '{{range .Mounts}}{{.Source}} {{.Destination}} {{.RW}}{{println}}{{end}}' "\$1" | sort; }
EOF
. "$STATE/vars.sh"
cat > compose.v3.yaml <<EOF
services:
  api:
    image: anitabi-api:$TAG
    environment:
      ANITABI_V3_MINIMUM_APP_VERSION: "0.4.0"
      ANITABI_TRANSITOUS_ENABLED: "1"
      ANITABI_TRANSITOUS_DAILY_LIMIT: "2000"
EOF
```

再记下切换前的状态：

```sh
docker exec "$OLD" printenv | grep '^ANITABI_' | sort > "$STATE/env.before"
mounts_of "$OLD" > "$STATE/mounts.before"
curl -fsS http://127.0.0.1:8789/v2/policy > "$STATE/policy.before"
curl -fsS http://127.0.0.1:8789/v2/health > "$STATE/health.before"
wc -l "$STATE/env.before" "$STATE/mounts.before"
cat "$STATE/policy.before"; echo; cat "$STATE/health.before"; echo
```

两个文件的行数都要大于 0，`health` 的四项都应是 `ok`。

以后每次重新登录服务器，都先运行下面这两行，再继续后面的步骤：

```sh
TAG=v3-xxxxxxx
. "/root/anitabi-deploy-$TAG/vars.sh"
```

### 5. 先用临时容器试跑

先比较新旧环境变量：

```sh
new_stack -p "$CANDIDATE" run --rm --no-deps -T api printenv </dev/null | grep '^ANITABI_' | sort > "$STATE/env.after"
diff "$STATE/env.before" "$STATE/env.after"
```

`diff` 列出的变量应该只有下面三个，而且都是新增（以 `>` 开头）。多了别的、少了什么，或者有值变了，都要停下：

```text
> ANITABI_TRANSITOUS_DAILY_LIMIT=2000
> ANITABI_TRANSITOUS_ENABLED=1
> ANITABI_V3_MINIMUM_APP_VERSION=0.4.0
```

再在 8792 端口启动临时容器。它不接收外部请求，线上服务不受影响：

```sh
( export ANITABI_HOST_PORT=8792; new_stack -p "$CANDIDATE" up -d --no-build )
sleep 15
curl -sS http://127.0.0.1:8792/v3/health; echo
curl -sS http://127.0.0.1:8792/v3/policy; echo
curl -sS http://127.0.0.1:8792/v2/policy | diff - "$STATE/policy.before" && echo "v2 policy unchanged"
new_stack -p "$CANDIDATE" exec -T api node scripts/transitous-live-smoke.mjs </dev/null
```

应看到：

- `/v3/health`：`database`、`regionData`、`google`、`amap`、`transitous` 五项都是 `ok`。
- `/v3/policy`：`apiVersion` 是 `"3"`，`minimumAppVersion` 是 `"0.4.0"`，三家都是 `enabled`，`regionDataVersion` 和 v2 的一致。
- `v2 policy unchanged`。
- `Transitous live provider smoke: PASS`。

最后一项会真实查询两次日本公交。`/v3/health` 里的 `transitous: ok` 只表示开关已打开，不代表服务器能连上它。如果这里报 `UPSTREAM_UNAVAILABLE`，先检查服务器能否访问 `api.transitous.org` 的 443 端口。

不论成功与否，都删除临时容器：

```sh
new_stack -p "$CANDIDATE" down
```

## 三、切换

### 6. 备份并切换

备份必须输出 `"status":"ok"`，否则不要切换：

```sh
docker exec "$(live_container)" node dist/admin.js backup
```

切换时 v2 会中断几秒：

```sh
new_stack -p "$LIVE" up -d --no-build
sleep 15
curl -sS http://127.0.0.1:8789/v2/policy | diff - "$STATE/policy.before" && echo "v2 policy unchanged"
curl -sS http://127.0.0.1:8789/v2/health | diff - "$STATE/health.before" && echo "v2 health unchanged"
mounts_of "$(live_container)" | diff - "$STATE/mounts.before" && echo "mounts unchanged"
curl -sS http://127.0.0.1:8789/v3/health; echo
docker ps --format '{{.Names}}  {{.Image}}  {{.Status}}'
```

三行 `unchanged` 都要出现，`/v3/health` 五项都是 `ok`。少一项就按第 8 步回滚。

### 7. 从外网确认（本机 PowerShell）

```powershell
$Base = (gh variable get ANITABI_V025_TEST_BACKEND_BASE_URL --env v0.2.5-release).TrimEnd("/")
foreach ($Path in "v2/health", "v2/policy", "v3/health", "v3/policy") { curl.exe -sS -w " %{http_code}`n" "$Base/$Path" }
```

四行末尾都应是 `200`。再用已安装的正式版 App 规划一条路线，确认 v2 正常。

## 四、回滚

### 8. 换回旧镜像

旧镜像和旧配置都还在服务器上，不带 `compose.v3.yaml` 重新启动，就会回到原来的 v2。如果是重新登录的，先按第 4 步末尾载入变量。

```sh
old_stack -p "$LIVE" up -d --no-build
sleep 15
curl -sS http://127.0.0.1:8789/v2/policy | diff - "$STATE/policy.before" && echo "rolled back"
```

**不要恢复或替换 SQLite。** 新版本运行期间用掉的额度必须保留。回滚之后 v3 不可用，已发布的 App 不受影响。

## 五、部署之后

- 以后操作这个实例都要带上三个文件：`backend/compose.yaml`、`compose.internal.yaml`、`compose.v3.yaml`，也就是使用 `vars.sh` 里的 `new_stack`。漏掉第三个，v3 就会消失。
- 旧镜像至少保留到 v0.4 正式发布并稳定之后再删。
- Transitous 的每日 2,000 次计数只在内存里，容器重启后从 0 开始。
- 高德额度是 `compose.internal.yaml` 里的值，v2 和 v3 共用。2026-12-18 按维护者给出的高德控制台配额调高过一次：控制台的基础 LBS 服务每月共 150,000 次，四类调用都算在里面，每类每秒 3 次。

  | 类别 | 每日 | 每月 |
  |---|---|---|
  | 路线 | 4,000 | 100,000 |
  | 坐标转换 | 700 | 15,000 |
  | 距离测量 | 700 | 15,000 |
  | 逆地理编码 | 600 | 14,000 |
  | 合计 | 6,000 | 144,000 |

  每次路线或排序用 1 次“坐标转换”（带步行请求头的公交请求可能既查公交又查步行，用 2 次），所以坐标转换的每日 700 次也是高德请求数的上限，比路线的 4,000 次先用完。四项额度要配置齐，缺一项高德就会关闭。步行和骑行的排序改用“距离测量”，N 个点用 N−1 次。

  账本按 UTC 算日和月，高德的月份可能按北京时间算，月初会差 8 小时。所以每月合计加上一天的合计不能超过控制台的配额。再调之前先看控制台的实际配额。
- 改 `compose.internal.yaml` 之后要用 `new_stack` 重建容器才生效。重建前先备份账本和这个文件，重建后核对健康检查、挂载和容器里的 `ANITABI_` 设置只变了预期的几项。
- `scripts/amap-live-smoke.mjs` 可以实测高德四种出行方式、步行排序矩阵，以及公开算法与高德官方换算的差值（随海拔增大：低海拔城市超过 1 米、拉萨超过 10 米算失败；发给高德规划的点都用官方换算），并打印每项耗时。每跑一次会用掉 5 次路线、2 次距离测量、2 次逆地理编码和 7 次坐标转换，而且不记入本地账本。只在需要时运行。
- 服务器在有人规划路线之后的几十秒内，会对高德保持最多 4 条空闲连接。要关掉，在 `compose.internal.yaml` 的 `environment` 里加 `ANITABI_AMAP_PRECONNECT: "0"`，再用 `new_stack` 重建容器。
- Google 地图的补充路线来源和排序估算各有一个开关，默认都关：在 `compose.v3.yaml` 的 `environment` 里加 `ANITABI_WEB_GOOGLE_ENABLED: "1"` 或 `ANITABI_MATRIX_ESTIMATE_ENABLED: "1"`，再用 `new_stack` 重建容器。打开补充路线来源之前，先在服务器上用新镜像运行 `scripts/web-live-smoke.mjs`，五项都要是 OK；报 `blocked` 就不要打开。日志里出现 `google_web_blocked` 表示 Google 要求验证或拒绝了请求，服务器会自己停用这个来源一段时间，不用处理；一直出现就把开关关掉。要回到原来的样子，去掉这两行再重建。
- 手机直连来源的停用和服务器兼容检查见第 6 节。
- 记录提交、标签、备份文件名、切换时间和检查结果。不要记录服务器地址、坐标、密钥或响应正文。

签名测试包在构建前会检查 `/v3/policy` 和 `/v3/health`。除了部署好 v3，还需要 App 版本不低于 0.4.0，并在 GitHub 里存入 `ANITABI_MAPBOX_PUBLIC_TOKEN`。

## 六、已运行 v3 的服务升级到 v0.6.3

1. 记录线上 v3 镜像摘要和 Compose 覆盖顺序，备份正在使用的配置，保留 Google 网页、排序估算及所有既有额度。核对 8792 端口可用、内存和磁盘充足。候选使用独立数据卷。不要把上面首次从 v2 升级的配置覆盖到现网。
2. 从同一提交构建镜像，核验传输哈希。检查镜像中不含百度、车来了客户端和专用脚本。移除旧的两项代查变量和这两个域名的出口授权。核对容器内两项已撤下的服务域名只解析到本容器回环地址，443 端口无监听。单独检查实际网络策略，确认允许的来源可连接，其他来源的连接会被拒绝。
3. 官方服务可分别设置 `ANITABI_CLIENT_BAIDU_PLACES`、`ANITABI_CLIENT_BAIDU_ROUTES` 和 `ANITABI_CLIENT_CHELAILE`。默认值为 `1`，设为 `0` 并重建服务后，相应的 `/v3/policy` 开关为假。手机在前台定期更新，离线时保留最近一次有效配置。
4. 使用 8792 候选检查 v2、v3 健康、区域与策略。实测 Google 搜索、海外路线和矩阵、高德及日本公交。旧版已鉴权的百度搜索应返回 503 和 `PROVIDER_DISABLED`，旧路线标记不影响高德，原实时到站地址应返回 404。核对服务端向百度及车来了发起的调用均为零。
5. 切换前通过容器的 `node dist/admin.js backup` 备份现用 SQLite 账本。确认成功后随新版 APK 同批切换，核对线上容器、挂载和开关，复测外部 HTTPS 入口与来源配额。清理本次候选。
6. 如需回退，优先停用受影响的手机来源。服务器只能切回已关闭百度和车来了代查的上一版 v3，保留网络限制与当前账本。旧镜像的 `ANITABI_WEB_BAIDU_ENABLED` 与 `ANITABI_TRANSIT_LIVE_ENABLED` 均须为 `0`。回退后复查 Google、高德和日本公交。不要恢复旧账本或重启 v2 配置。
