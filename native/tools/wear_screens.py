#!/usr/bin/env python3
"""Chụp màn hình app Wear OS trên máy ảo đồng hồ (CI: .github/workflows/wear-screens.yml).

Không có điện thoại ghép đôi nên phiên companion dùng trạng thái giả của bản debug (DemoStates.kt, extra zr_demo);
phiên độc lập (solo) là phiên Mock GPS THẬT trên đồng hồ (zr_demo=solo: RunRepository, zombie thật của core).
Dùng: wear_screens.py <apk> <thư_mục_ảnh>.
"""
import base64
import os
import subprocess
import sys
import time

APK, OUT = sys.argv[1], sys.argv[2]
PKG = "com.thientn.zombierun"
ACT = f"{PKG}/.wear.MainActivity"
os.makedirs(OUT, exist_ok=True)


def adb(*args):
    r = subprocess.run(["adb", *args], capture_output=True, text=True)
    return r.stdout + r.stderr


def shot(name):
    data = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout
    with open(os.path.join(OUT, f"{name}.png"), "wb") as f:
        f.write(data)
    print(f"=====PNG-BEGIN {name}=====", flush=True)
    b = base64.b64encode(data).decode()
    for i in range(0, len(b), 4000):
        print(b[i : i + 4000])
    print(f"=====PNG-END {name}=====", flush=True)


def demo(which, lang="vi", wait=3, theme=None):
    extra = ["--es", "zr_theme", theme] if theme else []
    print(adb("shell", "am", "start", "-n", ACT, "--es", "zr_demo", which, "--es", "zr_lang", lang, *extra), flush=True)
    time.sleep(wait)


def tap(x, y):
    adb("shell", "input", "tap", str(x), str(y))
    time.sleep(2)


def swipe_up():
    """Trang kế tiếp của VerticalPager (màn hình 454x454 của wearos_large_round)."""
    adb("shell", "input", "swipe", "227", "380", "227", "80", "300")
    time.sleep(2)


print(adb("install", "-r", "-g", APK), flush=True)
for p in ["android.permission.BODY_SENSORS", "android.permission.POST_NOTIFICATIONS",
          "android.permission.health.READ_HEART_RATE", "android.permission.ACCESS_FINE_LOCATION",
          "android.permission.ACCESS_COARSE_LOCATION"]:
    adb("shell", "pm", "grant", PKG, p)
adb("shell", "settings", "put", "system", "screen_off_timeout", "1800000")
adb("shell", "svc", "power", "stayon", "true")
adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")

# --- Phiên trên điện thoại (companion, trạng thái giả) ---
# Lần mở đầu tiên còn màn hình splash: chờ đủ lâu rồi mới chụp.
demo("idle", wait=10)
shot("w01_idle")
# Màn hình chờ: trang 2 = tuỳ chọn (chế độ, ngôn ngữ, màu, giọng đọc), trang 3 = lịch sử.
swipe_up()
shot("w01b_options")
demo("running")
shot("w02_radar_running")
demo("danger")
shot("w03_radar_danger")
# Trang 2 (vật phẩm EXP), trang 3 (nút điều khiển): cuộn dọc.
swipe_up()
shot("w04a_items_danger")
swipe_up()
shot("w04_controls")
# Nút Kết thúc (tròn đỏ bên phải) → hỏi lại; rồi nút Huỷ (bên trái) để về trang điều khiển.
tap(305, 210)
shot("w04b_confirm_end")
tap(157, 276)
demo("paused")
shot("w05_paused")
demo("ended")
shot("w06_result")
demo("running", lang="ja")
shot("w07_radar_ja")
# Vật phẩm: 17 EXP (❄️ 🎯 ⚡ bật, 💣 tắt), rồi Đóng băng đang chạy (radar xanh băng + hồi chiêu).
# "ended" giữa các lần để RunPager dựng lại từ trang radar (trạng thái pager giữ nguyên khi pha không đổi).
demo("ended", wait=1)
demo("items")
swipe_up()
shot("w08_items")
demo("ended", wait=1)
demo("frozen")
shot("w09_radar_frozen")
swipe_up()
shot("w09b_items_cooldown")
demo("ended", wait=1)
demo("items", lang="ja")
swipe_up()
shot("w09c_items_ja")
demo("ended", lang="vi")
demo("idle", wait=4)

# --- Phiên độc lập trên đồng hồ (Mock GPS thật) ---
shot("w10_solo_idle")
demo("solo", wait=5)
shot("w11_solo_5s")
demo("solo_move", wait=1)
time.sleep(35)
shot("w12_solo_40s")
demo("solo_move", wait=1)
time.sleep(50)
shot("w13_solo_90s")
swipe_up()
shot("w13b_solo_items")
swipe_up()
shot("w14_solo_controls")
demo("solo_end", wait=4)
shot("w15_solo_result")
# OK trên màn hình kết quả → màn hình chờ; vuốt lên → lịch sử.
demo("idle", wait=4)
swipe_up()
swipe_up()
shot("w16_history")

# --- Cài đặt "Chế độ" (Tự động / Độc lập / Ghép điện thoại) với điện thoại giả ở gần (PhoneProximity override) ---
demo("idle", wait=3)
# Mở lại từ đầu (trang 1, gợi ý "Ghép" chưa bị tắt trong tiến trình này).
adb("shell", "am", "force-stop", PKG)
time.sleep(1)
demo("phone_near", wait=6)
demo("mode_auto", wait=3)
shot("w20_mode_auto_phone_near")      # dòng "Ghép điện thoại · tiết kiệm pin" dưới nút Bắt đầu
swipe_up()
shot("w20b_options_auto")             # ô "Tự động" trên trang tuỳ chọn
demo("mode_solo", wait=3)
shot("w21_suggest_paired")            # Độc lập + điện thoại ở gần → thẻ khuyên dùng Ghép
demo("mode_paired", wait=3)
shot("w22_mode_paired")
swipe_up()
shot("w22b_options_paired")           # ô "Ghép ĐT" trên trang tuỳ chọn
demo("press_start", wait=5)
shot("w23_paired_wait_phone")         # "Bấm Bắt đầu trên điện thoại" (máy ảo không có điện thoại: hướng dẫn tự mở)
demo("phone_none", wait=2)
demo("press_start", wait=3)
shot("w24_paired_no_phone")           # Ghép mà không thấy điện thoại → hỏi chạy độc lập lần này
adb("shell", "am", "force-stop", PKG)
time.sleep(1)
demo("phone_near", wait=6, lang="en")
demo("mode_solo", wait=3, lang="en")
shot("w25_suggest_paired_en")
demo("phone_real", wait=1)
demo("mode_auto", wait=2)

# --- Bảng màu (ThemeStore): màn hình chờ, radar, vật phẩm theo từng bảng màu ---
for th in ["classic", "mint", "sky", "periwinkle", "sand", "graphite"]:
    demo("idle", wait=5, theme=th)
    shot(f"wt_{th}_1_idle")
    demo("running", wait=3, theme=th)
    shot(f"wt_{th}_2_radar")
    demo("items", wait=3, theme=th)
    swipe_up()
    shot(f"wt_{th}_3_items")
    demo("ended", wait=1, theme=th)
demo("idle", wait=2, theme="neon")
print(adb("logcat", "-d", "-s", "AndroidRuntime:E", "SoloRunService", "RunRepository:W", "PhoneProximity", "PhoneLink",
          "*:F")[-6000:], flush=True)
