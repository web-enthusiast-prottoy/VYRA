#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
app="VYRA.app/Contents"
mkdir -p "$app/MacOS" "$app/Resources" .build
cp Info.plist "$app/Info.plist"
cp viewer.html "$app/Resources/viewer.html"
assets=../app/src/main/res/drawable-nodpi
cp "$assets/prism.png" "$assets/dusk.jpg" "$app/Resources/"
mkdir -p .build/VYRA.iconset
swift -module-cache-path .build/cache Icon.swift "$assets/prism.png" .build/icon.png
for size in 16 32 128 256 512; do
    file=".build/VYRA.iconset/icon_${size}x${size}"
    sips -z "$size" "$size" .build/icon.png --out "$file.png" >/dev/null
    sips -z "$((size*2))" "$((size*2))" .build/icon.png --out "$file@2x.png" >/dev/null
done
iconutil -c icns .build/VYRA.iconset -o "$app/Resources/VYRA.icns"
swiftc -target "$(uname -m)-apple-macos13.0" -module-cache-path .build/cache -O \
    App.swift Capture.swift Input.swift Server.swift -o "$app/MacOS/VYRA"
codesign --force --sign - VYRA.app
codesign --verify --strict VYRA.app
echo "Built $PWD/VYRA.app"
