#!/usr/bin/env bash
# Host-side regression tests for the native core (needs g++, python3 with numpy/tifffile/pillow/ephem, and a JDK for the JNI test).
#   pip install numpy tifffile pillow ephem --break-system-packages
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
SRC="$HERE/../../app/src/main"
OUT=/tmp/astra-tests
mkdir -p "$OUT"
cd "$HERE"
CORE="$SRC/cpp/common.cpp $SRC/cpp/dng.cpp $SRC/cpp/core.cpp $SRC/cpp/stack.cpp $SRC/cpp/trail.cpp"
FLAGS="-O2 -std=c++17 -pthread -Wall -I$SRC"

echo "== astronomy vs PyEphem"
g++ $FLAGS -o "$OUT/test_astro" test_astro.cpp "$SRC/cpp/astro.cpp"
TEST_ASTRO="$OUT/test_astro" python3 check_astro.py > "$OUT/astro-report.txt"
sed -n '1,12p' "$OUT/astro-report.txt"

echo "== synthetic DNG data (Android layout, big-endian samples) and little-endian variant"
python3 gen_dng.py "$OUT/dng_be" 24 be >/dev/null
python3 gen_dng.py "$OUT/dng_le" 6 le >/dev/null
python3 gen_dng.py "$OUT/dng_dark" 8 be dark >/dev/null
python3 gen_dng.py "$OUT/dng_flat" 8 be flat >/dev/null
# the evaluator expects truth files next to the data
echo "== stacking: all five methods"
g++ $FLAGS -o "$OUT/test_stack" test_stack.cpp $CORE
for m in 0 1 2 3 4; do rm -f "$OUT/out_m$m.reg"; "$OUT/test_stack" "$OUT/dng_be" $m "$OUT/out_m$m" >/dev/null; done
python3 eval_stack.py
echo "== masters (dark / flat)"
g++ $FLAGS -o "$OUT/test_master" test_master.cpp $CORE
"$OUT/test_master"
echo "== startrail (max, comet+circular+foreground)"
g++ $FLAGS -o "$OUT/test_trail" test_trail.cpp $CORE
"$OUT/test_trail" "$OUT/dng_be" 0
"$OUT/test_trail" "$OUT/dng_be" 2 circ
echo "== JNI from a JVM"
JH="${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-amd64}"
g++ $FLAGS -fPIC -shared -I"$JH/include" -I"$JH/include/linux" -o "$OUT/libastra_native.so" "$SRC/cpp/jni.cpp" "$SRC/cpp/astro.cpp" $CORE
mkdir -p "$OUT/jclasses"
( cd jni && javac -d "$OUT/jclasses" com/astra/app/nat/Native.java T.java && java -Djava.library.path="$OUT" -cp "$OUT/jclasses" T )
echo "== exposure controller simulation"
python3 sim_exposure_controller.py | tail -4
echo "ALL DONE"
