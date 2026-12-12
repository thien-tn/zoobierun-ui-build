#!/usr/bin/env bash
# Xuất ảnh chụp màn hình iOS / watchOS và IN BASE64 vào log CI (team không tải được artifact GitHub), giống
# native/tools/screens.py của Android: mỗi ảnh nằm giữa hai dòng
#   =====PNG-BEGIN <tên>=====
#   <base64, 4000 ký tự / dòng>
#   =====PNG-END=====
#
# Dùng:
#   export_screens.sh xcresult <Screens.xcresult> <thư_mục_ra>
#       Ảnh do ScreenshotTests gắn vào kết quả test (XCTAttachment, tên = tên demo).
#       Xcode 16+: `xcrun xcresulttool export attachments --path X.xcresult --output-path DIR` ghi file + manifest.json.
#   export_screens.sh watch <udid_simulator_đồng_hồ> <ZombieRunWatch.app> <thư_mục_ra> [demo...]
#       Cài app đồng hồ lên simulator, mở từng demo (-zr_demo <tên>), chụp bằng `simctl io screenshot`.
set -euo pipefail

BUNDLE_WATCH="com.thientn.zombierun.watchkitapp"
WATCH_DEMOS="watch_home watch_modes watch_solo_run watch_paired_run watch_danger watch_results watch_suggest_paired \
watch_arming watch_countdown watch_items watch_controls watch_end_confirm watch_paused watch_caught watch_settings \
watch_history watch_wait_phone watch_no_phone watch_health_denied"

# In một file PNG ra log dạng base64 (python3 có sẵn trên runner macOS; base64 của macOS khác GNU).
print_png() {
  python3 - "$1" "$2" <<'PY'
import base64, sys
path, name = sys.argv[1], sys.argv[2]
b = base64.b64encode(open(path, "rb").read()).decode()
print("=====PNG-BEGIN %s=====" % name, flush=True)
for i in range(0, len(b), 4000):
    print(b[i:i + 4000])
print("=====PNG-END=====", flush=True)
PY
}

mode="${1:-}"
case "$mode" in
  xcresult)
    XCRESULT="${2:?đường dẫn .xcresult}"
    OUT="${3:?thư mục ra}"
    mkdir -p "$OUT"
    RAW="$(mktemp -d)"
    xcrun xcresulttool export attachments --path "$XCRESULT" --output-path "$RAW"
    # manifest.json: [{testIdentifier, attachments:[{exportedFileName, suggestedHumanReadableName, ...}]}]
    # suggestedHumanReadableName = "<tên>_<số>_<UUID>.png" → lấy lại <tên>. Thiếu manifest: dùng tên file.
    python3 - "$RAW" "$OUT" <<'PY'
import json, os, re, shutil, sys
raw, out = sys.argv[1], sys.argv[2]
pairs = []
man = os.path.join(raw, "manifest.json")
if os.path.exists(man):
    def walk(o):
        if isinstance(o, dict):
            if "exportedFileName" in o:
                pairs.append((o["exportedFileName"], o.get("suggestedHumanReadableName") or o["exportedFileName"]))
            for v in o.values():
                walk(v)
        elif isinstance(o, list):
            for v in o:
                walk(v)
    walk(json.load(open(man)))
else:
    pairs = [(f, f) for f in sorted(os.listdir(raw))]
used = set()
for exported, human in pairs:
    src = os.path.join(raw, exported)
    if not exported.lower().endswith((".png", ".jpg", ".jpeg", ".heic")) or not os.path.exists(src):
        continue
    stem, ext = os.path.splitext(human)
    stem = re.sub(r"_\d+_[0-9A-Fa-f-]{36}$", "", stem)
    stem = re.sub(r"[^A-Za-z0-9_.-]", "_", stem) or "screen"
    name, i = stem, 2
    while name in used:
        name, i = "%s_%d" % (stem, i), i + 1
    used.add(name)
    shutil.copy(src, os.path.join(out, name + os.path.splitext(exported)[1].lower()))
print("Đã xuất %d ảnh vào %s" % (len(used), out))
PY
    rm -rf "$RAW"
    for f in "$OUT"/*.png; do
      [ -e "$f" ] || continue
      print_png "$f" "$(basename "$f" .png)"
    done
    ;;

  watch)
    UDID="${2:?udid}"
    APP="${3:?ZombieRunWatch.app}"
    OUT="${4:?thư mục ra}"
    shift 4
    DEMOS="${*:-$WATCH_DEMOS}"
    mkdir -p "$OUT"
    xcrun simctl boot "$UDID" 2>/dev/null || true
    xcrun simctl bootstatus "$UDID" -b
    xcrun simctl install "$UDID" "$APP"
    for name in $DEMOS; do
      xcrun simctl terminate "$UDID" "$BUNDLE_WATCH" 2>/dev/null || true
      xcrun simctl launch "$UDID" "$BUNDLE_WATCH" -zr_demo "$name" -zr_skip_onboarding YES -zr_lang vi
      sleep 5
      xcrun simctl io "$UDID" screenshot --type=png "$OUT/$name.png"
      print_png "$OUT/$name.png" "$name"
    done
    xcrun simctl terminate "$UDID" "$BUNDLE_WATCH" 2>/dev/null || true
    ;;

  *)
    echo "Dùng: $0 xcresult <X.xcresult> <out>  |  $0 watch <udid> <ZombieRunWatch.app> <out> [demo...]" >&2
    exit 2
    ;;
esac
