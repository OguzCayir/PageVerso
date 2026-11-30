#!/bin/bash
# Downloads Eclipse Temurin 25 into .cache and checks its checksum. Prints the JAVA_HOME.
set -euo pipefail
cd "$(dirname "$0")/.."
home=.cache/jdk/Contents/Home
if [ ! -x "$home/bin/java" ]; then
  case "$(uname -m)" in arm64) arch=aarch64 ;; *) arch=x64 ;; esac
  rm -rf .cache/jdk && mkdir -p .cache/jdk
  info=$(curl -fsSL "https://api.adoptium.net/v3/assets/latest/25/hotspot?architecture=$arch&image_type=jdk&os=mac&vendor=eclipse")
  link=$(printf '%s' "$info" | plutil -extract 0.binary.package.link raw -o - -)
  sum=$(printf '%s' "$info" | plutil -extract 0.binary.package.checksum raw -o - -)
  curl -fsSL -o .cache/jdk.tgz "$link"
  echo "$sum  .cache/jdk.tgz" | shasum -a 256 -c - >&2
  tar -xzf .cache/jdk.tgz -C .cache/jdk --strip-components 1
  rm .cache/jdk.tgz
fi
echo "$PWD/$home"
