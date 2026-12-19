#!/bin/bash
# Rebuilds Resources/AppIcon.icns from AppIcon.svg, and AppIcon-small.svg for 32px and below. Needs Google Chrome to render the SVGs. Only run it after changing them.
set -euo pipefail
cd "$(dirname "$0")/.."

chrome="/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
tmp=$(mktemp -d)
set="$tmp/AppIcon.iconset"
mkdir -p "$set"

render() {  # svg -> 1024px png
  printf '<html><body style="margin:0"><img src="file://%s" width="1024" height="1024"></body></html>' \
    "$PWD/Resources/$1" > "$tmp/page.html"
  "$chrome" --headless=new --disable-gpu --hide-scrollbars --user-data-dir="$tmp/profile" \
    --force-device-scale-factor=1 --default-background-color=00000000 --window-size=1024,1024 \
    --screenshot="$tmp/$2" "file://$tmp/page.html" 2>/dev/null
}
render AppIcon.svg big.png
render AppIcon-small.svg small.png

size() { sips -z "$2" "$2" "$tmp/$1" --out "$set/$3" >/dev/null; }
size small.png 16 icon_16x16.png
size small.png 32 icon_16x16@2x.png
size small.png 32 icon_32x32.png
size big.png 64 icon_32x32@2x.png
for s in 128 256 512; do
  size big.png "$s" "icon_${s}x${s}.png"
  size big.png $((s * 2)) "icon_${s}x${s}@2x.png"
done

iconutil -c icns "$set" -o Resources/AppIcon.icns
rm -rf "$tmp"
echo "wrote Resources/AppIcon.icns"
