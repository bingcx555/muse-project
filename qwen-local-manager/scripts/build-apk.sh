#!/usr/bin/env bash
# Manual APK build without Gradle (Gradle's daemon needs loopback TCP,
# which some sandboxed environments block). Requires:
#   JAVA_HOME  -> JDK 17
#   ANDROID_SDK_ROOT -> SDK with platforms/android-34, build-tools/34.0.0,
#                       ndk/27.2.12479018, cmake/3.22.1
set -euo pipefail
cd "$(dirname "$0")/.."
SDK="${ANDROID_SDK_ROOT:?set ANDROID_SDK_ROOT}"
NDK="$SDK/ndk/27.2.12479018"
BT="$SDK/build-tools/34.0.0"
CMAKE="$SDK/cmake/3.22.1/bin/cmake"
NINJA="$SDK/cmake/3.22.1/bin/ninja"
export PATH="$JAVA_HOME/bin:$PATH"

./scripts/fetch-llama.sh

# 1. Native libraries (llama.cpp + JNI, arm64-v8a, all CPU variants)
"$CMAKE" -S app/src/main/cpp -B build/native -G Ninja \
  -DCMAKE_MAKE_PROGRAM="$NINJA" \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 \
  -DANDROID_STL=c++_shared -DCMAKE_BUILD_TYPE=Release \
  -DGGML_OPENMP=OFF -DGGML_BACKEND_DL=ON -DGGML_CPU_ALL_VARIANTS=ON \
  -DBUILD_SHARED_LIBS=ON
"$CMAKE" --build build/native -j 3

# 2. Resources
mkdir -p build/apk/gen build/apk/obj build/apk/lib/arm64-v8a
sed 's|<manifest |<manifest package="com.bingcx.localai" |' \
  app/src/main/AndroidManifest.xml > build/apk/AndroidManifest.xml
"$BT/aapt2" compile --dir app/src/main/res -o build/apk/res.zip
"$BT/aapt2" link -o build/apk/base.apk \
  -I "$SDK/platforms/android-34/android.jar" \
  --manifest build/apk/AndroidManifest.xml \
  --java build/apk/gen \
  build/apk/res.zip

# 3. Java -> dex
find app/src/main/java build/apk/gen -name '*.java' > build/apk/sources.txt
javac -source 17 -target 17 -encoding UTF-8 \
  -cp "$SDK/platforms/android-34/android.jar" \
  -d build/apk/obj @build/apk/sources.txt
"$BT/d8" --lib "$SDK/platforms/android-34/android.jar" \
  --min-api 26 --output build/apk \
  $(find build/apk/obj -name '*.class')

# 4. Assemble: base.apk + classes.dex + native libs (stored, page-aligned)
find build/native -name '*.so' -exec cp {} build/apk/lib/arm64-v8a/ \;
"$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" build/apk/lib/arm64-v8a/*.so
cp "$NDK/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" \
  build/apk/lib/arm64-v8a/
cd build/apk
zip -q base.apk classes.dex
zip -q -0 base.apk lib/arm64-v8a/*.so
cd ../..

# 5. Align + sign (debug key; generate once)
"$BT/zipalign" -f -p 4 build/apk/base.apk build/apk/aligned.apk
if [ ! -f build/debug.keystore ]; then
  keytool -genkeypair -keystore build/debug.keystore -storepass android \
    -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 \
    -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
fi
"$BT/apksigner" sign --ks build/debug.keystore --ks-pass pass:android \
  --key-pass pass:android --out build/qwen-local-manager.apk build/apk/aligned.apk
"$BT/apksigner" verify build/qwen-local-manager.apk
echo "APK: build/qwen-local-manager.apk ($(stat -c%s build/qwen-local-manager.apk) bytes)"
