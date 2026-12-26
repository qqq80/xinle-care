#!/usr/bin/env bash
# 鑫乐关心 · Android 离线构建脚本（纯原生 WebView 壳，无 Gradle / 无第三方依赖）
#
# 首次构建：  ./build.sh
# 升级出包：  先改仓库根目录 version.env（VERSION_CODE 递增 / VERSION_NAME），再 ./build.sh
#             也可临时用环境变量覆盖：VERSION_CODE=28 VERSION_NAME=1.5.1 ./build.sh
#
# ── 覆盖安装为什么能继承数据 ────────────────────────────────
# 数据存在 WebView 的 localStorage['yueji.v1']（origin 固定为 https://localhost/），
# 位于 /data/data/com.xinle.care/app_webview/。覆盖安装不清除 /data/data，故数据保留。
# 三要素必须长期不变，改动任意一项都会导致 Android 拒绝覆盖或读不到旧数据：
#   1. 包名 com.xinle.care        2. 签名密钥 keystore/xinlecare.jks
#   3. 页面 origin https://localhost/
# 另外 MirrorStore 会把每次保存双写到 filesDir/yueji/mirror.json 并留存 3 份快照，
# 即使 WebView 存储被系统清掉，启动时会从镜像自动恢复。
#
# ── 升级步骤 ──────────────────────────────────────────────
#   1. 更新 app/assets/yueji.html（新版页面）
#   2. VERSION_CODE=2 VERSION_NAME=1.0.1 ./build.sh   （版本号必须递增）
#   3. 直接安装新 APK，不要先卸载旧版
# 务必备份整个 keystore/ 目录（含密码），丢失后无法再发布可覆盖安装的升级包。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/opt/android-sdk}}"
OUT="$ROOT/build"

# 版本号：环境变量优先，其次仓库根目录 version.env（发版以 version.env 为准，CI 靠它对齐 tag）
if [[ -f "$ROOT/version.env" ]]; then
  _VC="${VERSION_CODE:-}"; _VN="${VERSION_NAME:-}"
  set -a; . "$ROOT/version.env"; set +a
  [[ -n "$_VC" ]] && VERSION_CODE="$_VC"
  [[ -n "$_VN" ]] && VERSION_NAME="$_VN"
fi

# build-tools：优先 34.0.0，没有就用 34 系列里最高的那个
if [[ -z "${BT:-}" ]]; then
  BT="$SDK/build-tools/34.0.0"
  if [[ ! -d "$BT" ]]; then
    BT="$(ls -d "$SDK"/build-tools/34.* 2>/dev/null | sort -V | tail -1 || true)"
  fi
fi
AJAR="${ANDROID_JAR:-$SDK/platforms/android-34/android.jar}"

VC="${VERSION_CODE:-1}"
VN="${VERSION_NAME:-1.0.0}"
APK="$ROOT/鑫乐关心-v${VN}.apk"
KS="$ROOT/keystore/xinlecare.jks"
KSP="$ROOT/keystore/keystore.properties"

[[ -f "$AJAR" ]] || { echo "[x] 缺少 android.jar: $AJAR"; exit 1; }
[[ -x "$BT/aapt2" ]] || { echo "[x] 缺少 build-tools 34: $BT"; exit 1; }
[[ -f "$ROOT/app/assets/yueji.html" ]] || { echo "[x] 缺少 app/assets/yueji.html"; exit 1; }

mkdir -p "$ROOT/keystore" "$OUT"

# 已部署环境（CI）必须用既有密钥：缺了就失败，绝不悄悄生成新密钥（新密钥 = 老用户无法覆盖升级）
if [[ -n "${YUEJI_REQUIRE_EXISTING_KEY:-}" && ! -f "$KS" ]]; then
  echo "[x] 未找到签名密钥 $KS（YUEJI_REQUIRE_EXISTING_KEY 已开启，拒绝新生成密钥）"
  exit 1
fi

# --- 签名密钥：首次生成后必须长期复用，改密钥 = 无法覆盖安装 ---
if [[ ! -f "$KS" ]]; then
  # 首次构建随机生成密码，只落盘到 keystore.properties；源码与日志里不出现明文
  KS_PASS="${YUEJI_KS_PASS:-$(python3 -c 'import secrets;print(secrets.token_hex(16))')}"
  keytool -genkeypair -v -keystore "$KS" -alias xinlecare \
    -keyalg RSA -keysize 2048 -validity 10950 \
    -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -dname "CN=Xinle Care, OU=Personal, O=Xinle, L=CN, ST=CN, C=CN" >/dev/null 2>&1
  umask 077
  printf 'storePassword=%s\nkeyPassword=%s\nkeyAlias=xinlecare\n' "$KS_PASS" "$KS_PASS" > "$KSP"
  chmod 600 "$KSP"
  echo "[+] 已生成签名密钥（密码随机，仅存 keystore/keystore.properties）"
  echo "[!] 请立即备份整个 keystore/ 目录，丢失将无法发布可覆盖安装的升级包"
fi
KS_PASS="${YUEJI_KS_PASS:-$(sed -n 's/^storePassword=//p' "$KSP" | head -1)}"
[[ -n "$KS_PASS" ]] || { echo "[x] 读不到签名密码"; exit 1; }

echo "[1/8] 编译资源"
rm -rf "$OUT"; mkdir -p "$OUT/flat" "$OUT/gen" "$OUT/classes" "$OUT/dex"
"$BT/aapt2" compile --dir "$ROOT/app/res" -o "$OUT/flat/"

echo "[2/8] 生成 Manifest (versionCode=$VC, versionName=$VN)"
MAN="$OUT/AndroidManifest.xml"
sed -e "s/__VERSION_CODE__/$VC/g" -e "s/__VERSION_NAME__/$VN/g" \
  "$ROOT/app/AndroidManifest.xml" > "$MAN"

echo "[3/8] 链接资源 + 生成 R.java"
FLATS=$(find "$OUT/flat" -name '*.flat' | sort)
"$BT/aapt2" link -o "$OUT/base.apk" \
  -I "$AJAR" --manifest "$MAN" \
  --java "$OUT/gen" --auto-add-overlay \
  -A "$ROOT/app/assets" \
  $FLATS

echo "[4/8] 编译 Java"
SRCS=$(find "$ROOT/app/java" "$OUT/gen" -name '*.java' | sort)
javac --release 8 -encoding UTF-8 -classpath "$AJAR" -d "$OUT/classes" $SRCS

echo "[5/8] 转 dex"
CLASSES=$(find "$OUT/classes" -name '*.class' | sort)
"$BT/d8" --lib "$AJAR" --min-api 26 --output "$OUT/dex" $CLASSES

echo "[6/8] 打包 classes.dex"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q -X "$OUT/unsigned.apk" classes.dex)

echo "[7/8] 对齐"
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "[8/8] 签名 + 校验"
"$BT/apksigner" sign \
  --ks "$KS" --ks-key-alias xinlecare \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out "$APK" "$OUT/aligned.apk"
"$BT/apksigner" verify --verbose "$APK" | head -8

echo
echo "=== APK 信息 ==="
"$BT/aapt" dump badging "$APK" | head -10
echo "=== 文件 ==="
ls -lh "$APK"
echo
echo "[OK] 输出: $APK"
