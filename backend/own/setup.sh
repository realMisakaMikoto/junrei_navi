#!/usr/bin/env bash
# Sets up a server of your own for 巡礼手帳 and prints the connection code to paste into the app.
#
#   ./setup.sh               first set-up; also run it after an update or after changing a key
#   ./setup.sh add 名字      makes one more connection code, for a friend
#   ./setup.sh remove 名字   takes a connection code back
#   ./setup.sh codes         prints the connection codes again
#
# Everything it asks for stays in this folder: settings in .env, keys and codes in secrets/, the
# counts of requests in data/. docs/SELF_HOST.md explains the steps.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
umask 077

readonly CODES=secrets/access-codes
# A server set up by root gives its files to a user that nobody on the machine is.
readonly NOBODYS_ID=64787

say() { printf '%s\n' "$*"; }
fail() { printf '%s\n' "$*" >&2; exit 1; }

setting() { sed -n "s/^$1=//p" .env 2>/dev/null | head -n 1; }

require_docker() {
  docker compose version >/dev/null 2>&1 || fail "这台服务器还没有 Docker 和 Docker Compose，请先安装。"
  docker info >/dev/null 2>&1 || fail "连不上 Docker。请检查它有没有在运行，或者改用 sudo 运行本脚本。"
}

require_owner() {
  [[ ! -e .env || -r .env ]] || fail "这里是用别的用户设置的，请换回那个用户，或者用 sudo 运行本脚本。"
}

require_setup() {
  [[ -s .env && -s $CODES ]] || fail "还没有设置过，请先运行 ./setup.sh"
}

ask_settings() {
  [[ -s .env ]] && return
  say "应用只接受 HTTPS 地址，所以需要一个指向这台服务器的域名。"
  say "  1) 自动申请证书（80 和 443 端口要空着，并能从外面访问）"
  say "  2) 我已有反向代理或隧道，由它负责 HTTPS"
  local way address profile
  read -rp "选 1 或 2：" way
  case $way in
    1) profile=caddy ;;
    2) profile='' ;;
    *) fail "请输入 1 或 2。" ;;
  esac
  read -rp "域名，例如 routes.example.com：" address
  is_domain "$address" "$profile" || fail "域名不对。只填域名，不要带 https:// 和路径，也不能用 IP 地址。"
  printf 'ANITABI_ADDRESS=%s\nCOMPOSE_PROFILES=%s\nANITABI_RUN_AS=%s\n' "$address" "$profile" "$(run_as)" >.env
}

# Labels of letters, digits and hyphens, the last one not a number. Only behind one's own proxy may
# a port follow, because certificates are only given out for port 443.
is_domain() {
  local label='[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?' name=$1 port
  if [[ -z $2 && $name =~ ^(.+):([0-9]{1,5})$ ]]; then
    name=${BASH_REMATCH[1]} port=$((10#${BASH_REMATCH[2]}))
    ((port >= 1 && port <= 65535)) || return 1
  fi
  [[ ${#name} -le 253 && $name =~ ^($label\.)+$label$ && ! ${name##*.} =~ ^[0-9]+$ ]]
}

# The server must be able to read the keys and write its counts, but has no need to be root.
run_as() {
  if [[ $(id -u) -eq 0 ]]; then printf '%s:%s' "$NOBODYS_ID" "$NOBODYS_ID"; else printf '%s:%s' "$(id -u)" "$(id -g)"; fi
}

ask_key() {
  local file=secrets/$1 name=$2 use=$3 key
  [[ -e $file ]] && return
  say "$name（$use），没有就直接按回车，以后可以把它写进 backend/own/$file 再运行一次本脚本。"
  read -rsp "粘贴 Key，屏幕上不会显示：" key
  say ""
  printf '%s\n' "$key" >"$file"
}

# 32 random bytes; no two connection codes are alike, so each can be taken back on its own.
add_code() {
  local code
  code=$(head -c 32 /dev/urandom | base64 | tr '+/' '-_' | tr -d '=\r\n')
  [[ ${#code} -eq 43 ]] || fail "没能生成访问码。"
  printf '%s %s\n' "$code" "$1" >>"$CODES"
}

require_name() {
  [[ $1 =~ ^[^[:space:]#]+$ ]] || fail "请写上一个不带空格的名字，例如 ./setup.sh add 小明"
}

# Names are compared as text: to awk, 7 and 007 would otherwise be the same.
has_name() { NAME=$1 awk '($2 "") == (ENVIRON["NAME"] "") { found = 1 } END { exit !found }' "$CODES"; }

print_codes() {
  say "把下面整行粘贴到应用的“设置 → 路线服务 → 自己的服务器”。有它的人都能用这台服务器，请不要公开。"
  awk -v address="$(setting ANITABI_ADDRESS)" 'NF && $1 !~ /^#/ { printf "\n  %s\n  https://%s#%s\n", $2, address, $1 }' "$CODES"
  say ""
}

# Root gives the files to whoever the server runs as, also when someone else set it up before.
hand_over_files() {
  if [[ $(id -u) -eq 0 ]]; then chown -R "$(setting ANITABI_RUN_AS)" secrets data; fi
}

start() {
  hand_over_files
  if ! docker compose up -d --build --force-recreate --wait; then
    docker compose logs --tail 20 api >&2 || true
    fail "没有启动成功，原因见上面几行。"
  fi
}

# The server reads the codes when it starts. Nothing is built here, so that taking a code back does
# not depend on a download.
reload_codes() {
  hand_over_files
  docker compose up -d --no-build --no-deps --force-recreate --wait api ||
    fail "连接码已经改好，但服务器没有重新启动，现在可能还认旧的连接码。请再运行一次 ./setup.sh"
}

check_address() {
  local address
  address=$(setting ANITABI_ADDRESS)
  command -v curl >/dev/null || return 0
  say "正在检查 https://$address 能不能打开，第一次申请证书可能要一分钟。"
  for _ in {1..12}; do
    curl -fsS --max-time 5 "https://$address/health" >/dev/null 2>&1 && { say "可以打开。"; return 0; }
    sleep 5
  done
  say "从这台服务器还打不开 https://$address 。请检查域名解析、80 和 443 端口，或你的反向代理，然后在应用里测试。"
  say "域名填错的话，删掉 .env 再运行一次 ./setup.sh，Key 和连接码都会保留。"
}

require_owner
mkdir -p secrets data
case ${1:-} in
  '')
    require_docker
    ask_settings
    ask_key google-api-key "Google Key" "中国大陆以外的路线"
    ask_key amap-web-key "高德 Web服务 Key" "中国大陆的路线"
    [[ -s $CODES ]] || add_code 我
    start
    check_address
    print_codes
    ;;
  add)
    require_docker
    require_setup
    require_name "${2:-}"
    ! has_name "$2" || fail "已经有叫“$2”的连接码了。"
    add_code "$2"
    reload_codes
    print_codes
    ;;
  remove)
    require_docker
    require_setup
    require_name "${2:-}"
    has_name "$2" || fail "没有叫“$2”的连接码。"
    NAME=$2 awk '($2 "") != (ENVIRON["NAME"] "")' "$CODES" >"$CODES.new"
    grep -qv '^[[:space:]]*\(#\|$\)' "$CODES.new" || { rm "$CODES.new"; fail "这是最后一个连接码，请先用 add 加一个新的。"; }
    mv "$CODES.new" "$CODES"
    reload_codes
    say "“$2”的连接码已作废。"
    ;;
  codes)
    require_setup
    print_codes
    ;;
  *) fail "用法：./setup.sh [add 名字 | remove 名字 | codes]" ;;
esac
