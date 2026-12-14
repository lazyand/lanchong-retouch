#!/bin/bash
# 重编 native 库（MNN 预编译 libMNN.so + llama.cpp 静态链入 -> liblanchong_jni.so, arm64-v8a）
# 前置：llama.cpp 源码放 third_party/llama.cpp（或改 CMakeLists 的 LLAMA_SRC）；设置 ANDROID_NDK_HOME 或 ANDROID_HOME
set -e
cd "$(dirname "$0")"
NDK=${ANDROID_NDK_HOME:-${ANDROID_HOME:-$HOME/Android/Sdk}/ndk/27.2.12479018}
cmake -S app/src/main/cpp -B build-native -G "Unix Makefiles" \
  -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 \
  -DANDROID_STL=c++_shared \
  -DCMAKE_BUILD_TYPE=Release -DGGML_CPU_KLEIDIAI=OFF
make -C build-native -j2 lanchong_jni
mkdir -p app/src/main/jniLibs/arm64-v8a
cp build-native/liblanchong_jni.so app/src/main/jniLibs/arm64-v8a/
# libc++_shared 取 NDK27 版（libMNN.so 与 liblanchong_jni.so 共用，ABI 向后兼容）
cp $NDK/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so \
   app/src/main/jniLibs/arm64-v8a/
$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip --strip-unneeded \
  app/src/main/jniLibs/arm64-v8a/liblanchong_jni.so
ls -lh app/src/main/jniLibs/arm64-v8a/
