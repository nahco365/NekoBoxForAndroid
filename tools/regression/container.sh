#!/usr/bin/env bash
set -uo pipefail

cd /workspace/NekoBoxForAndroid-work
mkdir -p /out
: > /out/stages.tsv

record() {
    printf '%s\t%s\n' "$1" "$2" >> /out/stages.tsv
    echo "REGRESSION: $1 exit=$2"
}

build_rc=0
nb4a-build all || build_rc=$?
if [[ $build_rc == 0 ]]; then
    apk=$(find /out -maxdepth 1 -type f -name '*arm64-v8a*.apk' -print -quit)
    if [[ -n $apk ]]; then
        "$ANDROID_HOME/build-tools/36.1.0/aapt" dump badging "$apk" > /out/apk-badging.txt || build_rc=$?
    else
        build_rc=1
    fi
fi
record build "$build_rc"

tags='with_gvisor,with_quic,with_wireguard,with_utls,with_clash_api,badlinkname,tfogo_checklinkname0'
core_rc=0
(
    cd /workspace/NekoBoxForAndroid-work/libcore || exit 1
    go test -json -count=1 -timeout=5m -tags="$tags" -ldflags='-checklinkname=0' ./...
) > /out/libcore.jsonl 2>/out/libcore.stderr.log || core_rc=$?
record libcore "$core_rc"

sing_rc=0
(
    cd /workspace/sing-box || exit 1
    go test -json -count=1 -timeout=5m -tags="$tags" -ldflags='-checklinkname=0' \
        ./boxapi ./nekoutils ./common/dialer ./protocol/group ./protocol/vless ./route/rule
) > /out/sing-box.jsonl 2>/out/sing-box.stderr.log || sing_rc=$?
record sing-box "$sing_rc"

java_rc=125
if [[ -f app/libs/libcore.aar && -f local.properties ]]; then
    if [[ -n ${SOCKS_PROXY_HOST:-} ]]; then
        export GRADLE_OPTS="${GRADLE_OPTS:-} -DsocksProxyHost=${SOCKS_PROXY_HOST} -DsocksProxyPort=${SOCKS_PROXY_PORT:-1080}"
    fi
    java_rc=0
    ./gradlew app:testPreviewDebugUnitTest --console=plain > /out/gradle-test.log 2>&1 || java_rc=$?
    if [[ -d app/build/test-results/testPreviewDebugUnitTest ]]; then
        mkdir -p /out/junit
        cp app/build/test-results/testPreviewDebugUnitTest/TEST-*.xml /out/junit/ 2>/dev/null || true
    fi
fi
record android "$java_rc"

[[ $build_rc == 0 && $core_rc == 0 && $sing_rc == 0 && $java_rc == 0 ]]
