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
    # In ảnh ra log (base64) để lấy được qua API log khi không tải được artifact. Có Pillow thì in JPEG (nhẹ hơn ~5 lần,
    # log không quá lớn khi chụp nhiều màn); không có thì in PNG gốc.
    ext, payload = "png", data
    try:
        import io
        from PIL import Image
        buf = io.BytesIO()
        Image.open(io.BytesIO(data)).convert("RGB").save(buf, "JPEG", quality=90)
        ext, payload = "jpg", buf.getvalue()
    except Exception as e:  # noqa: BLE001
        print("no jpeg:", e, flush=True)
    print(f"=====IMG-BEGIN {name}.{ext}=====", flush=True)
    b = base64.b64encode(payload).decode()
    for i in range(0, len(b), 4000):
        print(b[i : i + 4000])
    print(f"=====IMG-END {name}.{ext}=====", flush=True)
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


def tap_last(text, wait=2.0):
    """Chạm nút mang [text] nằm thấp nhất màn hình (khi tiêu đề và nút trùng chữ, vd. "Cho phép vị trí")."""
    hits = [n for n in nodes() if (n.get("text") or n.get("content-desc") or "") == text]
    if not hits:
        print("NOT FOUND:", text, flush=True)
        return False
    x, y = max((center(n) for n in hits), key=lambda c: c[1])
    adb("shell", "input", "tap", str(x), str(y))
    time.sleep(wait)
    return True


def deny_dialogs():
    """Từ chối mọi hộp thoại xin quyền của hệ thống đang hiện (vị trí, thông báo, hoạt động thể chất)."""
    n_denied = 0
    for _ in range(6):
        time.sleep(1.5)
        btn = None
        for n in nodes():
            rid = n.get("resource-id") or ""
            if "permission_deny" in rid:
                btn = n
                break
        if btn is None:
            break
        x, y = center(btn)
        adb("shell", "input", "tap", str(x), str(y))
        n_denied += 1
    print("denied dialogs:", n_denied, flush=True)
    time.sleep(1.5)
    return n_denied


def back(wait=2.0):
    adb("shell", "input", "keyevent", "4")
    time.sleep(wait)


def start_app(wait=6):
    adb("shell", "am", "start", "-n", f"{PKG}/.MainActivity")
    time.sleep(wait)


def restart_app():
    """Về trang chủ chắc chắn: tắt hẳn app rồi mở lại (Giả lập và bảng màu đã lưu trong prefs)."""
    adb("shell", "am", "force-stop", PKG)
    time.sleep(1)
    start_app()


def preview(state, name, wait=4.0):
    """Bản debug: PreviewActivity dựng một màn ở trạng thái cố định với dữ liệu mẫu (src/debug)."""
    adb("shell", "am", "force-stop", PKG)
    time.sleep(1)
    adb("shell", "am", "start", "-n", f"{PKG}/.debug.PreviewActivity", "-e", "state", state)
    time.sleep(wait)
    shot(name)


def cutout(kind):
    """Giả lập vùng khuyết màn hình của máy thật: hole = camera đục lỗ, tall = tai thỏ cao, None = tắt."""
    listed = adb("shell", "cmd", "overlay", "list")
    for k in ("hole", "tall", "double", "corner", "waterfall"):
        pkg = f"com.android.internal.display.cutout.emulation.{k}"
        if pkg in listed:
            adb("shell", "cmd", "overlay", "enable" if k == kind else "disable", "--user", "0", pkg)
    time.sleep(4)
    print("cutout", kind, "available:", [l for l in listed.splitlines() if "cutout" in l], flush=True)


GRANTS = ["ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "POST_NOTIFICATIONS", "ACTIVITY_RECOGNITION"]

# Đặt ngôn ngữ máy ảo sang tiếng Việt (app lấy ngôn ngữ mặc định từ máy).
adb("root")
time.sleep(3)
adb("shell", "setprop", "persist.sys.locale", "vi-VN")
adb("shell", "setprop", "ctl.restart", "zygote")
time.sleep(40)
adb("wait-for-device")
# Máy ảo mặc định không có vùng khuyết: bật camera đục lỗ để ảnh giống máy thật và kiểm tra vùng an toàn.
cutout("hole")
# Cài KHÔNG cấp sẵn quyền: chụp được bước xin quyền, trạng thái từ chối và Trang chủ thiếu quyền; cấp quyền sau.
adb("install", "-r", APK, check=True)
adb("emu", "geo", "fix", "105.8542", "21.0285")  # Hồ Gươm, Hà Nội
adb("logcat", "-c")
w0, h0 = size()

# ------------------------------------------------------------------ A: Giới thiệu (5 bước)
start_app(10)
shot("A01_gioi_thieu_1")
tap_text("Tiếp", scroll=False)
shot("A02_gioi_thieu_2")
tap_text("Tiếp", scroll=False)
shot("A03_gioi_thieu_3_an_toan")
tap_text("Tiếp", scroll=False)
shot("A04_gioi_thieu_4_quyen")
tap_last("Cho phép vị trí")
deny_dialogs()
shot("A05_gioi_thieu_4_tu_choi")
tap_text("Tiếp", scroll=False)
shot("A06_gioi_thieu_5_am_thanh")
tap_text("Bắt đầu chơi", scroll=False) or tap_text("Bỏ qua", scroll=False)
time.sleep(2)

# ------------------------------------------------------------------ B: Trang chủ
# B04: lần đầu (chưa có phiên) + thiếu quyền vị trí: bấm BẮT ĐẦU, từ chối hộp thoại → thẻ cảnh báo trên Trang chủ.
tap_text("BẮT ĐẦU", scroll=False, wait=1)
deny_dialogs()
shot("B04_trang_chu_lan_dau_thieu_quyen")
for p in GRANTS:
    adb("shell", "pm", "grant", PKG, f"android.permission.{p}")
restart_app()
shot("B04b_trang_chu_lan_dau")

card_y = str(int(h0 * 0.42))


def swipe_cards(left=True):
    a, b = (int(w0 * 0.8), int(w0 * 0.2)) if left else (int(w0 * 0.2), int(w0 * 0.8))
    adb("shell", "input", "swipe", str(a), card_y, str(b), card_y, "250")
    time.sleep(2)


def scroll_down():
    adb("shell", "input", "swipe", str(w0 // 2), str(int(h0 * 0.8)), str(w0 // 2), str(int(h0 * 0.25)), "400")
    time.sleep(1.5)


swipe_cards()
swipe_cards()
shot("B02_trang_chu_tuy_chinh")
swipe_cards(left=False)
swipe_cards(left=False)
if tap_text("Ví EXP", exact=False, scroll=False):
    shot("B03_vi_exp")
    tap_text("Đóng", scroll=False) or back()
    time.sleep(1)

# ------------------------------------------------------------------ E: Cài đặt, Giọng đọc
tap_text("Cài đặt", scroll=False)
shot("E01_cai_dat_phan_tren")
voice_xy = None
n = find_any("Chọn giọng", True)
if n is not None:
    voice_xy = center(n)
    adb("shell", "input", "tap", str(voice_xy[0]), str(voice_xy[1]))
    time.sleep(2)
    shot("E04_giong_doc_tieng_viet")
    back()
    # Giọng tiếng Nhật / tiếng Anh: đổi ngôn ngữ trong Cài đặt rồi mở lại màn Chọn giọng (cùng vị trí hàng).
    for lang, name in (("日本語", "E05_giong_doc_tieng_nhat"), ("English", "E06_giong_doc_tieng_anh")):
        if tap_text(lang, scroll=False, wait=1.5):
            # Chữ dài ngắn khác nhau giữa các ngôn ngữ có thể đẩy hàng "Chọn giọng" lên / xuống một chút: thử lệch dần
            # cho tới khi vào được màn Chọn giọng (màn đó có các nút "▶ ...").
            opened = False
            for dy in (0, 70, -70, 140, -140):
                adb("shell", "input", "tap", str(voice_xy[0]), str(voice_xy[1] + dy))
                time.sleep(2)
                if any((n.get("text") or "").startswith("▶") for n in nodes()):
                    opened = True
                    break
            if opened:
                shot(name)
                back()
            else:
                print("NOT FOUND: voices screen for", lang, flush=True)
    tap_text("Tiếng Việt", scroll=False, wait=1.5)
scroll_down()
shot("E01b_cai_dat_hien_thi")
scroll_down()
shot("E02_cai_dat_phan_duoi")
scroll_down()
shot("E02b_cai_dat_cuoi")
# A04 sau khi đã cấp quyền: "Xem lại hướng dẫn" → bước 4, nút bị khoá "Đã cho phép ✓".
if tap_text("Xem lại hướng dẫn", wait=2):
    for _ in range(3):
        tap_text("Tiếp", scroll=False)
    shot("A04b_gioi_thieu_4_da_cho_phep")
    tap_text("Bỏ qua", scroll=False)
else:
    back()
time.sleep(1)

# ------------------------------------------------------------------ D: Lịch sử (trống → có dữ liệu mẫu)
restart_app()
tap_text("Lịch sử", scroll=False)
shot("D06_lich_su_trong")
# Ghi 6 phiên mẫu vào lịch sử (bản debug) rồi mở lại app.
adb("shell", "am", "start", "-n", f"{PKG}/.debug.PreviewActivity", "-e", "state", "seed_history")
time.sleep(3)
restart_app()
shot("B01_trang_chu_co_thong_ke")
tap_text("Lịch sử", scroll=False)
shot("D04_lich_su")
if tap_text("Xóa lịch sử", scroll=False):
    shot("D05_lich_su_xac_nhan_xoa")
    tap_text("Hủy", scroll=False)
# Chi tiết một phiên cũ: chạm dòng đầu tiên của danh sách (dòng có chữ "/km").
row = next((n for n in nodes() if "/km" in (n.get("text") or "")), None)
if row is not None:
    x, y = center(row)
    adb("shell", "input", "tap", str(x), str(y))
    time.sleep(2)
    shot("D07_chi_tiet_phien_cu")
    back()
else:
    print("NOT FOUND: history row", flush=True)
back()

# ------------------------------------------------------------------ C: phiên Giả lập thật (đầu → cuối)
restart_app()
tap_text("Giả lập", scroll=False)
shot("B01b_trang_chu_gia_lap")
tap_text("BẮT ĐẦU", scroll=False, wait=14)
shot("C06a_dang_chay_gia_lap")
# C06: mở bộ chọn tốc độ giả lập (chip ở góc dưới phải).
def tap_mock_chip(wait=1.5):
    """Chip tốc độ giả lập ở góc dưới phải (content-desc "Tốc độ giả lập: x km/h"); bấm để mở / đóng bộ chọn."""
    for n in nodes():
        if (n.get("content-desc") or "").startswith("Tốc độ giả lập:"):
            x, y = center(n)
            adb("shell", "input", "tap", str(x), str(y))
            time.sleep(wait)
            return True
    print("NOT FOUND: mock chip", flush=True)
    return False


if tap_mock_chip():
    shot("C06_dang_chay_gia_lap_chon_toc_do")
    tap_mock_chip(wait=1)

# Chạm bản đồ để "chạy" tới đó (GPS giả lập), lặp vài lần để zombie xuất hiện và đuổi.
pts = [(w0 // 2, int(h0 * 0.36)), (int(w0 * 0.75), int(h0 * 0.36)), (int(w0 * 0.75), int(h0 * 0.30)), (w0 // 2, int(h0 * 0.30))]
for i in range(5):
    x, y = pts[i % len(pts)]
    adb("shell", "input", "tap", str(x), str(y))
    time.sleep(10)
shot("C05a_dang_chay_zombie_that")
if tap_text("Tạm dừng", scroll=False, wait=2):
    shot("C08b_tam_dung_tay")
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


long_press_exp()
long_press_exp()
n = find_any("Vật phẩm", True)
if n is not None:
    x, y = center(n)
    adb("shell", "input", "tap", str(x), str(y))
    time.sleep(1.5)
shot("C05b_dang_chay_vat_pham_that")
tap_text("Đóng băng", exact=False, scroll=False, wait=0.2)
shot("C05c_dong_bang")
time.sleep(22)  # hồi chiêu chung 20 s
n = find_any("Bom", True)
if n is not None:
    x, y = center(n)
    adb("shell", "input", "tap", str(x), str(y))
    time.sleep(0.15)
    shot("C05d_bom")
    time.sleep(2)
else:
    print("NOT FOUND: Bom", flush=True)

tap_text("Kết thúc", scroll=False, wait=2)
shot("C09_xac_nhan_ket_thuc")
tap_text("Đồng ý", scroll=False, wait=4) or tap_text("Kết thúc", scroll=False, wait=4)
shot("D03b_ket_qua_dung_phien_gia_lap")
tap_text("Trang chính", scroll=True) or back()
time.sleep(2)

# Thẻ "Có phiên chạy dở" (B01): chạy giả lập ~12 s, tắt hẳn app giữa chừng rồi mở lại.
tap_text("BẮT ĐẦU", scroll=False, wait=16)
adb("shell", "am", "force-stop", PKG)
time.sleep(2)
start_app(7)
shot("B01c_trang_chu_phien_chay_do")
tap_text("Bỏ phiên này", scroll=False)
tap_text("Giả lập", scroll=False)  # về GPS thật (mặc định)

# ------------------------------------------------------------------ trạng thái cố định (PreviewActivity, dữ liệu mẫu)
preview("arming_weak", "C01_bat_gps_tin_hieu_kem")
preview("arming_ready_mock", "C02_bat_gps_san_sang_gia_lap")
preview("arming_ready", "C02b_bat_gps_san_sang")
preview("countdown_3", "C03a_dem_nguoc_so", wait=3)
preview("countdown_go", "C03b_dem_nguoc_chay", wait=3)
preview("run_safe", "C04_dang_chay_thu_gon", wait=12)
preview("run_danger", "C05_dang_chay_nguy_hiem_vat_pham", wait=10)
preview("run_gps_weak", "C07_dang_chay_gps_yeu_mat_ban_do", wait=4)
preview("run_gps_lost", "C07b_dang_chay_mat_tin_hieu_gps", wait=10)
preview("run_autopause", "C08_tu_tam_dung", wait=10)
preview("run_perm_lost", "C10_tam_dung_mat_quyen_vi_tri", wait=10)
preview("results_survived", "D01_ket_qua_song_sot", wait=5)
preview("results_caught_mock", "D02_ket_qua_bi_bat_gia_lap", wait=5)
preview("results_caught", "D02b_ket_qua_bi_bat", wait=5)
preview("results_aborted", "D03_ket_qua_dung_phien", wait=5)
preview("account_signed_in", "E03_tai_khoan_da_dang_nhap")
preview("account_signed_out", "E03b_tai_khoan_chua_dang_nhap")
preview("account_error", "E03c_tai_khoan_loi_mang")
preview("account_delete", "E03d_tai_khoan_xac_nhan_xoa")

# ------------------------------------------------------------------ kiểm tra vùng an toàn với tai thỏ cao
cutout("tall")
restart_app()
shot("Z1_tai_tho_trang_chu")
tap_text("Cài đặt", scroll=False)
shot("Z2_tai_tho_cai_dat")
back()
tap_text("Lịch sử", scroll=False)
shot("Z3_tai_tho_lich_su")
preview("run_danger", "Z4_tai_tho_dang_chay", wait=10)
preview("results_survived", "Z5_tai_tho_ket_qua", wait=5)
preview("arming_weak", "Z6_tai_tho_bat_gps")
cutout(None)

with open(os.path.join(OUT, "logcat.txt"), "w") as f:
    f.write(adb("logcat", "-d", "-v", "time"))
crash = "FATAL EXCEPTION" in open(os.path.join(OUT, "logcat.txt")).read()
print("CRASH" if crash else "no crash", flush=True)
if crash:
    log = open(os.path.join(OUT, "logcat.txt")).read()
    i = log.find("FATAL EXCEPTION")
    print(log[i : i + 6000], flush=True)
