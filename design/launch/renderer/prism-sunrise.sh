#!/bin/bash
set -eu -o pipefail
cd "$(dirname "$0")/.."
build=../../app/build/launch
raw=../../app/src/main/res/raw
mkdir -p "$build" "$raw"
omp="$(brew --prefix libomp)"
clang++ -O3 -std=c++17 -ffast-math -Xpreprocessor -fopenmp \
    -I"$omp/include" -L"$omp/lib" -lomp renderer/light.cpp -o "$build/prism-sunrise"

"$build/prism-sunrise" 6 1280 102 2 | ffmpeg -v error -y \
    -f rawvideo -s 1280x576 -pix_fmt rgb24 -framerate 60 -i - \
    -vf "scale=out_color_matrix=bt709,format=yuv420p" \
    -c:v libx264 -profile:v baseline -level:v 3.2 -preset fast -crf 16 \
    -colorspace bt709 -color_primaries bt709 -color_trc bt709 \
    -movflags +faststart -an "$build/prism-sunrise.mp4"
cp "$build/prism-sunrise.mp4" Vyra-Prism-Sunrise.mp4
cp "$build/prism-sunrise.mp4" "$raw/vyra_intro.mp4"
ffmpeg -v error -y -i Vyra-Prism-Sunrise.mp4 \
    -vf "select='eq(n,0)+eq(n,16)+eq(n,30)+eq(n,42)+eq(n,60)+eq(n,101)',scale=640:288,tile=2x3" \
    -frames:v 1 Vyra-Prism-Sunrise.png
