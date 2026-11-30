#!/bin/bash
# ./build.sh          makes build/LurkText.app
# ./build.sh install  also copies it to /Applications
# ./build.sh dmg      also makes build/LurkText.dmg
set -euo pipefail
cd "$(dirname "$0")"
command -v mvn >/dev/null || { echo "Maven is missing: brew install maven"; exit 1; }
export JAVA_HOME="$(scripts/get-jdk.sh)"
mvn -q -B clean package

rm -rf build && mkdir -p build/in build/icon.iconset
cp target/lurktext.jar target/app/*.jar build/in/
for s in 16 32 128 256 512; do
  sips -z $s $s scripts/icon-1024.png --out build/icon.iconset/icon_${s}x${s}.png >/dev/null
  sips -z $((s*2)) $((s*2)) scripts/icon-1024.png --out build/icon.iconset/icon_${s}x${s}@2x.png >/dev/null
done
iconutil -c icns build/icon.iconset -o build/icon.icns

"$JAVA_HOME/bin/jpackage" --type app-image --name LurkText --app-version 1.0.0 --vendor OguzCayir \
  --mac-package-identifier io.github.oguzcayir.lurktext --icon build/icon.icns \
  --input build/in --main-jar lurktext.jar --main-class lurktext.Main \
  --add-modules java.desktop,java.logging,java.xml,jdk.unsupported,java.management \
  --jlink-options "--strip-debug --no-header-files --no-man-pages" \
  --java-options "-Xmx2g --enable-native-access=ALL-UNNAMED" --dest build
rm -rf build/in build/icon.iconset build/icon.icns
echo "made build/LurkText.app"

case "${1:-}" in
  install) rm -rf /Applications/LurkText.app && cp -R build/LurkText.app /Applications/ && echo "installed" ;;
  dmg)
    mkdir build/dmg && cp -R build/LurkText.app build/dmg/ && ln -s /Applications build/dmg/Applications
    hdiutil create -quiet -volname LurkText -srcfolder build/dmg -format UDZO build/LurkText.dmg
    rm -rf build/dmg && echo "made build/LurkText.dmg" ;;
esac
