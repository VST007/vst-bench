#!/usr/bin/env bash
# Checks the app without GitHub minutes: the C++ jobs, the Kotlin code against Android 36, and all unit tests. About a minute.
# It can't draw a screen or build an APK. Run it before every push. Tools are downloaded once, into $T.
set -euo pipefail
R="$(cd "$(dirname "$0")/.." && pwd)"; T="${T:-$HOME/.cache/vst-bench-local}"; mkdir -p "$T/stub"; cd "$T"
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
[ -d kotlinc ] || { curl -sfL -o k.zip https://github.com/JetBrains/kotlin/releases/download/v2.1.0/kotlin-compiler-2.1.0.zip && unzip -q k.zip && rm k.zip; }
[ -d json ] || { git clone -q --depth 1 -b 20240303 https://github.com/stleary/JSON-java json 2>/dev/null; mkdir -p jc; javac -nowarn -d jc $(find json/src/main -name '*.java') 2>/dev/null; }
[ -s android.jar ] || { git clone -q --depth 1 --filter=blob:none --no-checkout https://github.com/Sable/android-platforms plat; git -C plat show HEAD:android-36/android.jar > android.jar; }
JUNIT="$(find / -name 'junit-4*.jar' -not -path '/proc/*' 2>/dev/null | head -1 || true)"; HAM="$(find / -name 'hamcrest-core*.jar' -not -path '/proc/*' 2>/dev/null | head -1 || true)"
# What Gradle would make: R, BuildConfig, and the one androidx class.
python3 - "$R" <<'PY'
import os,re,sys
r=sys.argv[1]+"/app/src/main/res/"; g=open(sys.argv[1]+"/app/build.gradle.kts").read()
d=[f.split('.')[0] for x in ("drawable","drawable-nodpi") for f in os.listdir(r+x)]; fonts=[f.split('.')[0] for f in os.listdir(r+"font")]
c=lambda v:"".join(f"const val {x}={i+1};" for i,x in enumerate(v))
open("stub/S.kt","w").write("package com.vst.bench\nobject R { object drawable {"+c(d)+"}\nobject font {"+c(fonts)+"} }\nobject BuildConfig { const val DEBUG=true; val IN_APP_UPDATE=false; const val VERSION_CODE="+re.search(r"versionCode = (\d+)",g)[1]+"; const val VERSION_NAME=\""+re.search(r'versionName = "(.*)"',g)[1]+"\"; const val UPDATE_URL=\"asset:update/app.json\"; const val PHONES_URL=\"asset:update/phones.json\"; const val SEND_URL=\"https://example.org/test\" }\n")
open("stub/F.kt","w").write("package androidx.core.content\nobject FileProvider { fun getUriForFile(c: android.content.Context, a: String, f: java.io.File): android.net.Uri = TODO() }\n")
PY
g++ -std=c++17 -O2 -ffp-contract=off -Wall -Wextra -pthread "$R/ci/native_test.cpp" -o native_test && ./native_test | tail -1
python3 -c "import ast,sys; ast.parse(open(sys.argv[1]).read())" "$R/ci/smoke.py"
K="kotlinc/bin/kotlinc -jvm-target 17 -nowarn"
$K -no-jdk -cp jc:android.jar -d m.jar stub/*.kt "$R"/app/src/main/java/com/vst/bench/*.kt
$K -Xfriend-paths="$T/m.jar" -cp "jc:m.jar:$JUNIT" -d t.jar "$R"/app/src/test/java/com/vst/bench/*.kt
cd "$R/app"
java -cp "$T/jc:$T/m.jar:$T/t.jar:$JUNIT:$HAM:$T/kotlinc/lib/kotlin-stdlib.jar:$T/android.jar" org.junit.runner.JUnitCore $(cd src/test/java/com/vst/bench && ls | sed 's/\(.*\)\.kt/com.vst.bench.\1/') | grep -v -E '^\s+at (org.junit|java|jdk)' | head -40
python3 -I "$R/ci/check_sent.py" --test
node "$R/ci/helper_test.mjs"
