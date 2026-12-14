param([string]$sdk=$env:ANDROID_HOME,[string]$src="../../llama.cpp-b6500")
$ErrorActionPreference="Stop"
$cm="$sdk/cmake/3.22.1/bin"
& "$cm/cmake.exe" -G Ninja -S native -B build/arm64 "-DLLAMA_SRC=$((Resolve-Path $src).Path.Replace('\','/'))" "-DCMAKE_TOOLCHAIN_FILE=$sdk/ndk/28.2.13676358/build/cmake/android.toolchain.cmake" "-DCMAKE_MAKE_PROGRAM=$cm/ninja.exe" -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release
if($LASTEXITCODE){throw "configure"}
& "$cm/cmake.exe" --build build/arm64 --target minutes -j 8
if($LASTEXITCODE){throw "compile"}
New-Item src/main/jniLibs/arm64-v8a -ItemType Directory -Force
Copy-Item build/arm64/libminutes.so src/main/jniLibs/arm64-v8a/
