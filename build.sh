#!/bin/bash
# ./build.sh          makes build/PageVerso.app
# ./build.sh install  also copies it to /Applications
# ./build.sh dmg      also makes a dmg for this kind of Mac
set -euo pipefail
cd "$(dirname "$0")"
command -v mvn >/dev/null || { echo "Maven is missing: brew install maven"; exit 1; }
export JAVA_HOME="$(scripts/get-jdk.sh)"
version=$(sed -n 's:.*<version>\(.*\)</version>.*:\1:p' pom.xml | head -1)
mvn -q -B clean package

rm -rf build && mkdir -p build/in build/icon.iconset
cp target/pageverso.jar target/app/*.jar THIRD-PARTY.txt LICENSE build/in/
for s in 16 32 128 256 512; do
  sips -z $s $s scripts/icon-1024.png --out build/icon.iconset/icon_${s}x${s}.png >/dev/null
  sips -z $((s*2)) $((s*2)) scripts/icon-1024.png --out build/icon.iconset/icon_${s}x${s}@2x.png >/dev/null
done
iconutil -c icns build/icon.iconset -o build/icon.icns

# jpackage doesn't allow a version that starts with 0 on Mac, so it's put in afterwards
"$JAVA_HOME/bin/jpackage" --type app-image --name PageVerso --app-version 1.0.0 --vendor OguzCayir \
  --mac-package-identifier io.github.oguzcayir.pageverso --icon build/icon.icns \
  --input build/in --main-jar pageverso.jar --main-class pageverso.Main \
  --add-modules java.desktop,java.logging,java.xml,jdk.unsupported,java.management \
  --jlink-options "--strip-debug --no-header-files --no-man-pages" \
  --java-options "-Xmx2g --enable-native-access=ALL-UNNAMED" --dest build
plist=build/PageVerso.app/Contents/Info.plist
/usr/libexec/PlistBuddy -c "Set :CFBundleShortVersionString $version" -c "Set :CFBundleVersion $version" -c "Set :LSMinimumSystemVersion 11.0" "$plist"
codesign --force --deep --sign - build/PageVerso.app
codesign --verify --deep build/PageVerso.app
rm -rf build/in build/icon.iconset build/icon.icns
echo "made build/PageVerso.app $version"

case "${1:-}" in
  install) rm -rf /Applications/PageVerso.app && cp -R build/PageVerso.app /Applications/ && echo "installed" ;;
  dmg)
    case "$(uname -m)" in arm64) kind=apple-silicon ;; *) kind=intel ;; esac
    mkdir build/dmg && cp -R build/PageVerso.app build/dmg/ && ln -s /Applications build/dmg/Applications
    hdiutil create -quiet -volname PageVerso -srcfolder build/dmg -format UDZO "build/PageVerso-mac-$kind.dmg"
    rm -rf build/dmg && echo "made build/PageVerso-mac-$kind.dmg" ;;
esac
