#!/usr/bin/env bash
# Builds and checks the APK with the real key, on GitHub. Makes dist/: the APK, its checksum, and app.json, which tells phones about it.
# Needs KEY (the key as text), RELEASE_KEYSTORE (where to put it for a moment) and RELEASE_KEYSTORE_PASSWORD, from GitHub's secrets.
set -euo pipefail
if [ -z "${KEY:-}" ] || [ -z "${RELEASE_KEYSTORE_PASSWORD:-}" ]; then echo "::error::A signing secret is missing, see RELEASING.md"; exit 1; fi
if grep -q "^helper=.*example" gradle.properties; then echo "::error::The address of the helper is missing in gradle.properties"; exit 1; fi
version="$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)"
code="$(sed -n 's/^ *versionCode = \([0-9]*\)$/\1/p' app/build.gradle.kts)"
name="vst-bench-$version.apk"
trap 'rm -f "$RELEASE_KEYSTORE"' EXIT
printf '%s' "$KEY" | base64 --decode > "$RELEASE_KEYSTORE"
./gradlew --no-daemon testDebugUnitTest assembleRelease
rm -rf dist; mkdir dist
cp app/build/outputs/apk/release/app-release.apk "dist/$name"
cd dist
tools="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)"
# Always the same key: a phone refuses an update that is signed with another one.
certs="$("$tools/apksigner" verify --print-certs "$name")"
grep -q f45c3417c212fe69b1083f7a0c8030aaa389e1a6becd4766023717c0cb9096fa <<< "$certs" || { echo "::error::Not signed with the key of VST Bench"; exit 1; }
badging="$("$tools/aapt2" dump badging "$name")"
if grep -q application-debuggable <<< "$badging"; then echo "::error::A test build"; exit 1; fi
grep -q "package: name='com.vst.bench' versionCode='$code' versionName='$version'" <<< "$badging"
diff <("$tools/aapt2" dump permissions "$name" | grep -o "android\.permission\.[A-Z_]*" | sort -u) <(bash ../ci/permissions.sh)
"$tools/zipalign" -c -P 16 4 "$name"
sha256sum "$name" | tee "$name.sha256"
page="https://github.com/VST007/vst-bench/releases"
jq -n --argjson code "$code" --arg version "$version" --arg apk "$page/download/v$version/$name" --arg sha "$(cut -d' ' -f1 "$name.sha256")" --arg page "$page/tag/v$version" --rawfile notes "../release-notes/$version.md" \
  '{versionCode: $code, versionName: $version, apk: $apk, sha256: $sha, page: $page, notes: $notes}' | tee app.json
