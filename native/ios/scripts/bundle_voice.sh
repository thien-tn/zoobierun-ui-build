#!/usr/bin/env bash
# Chép giọng AI từ public/voice/<lang>/<pack>/ theo src/voice_packs.json (phần tử đầu mỗi ngôn ngữ = gói mặc định):
#   native/ios/build/voice/        : ĐỦ mọi gói (10 gói, ~31 MB) cho app iPhone
#   native/ios/build/watch/voice/  : chỉ gói mặc định mỗi ngôn ngữ (~9 MB) cho app đồng hồ, để app đồng hồ nhẹ
# Mỗi thư mục có packs.json = {"vi": "ngoc-huyen", ...} (gói mặc định). Giống Android: điện thoại đủ gói, đồng hồ gói
# mặc định. Chạy trước `xcodegen generate`.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../../.." && pwd)"
OUT="$ROOT/native/ios/build/voice"
OUT_WATCH="$ROOT/native/ios/build/watch/voice"
rm -rf "$OUT" "$OUT_WATCH"
mkdir -p "$OUT" "$OUT_WATCH"
python3 - "$ROOT/src/voice_packs.json" "$ROOT/public/voice" "$OUT" "$OUT_WATCH" <<'PY'
import json, shutil, sys, os
packs_json, voice_root, out, out_watch = sys.argv[1:5]
packs = json.load(open(packs_json, encoding="utf-8"))
defaults = {}
count = 0
for lang, lst in packs.items():
    for i, pack in enumerate(lst):
        pid = pack["id"]
        src = os.path.join(voice_root, lang, pid)
        if not os.path.isfile(os.path.join(src, "index.json")):
            sys.exit(f"Thiếu gói giọng: {src}/index.json")
        shutil.copytree(src, os.path.join(out, lang, pid))
        count += 1
        if i == 0:
            shutil.copytree(src, os.path.join(out_watch, lang, pid))
            defaults[lang] = pid
for d in (out, out_watch):
    with open(os.path.join(d, "packs.json"), "w", encoding="utf-8") as f:
        json.dump(defaults, f, ensure_ascii=False, indent=2)
print("voice: iPhone", count, "packs; watch defaults", defaults)
PY
