#!/usr/bin/env bash
# Runs on the server; publish.ps1 sends it there.
#   remote.sh setup <nginx.conf>          serve /junrei_navi/ from the homepage's domain (once)
#   remote.sh activate <archive.tgz> <id>  unpack a build and make it live
#   remote.sh rollback                     go back to the release before the live one
set -euo pipefail

ROOT=/srv/junrei
KEEP=5
SITE_CONF=/etc/nginx/conf.d/selfpage.conf
SNIPPET=/etc/nginx/snippets/junrei.conf
INCLUDE="    include $SNIPPET;"
# The homepage repository writes the same line with a * ("junrei.con*"); this part matches both.
INCLUDED=/etc/nginx/snippets/junrei.con

die() { echo "error: $*" >&2; exit 1; }

live_release() { basename "$(readlink -f "$ROOT/current")"; }

point_current_at() {
  ln -sfn "releases/$1" "$ROOT/current.tmp"
  mv -Tf "$ROOT/current.tmp" "$ROOT/current"
}

setup() {
  local backup
  install -m 644 "$1" "$SNIPPET"
  if ! grep -qF "$INCLUDED" "$SITE_CONF"; then
    backup=/root/selfpage.conf.before-junrei-$(date -u +%Y%m%d-%H%M%S)
    cp -p "$SITE_CONF" "$backup"
    # Only the homepage's own server block has this root.
    sed -i "\\#^    root /srv/selfpage/current;#a\\$INCLUDE" "$SITE_CONF"
    if [[ $(grep -cF "$INCLUDED" "$SITE_CONF") -ne 1 ]] || ! nginx -t; then
      cp -p "$backup" "$SITE_CONF"
      die "nginx did not accept the change; selfpage.conf is back as it was"
    fi
  fi
  nginx -t
  systemctl reload nginx
  echo "nginx serves /junrei_navi/"
}

activate() {
  local archive=$1 id=$2 dest
  [[ "$id" =~ ^[0-9]{8}-[0-9]{6}$ ]] || die "bad release id: $id"
  [[ -f "$archive" ]] || die "archive not found: $archive"
  dest="$ROOT/releases/$id"
  [[ ! -e "$dest" ]] || die "release already exists: $id"

  mkdir -p "$dest"
  tar -xzf "$archive" -C "$dest" --no-same-owner
  chmod -R u=rwX,go=rX "$dest"
  if [[ ! -f "$dest/index.html" ]]; then
    rm -rf -- "$dest"
    die "index.html missing from the build; nothing changed"
  fi

  # Link only the published streaming file, never the media store or any working files.
  # Older archives without a film still deploy and roll back as before.
  if [[ -f "$dest/films.sha256" ]]; then
    local hash name
    mkdir "$dest/films"
    while read -r hash name; do
      [[ "$hash" =~ ^[0-9a-f]{64}$ && "$name" =~ ^junrei-54-[0-9a-f]{12}\.mp4$ ]] || die "bad film manifest"
      [[ -f "$ROOT/films/$name" && ! -L "$ROOT/films/$name" ]] || die "missing film: $name"
      ln "$ROOT/films/$name" "$dest/films/$name"
    done < "$dest/films.sha256"
    (cd "$dest/films" && sha256sum --check --strict ../films.sha256)
  fi

  point_current_at "$id"
  rm -f -- "$archive"
  find "$ROOT/releases" -mindepth 1 -maxdepth 1 -type d -printf '%f\n' | sort | head -n -"$KEEP" |
    while read -r old; do
      [[ "$old" == "$(live_release)" ]] || rm -rf -- "${ROOT:?}/releases/$old"
    done
  echo "live: $id"
}

rollback() {
  local live prev
  live=$(live_release)
  prev=$(find "$ROOT/releases" -mindepth 1 -maxdepth 1 -type d -printf '%f\n' | sort | grep -B1 -x -- "$live" | head -n 1)
  [[ -n "$prev" && "$prev" != "$live" ]] || die "no release older than $live"
  point_current_at "$prev"
  echo "rolled back: $live -> $prev"
}

case "${1:-}" in
  setup) [[ $# -eq 2 ]] || die "usage: remote.sh setup <nginx.conf>"; setup "$2" ;;
  activate) [[ $# -eq 3 ]] || die "usage: remote.sh activate <archive> <id>"; activate "$2" "$3" ;;
  rollback) rollback ;;
  *) die "usage: remote.sh setup | activate | rollback" ;;
esac
