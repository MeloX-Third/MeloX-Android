#!/usr/bin/env bash
# Linux host: Mesa EGL/GLES development headers and a C++17 compiler.
set -euo pipefail
cd "$(dirname "$0")/../android/app/src/main/cpp/beatnet"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cxx=("${CXX:-g++}" -std=c++17 -O3 -I.)
"${cxx[@]}" -DPredict=Reference -DAccelerate=NoDevice -c beatnet_native.cpp -o "$tmp/ref.o"
"${cxx[@]}" ../../../test/cpp/beatnet_accel_test.cpp "$tmp/ref.o" beatnet_native.cpp beatnet_accel.cpp beatnet_weights.S \
  -l:libEGL.so.1 -l:libGLESv2.so.2 -o "$tmp/check"
EGL_PLATFORM=surfaceless LIBGL_ALWAYS_SOFTWARE=1 "$tmp/check" 2>&1 | tee "$tmp/shader"
test "$(grep -c 'GLES compute' "$tmp/shader")" -eq 3
EGL_PLATFORM=x11 DISPLAY= "$tmp/check" 2>&1 | tee "$tmp/cpu"
test "$(grep -c 'no verified device' "$tmp/cpu")" -eq 3
