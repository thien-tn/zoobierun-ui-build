#!/usr/bin/env python3
"""TEST ONLY: mở màn hình chờ rồi theo dõi máy ảo 100 s (tìm nguyên nhân máy ảo tắt)."""
import base64, subprocess, sys, time
APK = sys.argv[1]
PKG = "com.thientn.zombierun"
ACT = f"{PKG}/.wear.MainActivity"
def sh(cmd):
    r = subprocess.run(cmd, shell=True, capture_output=True, text=True)
    return (r.stdout + r.stderr).strip()
print(sh(f"adb install -r -g {APK}"), flush=True)
sh("adb shell settings put system screen_off_timeout 1800000"); sh("adb shell svc power stayon true")
print(sh(f"adb shell am start -n {ACT} --es zr_demo idle --es zr_lang vi"), flush=True)
for i in range(20):
    time.sleep(5)
    st = sh("adb get-state")
    mem = sh("free -m | sed -n 2p")
    emu = sh("ps -eo rss,comm | grep -i qemu | head -1")
    print(f"T+{(i+1)*5}s state={st} | host {mem} | emu_rss {emu}", flush=True)
    if i == 3:
        data = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout
        print("=====PNG-BEGIN probe=====", flush=True)
        b = base64.b64encode(data).decode()
        for k in range(0, len(b), 4000): print(b[k:k+4000])
        print("=====PNG-END probe=====", flush=True)
    if "device" not in st:
        print("EMULATOR GONE", flush=True)
        print(sh("sudo dmesg | tail -25"), flush=True)
        print(sh("ls -la /tmp/android-runner/ 2>&1 | head"), flush=True)
        break
print(sh("adb logcat -d -t 300 | grep -i 'zombierun\\|FATAL\\|gralloc\\|OOM\\|lowmem' | tail -40"), flush=True)
