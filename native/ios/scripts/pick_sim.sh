#!/usr/bin/env bash
# In UDID của simulator "available" đầu tiên theo loại, ưu tiên runtime mới nhất.
# Dùng: pick_sim.sh iphone | watch
#  iphone: ưu tiên "iPhone 17", rồi iPhone bất kỳ (không lấy bản "Pro Max"/"Plus" nếu có lựa chọn khác).
#  watch : ưu tiên "Apple Watch Series", rồi Apple Watch bất kỳ.
set -euo pipefail
KIND="${1:?iphone|watch}"
xcrun simctl list devices available -j | python3 -c '
import json, re, sys
kind = sys.argv[1]
data = json.load(sys.stdin)["devices"]
def ver(rt):
    m = re.search(r"(iOS|watchOS)-(\d+)-(\d+)", rt)
    return (int(m.group(2)), int(m.group(3))) if m else (0, 0)
plat = "iOS" if kind == "iphone" else "watchOS"
cands = []
for rt, devs in data.items():
    if "SimRuntime." + plat + "-" not in rt:
        continue
    for d in devs:
        if not d.get("isAvailable", True):
            continue
        n = d["name"]
        if kind == "iphone":
            if not n.startswith("iPhone"):
                continue
            score = (2 if n.startswith("iPhone 17") else 0) + (0 if ("Max" in n or "Plus" in n) else 1)
        else:
            if not n.startswith("Apple Watch"):
                continue
            score = (2 if "Series" in n else 0) + (1 if "mm" in n else 0)
        cands.append((ver(rt), score, n, d["udid"]))
if not cands:
    sys.exit("Không có simulator " + kind)
cands.sort(key=lambda c: (c[0], c[1]), reverse=True)
v, s, n, u = cands[0]
print("Chọn %s (%s %d.%d): %s" % (n, plat, v[0], v[1], u), file=sys.stderr)
print(u)
' "$KIND"
