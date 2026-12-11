#!/usr/bin/env python3
"""Chụp màn hình app trên máy ảo Android (chạy trong CI, xem .github/workflows/android-screens.yml).

Dùng: screens.py <apk> <thư_mục_ảnh>. Điều khiển app bằng adb + uiautomator (tìm nút theo chữ tiếng Việt).
"""
import base64
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

APK, OUT = sys.argv[1], sys.argv[2]
PKG = "com.thientn.zombierun"
os.makedirs(OUT, exist_ok=True)


def adb(*args, check=False):
    r = subprocess.run(["adb", *args], capture_output=True, text=True)
    if check and r.returncode != 0:
        print(r.stdout, r.stderr)
        raise SystemExit(f"adb {args} failed")
    return r.stdout


def shot(name):
    data = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout
    with open(os.path.join(OUT, f"{name}.png"), "wb") as f:
        f.write(data)
    # In ảnh ra log (base64) để lấy được qua API log khi không tải được artifact.
    print(f"=====PNG-BEGIN {name}=====", flush=True)
    b = base64.b64encode(data).decode()
    for i in range(0, len(b), 4000):
        print(b[i : i + 4000])
    print(f"=====PNG-END {name}=====", flush=True)
    texts = [n.get("text") for n in nodes() if n.get("text")]
    print("shot", name, "texts:", texts[:40], flush=True)


def nodes():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    xml = adb("shell", "cat", "/sdcard/ui.xml")
    try:
        return list(ET.fromstring(xml[xml.find("<"):]).iter("node"))
    except ET.ParseError:
        return []


def center(n):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
    return (x1 + x2) // 2, (y1 + y2) // 2


def find(text, exact=True):
    for n in nodes():
        t = n.get("text") or n.get("content-desc") or ""
        if (t == text) if exact else (text.lower() in t.lower()):
            return n
    return None


# Chữ trên nút theo tiếng Việt (ưu tiên) và tiếng Anh (máy ảo mặc định en-US).
ALT = {
    "Cài đặt": "Settings", "Quay lại": "Back", "Lịch sử": "History", "Đóng": "Close", "Giả lập": "Simulation",
    "BẮT ĐẦU": "START", "Bắt đầu ngay": "Start now", "Kết thúc": "End", "Đồng ý": "OK", "Trang chính": "Home",
    "Bỏ qua": "Skip", "Tiếp": "Next", "Đóng băng": "Freeze", "Bom": "Bomb",
    "Vật phẩm": "Items", "Thu gọn": "Collapse", "Ví EXP": "EXP wallet", "Chọn giọng": "Voice",
}


def find_any(text, exact):
    for t in (text, ALT.get(text)):
        if t:
            n = find(t, exact)
            if n is not None:
                return n
    return None


def tap_text(text, exact=True, scroll=True, wait=2.0):
    for _ in range(4):
        n = find_any(text, exact)
        if n is not None:
            x, y = center(n)
            adb("shell", "input", "tap", str(x), str(y))
            time.sleep(wait)
            return True
        if not scroll:
            break
        adb("shell", "input", "swipe", "540", "1800", "540", "700", "300")
        time.sleep(1)
    print("NOT FOUND:", text, flush=True)
    return False


def size():
    m = re.search(r"(\d+)x(\d+)", adb("shell", "wm", "size"))
    return int(m.group(1)), int(m.group(2))


# Đặt ngôn ngữ máy ảo sang tiếng Việt (app lấy ngôn ngữ mặc định từ máy).
adb("root")
time.sleep(3)
adb("shell", "setprop", "persist.sys.locale", "vi-VN")
adb("shell", "setprop", "ctl.restart", "zygote")
time.sleep(40)
adb("wait-for-device")
adb("install", "-r", "-g", APK, check=True)
for p in ["ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "POST_NOTIFICATIONS", "ACTIVITY_RECOGNITION"]:
    adb("shell", "pm", "grant", PKG, f"android.permission.{p}")
adb("emu", "geo", "fix", "105.8542", "21.0285")  # Hồ Gươm, Hà Nội
adb("logcat", "-c")

adb("shell", "am", "start", "-n", f"{PKG}/.MainActivity")
time.sleep(10)
# Lần đầu mở app: onboarding (5 bước). Chụp bước 1 và 3 (an toàn) rồi Bỏ qua.
shot("00_onboarding_1")
tap_text("Tiếp", scroll=False)
tap_text("Tiếp", scroll=False)
shot("00_onboarding_3_safety")
tap_text("Tiếp", scroll=False)
shot("00_onboarding_4_permission")
tap_text("Tiếp", scroll=False)
shot("00_onboarding_5_sound")
tap_text("Bắt đầu chơi", scroll=False) or tap_text("Bỏ qua", scroll=False)
time.sleep(2)
shot("01_home")

# Trang chủ kiểu mới: vuốt thẻ chế độ (Chạy nhẹ -> Chạy -> Tuỳ chỉnh), bảng Ví EXP, rồi vuốt về Chạy nhẹ.
w0, h0 = size()
card_y = str(int(h0 * 0.42))


def swipe_cards(left=True):
    a, b = (int(w0 * 0.8), int(w0 * 0.2)) if left else (int(w0 * 0.2), int(w0 * 0.8))
    adb("shell", "input", "swipe", str(a), card_y, str(b), card_y, "250")
    time.sleep(2)


swipe_cards()
shot("01b_home_run_card")
swipe_cards()
shot("01c_home_custom")
swipe_cards(left=False)
swipe_cards(left=False)
if tap_text("Ví EXP", exact=False, scroll=False):
    shot("01d_wallet_sheet")
    tap_text("Đóng", scroll=False) or adb("shell", "input", "keyevent", "4")
    time.sleep(1)

tap_text("Cài đặt", scroll=False)
shot("02_settings")
if tap_text("Chọn giọng", scroll=False):
    shot("02c_voices")
    adb("shell", "input", "keyevent", "4")
    time.sleep(2)
adb("shell", "input", "swipe", str(w0 // 2), str(int(h0 * 0.8)), str(w0 // 2), str(int(h0 * 0.25)), "400")
time.sleep(1.5)
shot("02b_settings_display")
adb("shell", "input", "swipe", str(w0 // 2), str(int(h0 * 0.8)), str(w0 // 2), str(int(h0 * 0.25)), "400")
time.sleep(1.5)
shot("02d_settings_bottom")
adb("shell", "input", "keyevent", "4")
time.sleep(2)

tap_text("Lịch sử", scroll=False)
shot("03_history_empty")
tap_text("Đóng", scroll=False) or adb("shell", "input", "keyevent", "4")
time.sleep(2)

tap_text("Giả lập")
shot("04_home_mock")
tap_text("BẮT ĐẦU", wait=3)
shot("05_arming")
tap_text("Bắt đầu ngay", scroll=False, wait=1)
shot("06_countdown")
time.sleep(15)
shot("07_run_start")

# HUD màn hình chạy có hai chế độ: thu gọn (có nút 🎒 "Vật phẩm") và mở rộng (thanh vật phẩm đầy đủ; tự mở khi zombie
# lại gần / sắp xuất hiện / vật phẩm đang hiệu lực, hoặc bấm nút 🎒). Chụp chế độ thu gọn lần đầu thấy.
compact_shot = False


def maybe_compact():
    global compact_shot
    if not compact_shot and find_any("Vật phẩm", True) is not None:
        shot("18_run_compact")
        compact_shot = True


maybe_compact()

# Chạm bản đồ để "chạy" tới đó (GPS giả lập), lặp vài lần để zombie xuất hiện và đuổi.
w, h = size()
pts = [(w // 2, int(h * 0.30)), (int(w * 0.75), int(h * 0.30)), (int(w * 0.75), int(h * 0.20)), (w // 2, int(h * 0.20))]
for i in range(6):
    x, y = pts[i % len(pts)]
    adb("shell", "input", "tap", str(x), str(y))
    time.sleep(10)
    if i == 2:
        shot("08_run_moving")
    maybe_compact()
shot("09_run_zombies")  # biểu tượng 🧟 theo loại + vòng đếm ngược điểm sắp xuất hiện
time.sleep(20)
shot("10_run_later")
# Trạng thái tạm dừng (thẻ giữa màn hình), rồi chạy tiếp.
if tap_text("Tạm dừng", scroll=False, wait=2):
    shot("10b_paused")
    tap_text("Tiếp tục", scroll=False, wait=2)


def long_press_exp():
    """Bản debug: nhấn giữ nhãn "EXP n" trên thanh vật phẩm = +20 EXP (RunRepository.debugGrantExp)."""
    for n in nodes():
        if re.fullmatch(r"EXP \d+", n.get("text") or ""):
            x, y = center(n)
            adb("shell", "input", "swipe", str(x), str(y), str(x), str(y), "1200")
            time.sleep(1.5)
            return True
    print("NOT FOUND: EXP label", flush=True)
    return False


# Chưa gặp chế độ thu gọn (zombie bám sát suốt): đứng yên chờ thêm một lúc.
for _ in range(4):
    if compact_shot:
        break
    time.sleep(8)
    maybe_compact()
if not compact_shot:
    print("NOT FOUND: compact HUD", flush=True)

# Thanh vật phẩm: cấp EXP (debug; nhãn "EXP n" có ở cả hai chế độ), mở thanh vật phẩm bằng nút 🎒 nếu đang thu gọn,
# rồi dùng Đóng băng (lớp băng) và Bom (sóng xung kích, chụp giữa hiệu ứng).
long_press_exp()
long_press_exp()
n = find_any("Vật phẩm", True)
if n is not None:
    x, y = center(n)
    adb("shell", "input", "tap", str(x), str(y))
    time.sleep(1.5)
shot("19_run_expanded")
shot("14_run_items")
tap_text("Đóng băng", exact=False, scroll=False, wait=0.2)
shot("15_run_freeze")
time.sleep(4)
shot("15b_run_frozen_icons")
time.sleep(18)  # hồi chiêu chung 20 s
n = find_any("Bom", True)
if n is not None:
    x, y = center(n)
    adb("shell", "input", "tap", str(x), str(y))
    time.sleep(0.15)
    shot("16_run_bomb")
    time.sleep(2)
    shot("17_run_after_bomb")
else:
    print("NOT FOUND: Bom", flush=True)

tap_text("Kết thúc", wait=2)
shot("11_end_confirm")
tap_text("Đồng ý", scroll=False, wait=4) or tap_text("Kết thúc", scroll=False, wait=4)
shot("12_results")
adb("shell", "input", "keyevent", "4")
time.sleep(2)
tap_text("Trang chính", scroll=True) or tap_text("Quay lại")
time.sleep(2)
tap_text("Lịch sử", scroll=False)
shot("13_history")
adb("shell", "input", "keyevent", "4")
time.sleep(2)

# --- Bảng màu (Cài đặt › Màu giao diện): mỗi bảng chụp Cài đặt, trang chủ và màn hình chạy (giả lập) ---
THEMES = [("classic", "Xanh lá dịu"), ("mint", "Bạc hà"), ("sky", "Trời đêm"), ("periwinkle", "Oải hương"),
          ("sand", "Cát ấm"), ("graphite", "Than chì")]
def restart_app():
    """Về trang chủ chắc chắn: tắt hẳn app rồi mở lại (Giả lập và bảng màu đã lưu trong prefs)."""
    adb("shell", "am", "force-stop", PKG)
    time.sleep(1)
    adb("shell", "am", "start", "-n", f"{PKG}/.MainActivity")
    time.sleep(6)


for tid, tname in THEMES:
    restart_app()
    tap_text("Cài đặt", scroll=False)
    if not tap_text(tname, wait=1.5):
        adb("shell", "input", "keyevent", "4")
        time.sleep(2)
        continue
    shot(f"t_{tid}_1_settings")
    adb("shell", "input", "keyevent", "4")
    time.sleep(2)
    shot(f"t_{tid}_2_home")
    tap_text("Giả lập")
    tap_text("BẮT ĐẦU", wait=3)
    tap_text("Bắt đầu ngay", scroll=False, wait=12)
    shot(f"t_{tid}_3_run")
    tap_text("Kết thúc", wait=2)
    tap_text("Đồng ý", scroll=False, wait=4) or tap_text("Kết thúc", scroll=False, wait=4)
    shot(f"t_{tid}_4_results")

with open(os.path.join(OUT, "logcat.txt"), "w") as f:
    f.write(adb("logcat", "-d", "-v", "time"))
crash = "FATAL EXCEPTION" in open(os.path.join(OUT, "logcat.txt")).read()
print("CRASH" if crash else "no crash", flush=True)
