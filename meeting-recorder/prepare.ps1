$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$base='https://github.com/k2-fsa/sherpa-onnx/releases/download'
$dir='src/main/assets'
New-Item -ItemType Directory -Force $dir,build/models | Out-Null
function Get-ModelArtifact($path,$dest) {
    curl.exe -fsSL "$base/$path" -o $dest
    if ($LASTEXITCODE) {throw "다운로드 오류 $path"}
}
Get-ModelArtifact 'v1.13.8/sherpa-onnx-1.13.8.aar' engine.aar
Get-ModelArtifact 'speaker-recongition-models/3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx' "$dir/speaker.onnx"
foreach($path in 'asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17','speaker-segmentation-models/sherpa-onnx-pyannote-segmentation-3-0'){
    Get-ModelArtifact "$path.tar.bz2" build/models/archive.bz2
    tar -xf build/models/archive.bz2 -C build/models
    if ($LASTEXITCODE) {throw '압축 해제 오류'}
}
Copy-Item build/models/sherpa*sense-voice*/model.int8.onnx,build/models/sherpa*sense-voice*/tokens.txt,build/models/sherpa*segmentation*/model.onnx,build/models/sherpa*segmentation*/LICENSE $dir
Copy-Item build/models/sherpa*sense-voice*/LICENSE "$dir/SenseVoice-LICENSE"
foreach($line in Get-Content checksums.txt) {
    $hash,$name=$line.Split(' ')
    if((Get-FileHash $name).Hash -ne $hash){throw "해시 불일치 $name"}
}
curl.exe -fsSL https://codeload.github.com/ggml-org/llama.cpp/tar.gz/refs/tags/b6500 -o build/models/llama.tgz
if($LASTEXITCODE -or (Get-FileHash build/models/llama.tgz).Hash -ne "F2A188B194F25178460EECDA7A7619B34D0B53421588FAA2E6F0287A96674F28"){throw "llama.cpp 오류"}
tar -xf build/models/llama.tgz -C build/models
if($LASTEXITCODE){throw "llama.cpp 압축 오류"}
Copy-Item build/models/llama.cpp-b6500/LICENSE "$dir/llama-LICENSE.txt"
Copy-Item "$env:ANDROID_HOME/ndk/28.2.13676358/NOTICE" "$dir/ndk-NOTICE.txt"
curl.exe -fsSL https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf -o "$dir/qwen.gguf"
if($LASTEXITCODE -or (Get-FileHash "$dir/qwen.gguf").Hash -ne "B139949C5BD74937AD8ED8C8CF3D9FFB1E99C866C823204DC42C0D91FA181897"){throw "요약 모델 오류"}
./native/build.ps1 $env:ANDROID_HOME build/models/llama.cpp-b6500
