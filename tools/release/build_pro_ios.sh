#!/bin/bash
# TVCleanzer Pro for iPhone. Run on the Mac from the repo: bash tools/release/build_pro_ios.sh [upload]
# Works in a copy next to the repo, so the free app's project is never changed.
set -euo pipefail
SRC="$(cd "$(dirname "$0")/../.." && pwd)"
DST="$(dirname "$SRC")/tvcleanzer_pro_ios"
TEAM=PUK773PU6L
KEY_ID="${ASC_KEY_ID:-5GRPDUDZTN}"
ISSUER="${ASC_ISSUER:-bca4e40f-7d98-40ea-a256-82c1e92bb421}"
KEY="$HOME/.appstoreconnect/private_keys/AuthKey_$KEY_ID.p8"
stop() { echo "STOP: $1"; exit 1; }
[ -f "$KEY" ] || stop "нет ключа App Store Connect: $KEY"
grep -q "proAccount" "$SRC/lib/services/pro_access.dart" 2>/dev/null || stop "в папке старая версия, сначала git pull"
[ -f "$SRC/assets/launcher/bytv-launcher.apk" ] || stop "нет assets/launcher/bytv-launcher.apk"

echo "== копия проекта: $DST"
mkdir -p "$DST"
rsync -a --delete --exclude .git --exclude build --exclude .dart_tool --exclude ios/Pods --exclude ios/.symlinks "$SRC/" "$DST/"
cd "$DST/ios"

echo "== свой пакет, имя и иконка"
LC_ALL=C perl -pi -e 's/com\.tvcleanzer\.app/com.tvcleanzer.pro/g' Runner.xcodeproj/project.pbxproj \
  Runner/Runner.entitlements Broadcast/Broadcast.entitlements Runner/AppDelegate.swift Broadcast/SampleHandler.swift
if grep -rn "com\.tvcleanzer\.app" Runner.xcodeproj/project.pbxproj Runner Broadcast; then stop "остался пакет обычного приложения"; fi
/usr/libexec/PlistBuddy -c "Set :CFBundleDisplayName TVCleanzer Pro" Runner/Info.plist
/usr/libexec/PlistBuddy -c "Set :CFBundleDisplayName TVCleanzer Pro" Broadcast/Info.plist
fit() { # source target: the same size as the picture it replaces
  local w h; w=$(sips -g pixelWidth "$2" | awk '/pixelWidth/{print $2}'); h=$(sips -g pixelHeight "$2" | awk '/pixelHeight/{print $2}')
  sips -s format png -z "$h" "$w" "$1" --out "$2" >/dev/null
}
for f in Runner/Assets.xcassets/AppIcon.appiconset/*.png; do fit "$DST/ios_pro/icon1024.png" "$f"; done
for f in Runner/Assets.xcassets/LaunchImage.imageset/*.png; do fit "$DST/ios_pro/launch1024.png" "$f"; done
for f in Runner/Assets.xcassets/LaunchBackground.imageset/*.png; do cp "$DST/ios_pro/background.png" "$f"; done

cd "$DST"
flutter pub get
flutter build ios --config-only --release --dart-define=STORE=true --dart-define=PRO=true
grep -q "^DART_DEFINES=" ios/Flutter/Generated.xcconfig || stop "Flutter не записал флаги сборки"
(cd ios && pod install)

AUTH=(-allowProvisioningUpdates -authenticationKeyPath "$KEY" -authenticationKeyID "$KEY_ID" -authenticationKeyIssuerID "$ISSUER")
echo "== архив (несколько минут)"
rm -rf build/pro && mkdir -p build/pro
xcodebuild -quiet -workspace ios/Runner.xcworkspace -scheme Runner -configuration Release -destination "generic/platform=iOS" \
  -archivePath build/pro/Pro.xcarchive archive "${AUTH[@]}"
cat > build/pro/export.plist <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict><key>method</key><string>app-store-connect</string><key>teamID</key><string>$TEAM</string>
<key>signingStyle</key><string>automatic</string><key>destination</key><string>export</string></dict></plist>
EOF
xcodebuild -quiet -exportArchive -archivePath build/pro/Pro.xcarchive -exportPath build/pro/ipa -exportOptionsPlist build/pro/export.plist "${AUTH[@]}"
IPA=$(ls build/pro/ipa/*.ipa | head -1)
ID=$(unzip -p "$IPA" 'Payload/*.app/Info.plist' | plutil -extract CFBundleIdentifier raw -o - -)
[ "$ID" = "com.tvcleanzer.pro" ] || stop "в ipa пакет $ID"
echo "Готово: $DST/$IPA ($ID)"
if [ "${1:-}" = "upload" ]; then
  xcrun altool --upload-app -f "$IPA" -t ios --apiKey "$KEY_ID" --apiIssuer "$ISSUER"
else
  echo "Отправить в App Store Connect: bash tools/release/build_pro_ios.sh upload"
fi
