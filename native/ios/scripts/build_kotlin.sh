#!/usr/bin/env bash
# Build ZombieCore.xcframework (Kotlin :core + :shared, framework tĩnh) cho Xcode.
# Dùng: native/ios/scripts/build_kotlin.sh [Release|Debug]   (mặc định Release — project.yml trỏ tới bản release)
# Kết quả: native/shared/build/XCFrameworks/<release|debug>/ZombieCore.xcframework
# Chạy trên macOS (cần Xcode cho Kotlin/Native). Tương thích bash 3.2 mặc định của macOS.
set -euo pipefail

VARIANT="${1:-Release}"
case "$VARIANT" in
  Release|Debug) ;;
  *) echo "Biến thể không hợp lệ: $VARIANT (Release|Debug)" >&2; exit 2 ;;
esac
LOWER="$(echo "$VARIANT" | tr '[:upper:]' '[:lower:]')"

ROOT="$(cd "$(dirname "$0")/../../.." && pwd)"
cd "$ROOT/native"

# Task do XCFramework("ZombieCore") sinh ra: assembleZombieCore{Release,Debug}XCFramework (và assembleZombieCoreXCFramework = cả hai).
./gradlew -PcoreOnly=true -Papple=true ":shared:assembleZombieCore${VARIANT}XCFramework" \
  --max-workers=4 --console=plain

OUT="shared/build/XCFrameworks/$LOWER/ZombieCore.xcframework"
if [ ! -d "$OUT" ]; then
  echo "Không thấy $OUT" >&2
  exit 1
fi
echo "OK: native/$OUT"
# Liệt kê các slice (ios-arm64, ios-arm64-simulator, watchos-arm64_32_arm64, watchos-arm64-simulator...).
ls -1 "$OUT"
