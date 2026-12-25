#!/bin/bash
# Linux x86_64, JDK 17+ (or JRE 21 w/keytool), Python 3.11-3.12, curl, openssl, unzip and zip.
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p deps models licenses
while read -r path url; do
  if [ ! -s "$path" ]; then
    curl --retry 3 -fLsS -o "$path.part" "$url"
    mv "$path.part" "$path"
  fi
done < tools.list
sha256sum -c checksums
unzip -qo deps/build.zip -d deps
unzip -qo deps/plat.zip -d deps
unzip -qo deps/ort.aar -d deps/ort
unzip -p deps/ort.jar ThirdPartyNotices.txt > licenses/ThirdPartyNotices.txt
python3 -m venv .venv
.venv/bin/pip install onnx==1.17.0 numpy==2.2.6
.venv/bin/python prepare.py
