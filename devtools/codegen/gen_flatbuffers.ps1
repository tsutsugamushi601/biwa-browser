# FlatBuffers の定義（schema/biwa.fbs）から Rust と Java のコードを作る。
# flatc は 25.2.10（Rust の flatbuffers と Java の flatbuffers-java と同じ版）を使う。
# 使い方: pwsh -File devtools/codegen/gen_flatbuffers.ps1（flatc の場所は FLATC で教える）
$ErrorActionPreference = 'Stop'
$repo = Resolve-Path (Join-Path $PSScriptRoot '..\..')
$here = Join-Path $repo 'rust\crates\biwa-ffi'
$flatc = if ($env:FLATC) { $env:FLATC } else { 'flatc' }
if (-not (Get-Command $flatc -ErrorAction SilentlyContinue)) { throw "flatc が見つかりません: $flatc（25.2.10 を入れるか FLATC で場所を教える）" }
$ver = & $flatc --version
if ($ver -notmatch '25\.2\.10') { throw "flatc の版が違います: $ver（25.2.10 が要る）" }
$schema = Join-Path $here 'schema\biwa.fbs'
$rustOut = Join-Path $here 'src\bridge'
$javaOut = Join-Path $repo 'core-rust\src\main\java'
Remove-Item -Recurse -Force (Join-Path $javaOut 'org\biwa\core\fb') -ErrorAction SilentlyContinue
& $flatc --rust -o $rustOut $schema
if ($LASTEXITCODE -ne 0) { throw 'flatc --rust failed' }
& $flatc --java --java-package-prefix org.biwa.core -o $javaOut $schema
if ($LASTEXITCODE -ne 0) { throw 'flatc --java failed' }
Write-Host "作りました: $rustOut\biwa_generated.rs と $javaOut\org\biwa\core\fb"
