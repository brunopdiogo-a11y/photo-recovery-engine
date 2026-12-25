#!/bin/bash
set -euo pipefail
apk=${1:-Image_Recovery_5.0_beta01.apk}
deps/android-15/apksigner verify "$apk"
deps/android-15/zipalign -c 4 "$apk"
! deps/android-15/aapt dump permissions "$apk"|grep -q uses-permission
for name in seg face sr naf; do unzip -p "$apk" assets/$name.onnx |cmp - models/$name.onnx; done
unzip -tq "$apk"
