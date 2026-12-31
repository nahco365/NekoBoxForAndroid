#!/usr/bin/env bash
set -euo pipefail

mode=${1:-all}
case "$mode" in
  core|apk|all|tidy|ui) ;;
  *) echo "Usage: $0 [core|apk|all|tidy|ui]" >&2; exit 2 ;;
esac

tar -xzf /tmp/source.tar.gz -C /workspace
cd /workspace/NekoBoxForAndroid-work

# Windows checkouts can have CRLF shell scripts. Fix only the container copy.
find buildScript libcore -type f -name '*.sh' -print0 | xargs -0 -r sed -i 's/\r$//'
sed -i 's/\r$//' run gradlew
find buildScript libcore -type f -name '*.sh' -print0 | xargs -0 -r chmod +x
chmod +x run gradlew

if [[ -n ${TEST_PACKAGE_SUFFIX:-} ]]; then
  sed -i "s/applicationIdSuffix = \"debug\"/applicationIdSuffix = \"debug.${TEST_PACKAGE_SUFFIX}\"/" buildSrc/src/main/kotlin/Helpers.kt
fi

if [[ $mode == tidy ]]; then
  (cd libcore && ./init.sh && go mod tidy)
  cp libcore/go.mod libcore/go.sum /out/
fi

if [[ $mode == core || $mode == all ]]; then
  (cd libcore && ./init.sh)
  bash buildScript/lib/core/build.sh
  cp app/libs/libcore.aar /out/libcore.aar
fi

if [[ $mode == apk || $mode == all || $mode == ui ]]; then
  mkdir -p app/libs
  if [[ $mode != all ]]; then
    cp /out/libcore.aar app/libs/libcore.aar
  fi
  printf 'sdk.dir=%s\n' "$ANDROID_HOME" > local.properties
  if [[ -n ${SOCKS_PROXY_HOST:-} ]]; then
    export GRADLE_OPTS="${GRADLE_OPTS:-} -DsocksProxyHost=${SOCKS_PROXY_HOST} -DsocksProxyPort=${SOCKS_PROXY_PORT:-1080}"
  fi
  if [[ $mode == ui ]]; then
    # Resolve Compose via the project's Gradle configuration and validate the UI
    # without fetching GeoIP/GeoSite assets or rebuilding the native library.
    ./gradlew :app:compilePreviewDebugKotlin :app:testPreviewDebugUnitTest --console=plain
    exit 0
  fi
  ./run init action gradle
  ./gradlew app:assemblePreviewDebug
  find app/build/outputs/apk -name '*arm64-v8a*.apk' -exec cp {} /out/ \;
fi
