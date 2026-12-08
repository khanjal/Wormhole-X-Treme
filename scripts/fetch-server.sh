#!/usr/bin/env bash
# Downloads a server jar for the boot test: fetch-server.sh <paper|purpur|spigot|craftbukkit> <version> <out.jar>
# Spigot and CraftBukkit have no download; BuildTools compiles them, which takes several minutes.
set -euo pipefail

kind="$1"
version="$2"
out="$3"
ua="WormholeXTreme-boot-test (https://github.com/khanjal/Wormhole-X-Treme)"
# Git Bash on Windows may have only python.
py="$(command -v python3 || command -v python)"
get() { curl -fsSL --proto =https --proto-redir =https --retry 3 --retry-all-errors -A "$ua" "$@"; }
mkdir -p "$(dirname "$out")"

case "$kind" in
  paper)
    meta="$(get "https://fill.papermc.io/v3/projects/paper/versions/$version/builds/latest")"
    url="$(printf '%s' "$meta" | "$py" -c 'import json,sys; print(json.load(sys.stdin)["downloads"]["server:default"]["url"])')"
    sum="$(printf '%s' "$meta" | "$py" -c 'import json,sys; print(json.load(sys.stdin)["downloads"]["server:default"]["checksums"]["sha256"])')"
    get -o "$out" "$url"
    echo "$sum  $out" | sha256sum -c --quiet
    ;;
  purpur)
    meta="$(get "https://api.purpurmc.org/v2/purpur/$version/latest")"
    sum="$(printf '%s' "$meta" | "$py" -c 'import json,sys; print(json.load(sys.stdin)["md5"])')"
    # By build number, not the "latest" alias: on 2026-11-18 the alias served a different jar from the build
    # "latest" reported, so the checksum never matched.
    build="$(printf '%s' "$meta" | "$py" -c 'import json,sys; print(json.load(sys.stdin)["build"])')"
    get -o "$out" "https://api.purpurmc.org/v2/purpur/$version/$build/download"
    echo "$sum  $out" | md5sum -c --quiet
    ;;
  spigot|craftbukkit)
    work="$(mktemp -d)"
    # The old Jenkins address now answers 301 with an HTML page that points at the GitHub release; without -L curl
    # saved that page as BuildTools.jar and java then said "Invalid or corrupt jarfile". So: the release itself,
    # redirects followed, and a check that what came down is a jar (a zip starts with "PK") before it is run.
    get -o "$work/BuildTools.jar" "https://github.com/SpigotMC/BuildTools/releases/latest/download/BuildTools.jar"
    [ "$(head -c 2 "$work/BuildTools.jar")" = "PK" ] \
      || { echo "BuildTools.jar is not a jar (got $(wc -c < "$work/BuildTools.jar") bytes)" >&2; exit 1; }
    (cd "$work" && java -jar BuildTools.jar --rev "$version" --compile "$kind" --output-dir out > buildtools.log 2>&1) \
      || { tail -n 50 "$work/buildtools.log"; exit 1; }
    mv "$work"/out/"$kind"-*.jar "$out"
    rm -rf "$work"
    ;;
  *)
    echo "unknown server kind: $kind" >&2
    exit 2
    ;;
esac
echo "fetched $kind $version to $out"
