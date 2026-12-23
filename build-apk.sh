#!/usr/bin/env bash
# Build APK MONG (arm64) tu OPEN-MU-transform cho server OpenMU (MUnique).
# APK chi chua code + native libs; lan dau mo app se tu tai MuMain-data-*.tar.gz + .sha256 tu GitHub Releases.
#
# Dung:
#   ./build-apk.sh <IP_SERVER> [DATA_TAG] [DATA_URL] [SHA256_URL]
#
# Tuy chon nhung san data (neu muon test):
#   EMBED_DATA_FILE=/duong/dan/MuMain-data-xxx.tar.gz ./build-apk.sh <IP_SERVER>
set -Eeuo pipefail

SERVER="${1:?Thieu IP server}"
DATA_TAG="${2:-data-4d84c87220b2efe3}"
DATA_URL="${3:-https://github.com/sven-n/MuMain/releases/download/data-4d84c87220b2efe3/MuMain-data-4d84c87220b2efe3.tar.gz}"
SHA256_URL="${4:-${DATA_URL}.sha256}"

COMMIT=822d15307abf44f9114345f97829251ed1b260fe
NDK_VER=27.2.12479018
HERE="$(pwd)"
SRC="$HERE/work/src"
DEPS="$HERE/work/deps"
: "${ANDROID_HOME:?Chua dat ANDROID_HOME}"
NDK="$ANDROID_HOME/ndk/$NDK_VER"
export ANDROID_NDK_ROOT="$NDK" ANDROID_NDK_HOME="$NDK"

step() { printf '\n=== %s ===\n' "$*"; }

step "SDK/NDK"
set +o pipefail
yes | "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" \
  "ndk;$NDK_VER" "platforms;android-36" "build-tools;36.0.0" >/dev/null
set -o pipefail
test -x "$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/clang"

step "Ma nguon (commit $COMMIT)"
if [[ ! -d "$SRC/.git" ]]; then
  git init -q "$SRC"
  git -C "$SRC" remote add origin https://github.com/Glace678/OPEN-MU-transform.git
fi
git -C "$SRC" fetch -q --depth 1 origin "$COMMIT"
git -C "$SRC" checkout -qf FETCH_HEAD
python3 "$HERE/patch_vi.py" "$SRC"
python3 "$HERE/patch_thin_apk.py" "$SRC" "$HERE/android-overlay" "$DATA_TAG" "$DATA_URL" "$SHA256_URL"
sed -i 's/\r$//' "$SRC/OpenMU-Android/gradlew" "$SRC/OpenMU-Android/nativeaot/"*.sh

step "Chuan bi thu muc assets (khong nhung 436 MB data vao APK)"
BIN="$SRC/MuMain/src/bin"
rm -rf "$BIN"
cmake "-DASSETS_DIR=$BIN" "-DTEMPLATE_DIR=$SRC/MuMain/src/config" -P "$SRC/MuMain/cmake/PrepareAssets.cmake"

# Neu nguoi dung chu dong dat EMBED_DATA_FILE (ho tro ca .zip va .tar.gz)
ASSETS="$SRC/OpenMU-Android/game-app/src/main/assets"
mkdir -p "$ASSETS"
rm -f "$ASSETS/game-data.zip"
if [[ -n "${EMBED_DATA_FILE:-}" ]]; then
  echo "Che do EMBED_DATA_FILE: $EMBED_DATA_FILE"
  rm -rf "$HERE/work/data"
  mkdir -p "$HERE/work/data"
  case "$EMBED_DATA_FILE" in
    *.tar.gz|*.tgz) tar -xzf "$EMBED_DATA_FILE" -C "$HERE/work/data" ;;
    *.zip) unzip -q "$EMBED_DATA_FILE" -d "$HERE/work/data" ;;
    *) echo "Khong ho tro dinh dang: $EMBED_DATA_FILE"; exit 1 ;;
  esac
  DATA_DIR="$(find "$HERE/work/data" -type d -name Data -print -quit)"
  [[ -n "$DATA_DIR" && -d "$DATA_DIR/Local" ]] || { echo "Goi data khong co thu muc Data/Local"; exit 1; }
  cp -a "$DATA_DIR/." "$BIN/Data/"
  mkdir -p "$BIN/fonts"
  [[ -d "$(dirname "$DATA_DIR")/fonts" ]] && cp -a "$(dirname "$DATA_DIR")/fonts/." "$BIN/fonts/"
  (cd "$BIN" && zip -qr -1 "$ASSETS/game-data.zip" Data fonts config.ini.template)
else
  # APK mong: chi luu config.ini.template (Data/ va fonts/ se duoc tai tu GitHub khi mo app)
  cp -f "$BIN/config.ini.template" "$ASSETS/config.ini.template" 2>/dev/null || true
fi

step "Thu vien mang .NET (NativeAOT)"
DOTNET_DIR="$(dirname "$(command -v dotnet)")"
sed -i "s|^export PATH=.*|export PATH=\"\${NDK_BIN}:$DOTNET_DIR:/usr/bin:/bin\"|" \
  "$SRC/OpenMU-Android/nativeaot/build-clientlibrary-android.sh"
bash "$SRC/OpenMU-Android/nativeaot/build-clientlibrary-android.sh"
NATIVE="$SRC/OpenMU-Android/native/arm64-v8a"

ANDROID_ARGS=(-G Ninja
  "-DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake"
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_shared
  -DCMAKE_BUILD_TYPE=Release -DCMAKE_POSITION_INDEPENDENT_CODE=ON
  -DCMAKE_POLICY_VERSION_MINIMUM=3.5)
TP="$SRC/MuMain/src/ThirdParty"

fetch_tag() { [[ -d "$3/.git" ]] || git clone -q --depth 1 --branch "$2" "$1" "$3"; }
fetch_tag https://github.com/curl/curl.git curl-8_14_1 "$DEPS/curl-src"
fetch_tag https://github.com/libjpeg-turbo/libjpeg-turbo.git 3.1.3 "$DEPS/jpeg-src"

step "libcurl"
cmake -S "$DEPS/curl-src" -B "$DEPS/curl" "${ANDROID_ARGS[@]}" \
  -DBUILD_SHARED_LIBS=OFF -DBUILD_STATIC_LIBS=ON -DBUILD_CURL_EXE=OFF -DBUILD_TESTING=OFF \
  -DCURL_ENABLE_SSL=OFF -DCURL_USE_LIBPSL=OFF -DCURL_USE_LIBSSH2=OFF -DUSE_LIBIDN2=OFF \
  -DCURL_ZLIB=OFF -DCURL_BROTLI=OFF -DCURL_ZSTD=OFF -DUSE_NGHTTP2=OFF -DCURL_DISABLE_LDAP=ON
cmake --build "$DEPS/curl" --target libcurl_static

step "turbojpeg"
cmake -S "$DEPS/jpeg-src" -B "$DEPS/jpeg" "${ANDROID_ARGS[@]}" -DENABLE_SHARED=OFF -DENABLE_STATIC=ON
cmake --build "$DEPS/jpeg" --target turbojpeg-static

step "Client C++ (libmain.so)"
OUT="$SRC/MuMain/out/build/android-arm64-release"
cmake -S "$SRC/MuMain" -B "$OUT" "${ANDROID_ARGS[@]}" \
  -DENABLE_EDITOR=OFF -DBUILD_TESTING=OFF \
  "-DMU_GL4ES_ROOT=$TP/gl4es" \
  "-DMU_ANDROID_CURL_INCLUDE_DIR=$DEPS/curl-src/include" \
  "-DMU_ANDROID_CURL_LIBRARY=$(find "$DEPS/curl" -name 'libcurl*.a' -print -quit)" \
  "-DMU_ANDROID_TURBOJPEG_LIBRARY=$(find "$DEPS/jpeg" -name libturbojpeg.a -print -quit)" \
  "-DMU_CLIENT_LIBRARY_PREBUILT=$NATIVE/libMUnique.Client.Library.so"
cmake --build "$OUT" --target GenWireSizes
cmake --build "$OUT" --target Main --parallel "$(nproc)"

step "Gom thu vien native"
STRIP="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
for lib in src/libmain.so src/ThirdParty/SDL/libSDL3.so src/ThirdParty/gl4es/libGL.so; do
  cp "$OUT/$lib" "$NATIVE/"
  "$STRIP" --strip-unneeded "$NATIVE/$(basename "$lib")"
done
cp "$NDK/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" "$NATIVE/"

step "Dong goi APK mong"
SEED="$(python3 -c 'import secrets; print(secrets.token_urlsafe(32))')"
(cd "$SRC/OpenMU-Android" && bash ./gradlew --no-daemon :game-app:assembleDebug \
  "-POPENMU_SERVER_ADDRESS=$SERVER" "-POPENMU_MOBILE_LOGIN_SEED=$SEED")
mkdir -p "$HERE/out"
cp "$SRC/OpenMU-Android/game-app/build/outputs/apk/debug/game-app-debug.apk" "$HERE/out/MU-OpenMU-thin-vi.apk"
(cd "$HERE/out" && ls -lh MU-OpenMU-thin-vi.apk && sha256sum MU-OpenMU-thin-vi.apk | tee SHA256SUMS.txt)
