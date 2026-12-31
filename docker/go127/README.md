# Go 1.27 Android build container

## Usque compatibility check

Use the source archive and mounts from the core build below. Run the following
commands in the same Docker container:

```sh
set -e
nb4a-build core
cd /workspace/NekoBoxForAndroid-work/libcore
go mod verify
go mod tidy -diff
tags=with_gvisor,with_quic,with_wireguard,with_utls,with_clash_api,badlinkname,tfogo_checklinkname0
go test -count=1 -v -tags="$tags" -ldflags=-checklinkname=0 ./...
```

The client configuration tests cover Snell v4/v6, OpenConnect and OpenVPN.
These tests do not connect to live VPN servers.

The Android core links Usque's HTTP/2 and HTTP/3 clients with sing-box.
Tests use temporary keys, simulated account responses and loopback CONNECT-IP
servers. They do not register devices or contact WARP. The WARP tool can probe
a single handshake or add a MASQUE node to a local group. The outbound uses
the existing sing-box dialer and gVisor stack. A node stores a reference to
an Android Keystore protected account. After restoring a backup on another
device, select a local account in the node editor before connecting.

The upstream [v5.0.0 commit](https://github.com/Diniboy1123/usque/tree/671805cc9fd54748ace416710c886d556fb33bd0)
uses a module path without a major version suffix. Go resolves that commit to
`v1.5.1-0.20261213205028-671805cc9fd5`. Keep the commit pinned and use
`go list -m -json github.com/Diniboy1123/usque@<commit>` when updating.
The upstream [MIT notice](../../libcore/usque/LICENSE.md) accompanies this adapter.

## Compose UI checks

For a host with the existing Go 1.27 image, refresh only the container build
script. The full Dockerfile also includes this script on a fresh installation.
Run from the repository root. Set RUN_DIR to a completed remote regression
directory with source.tar.gz and out/libcore.aar from the same revision.

```sh
sudo docker build --pull=false --network=none -f docker/go127/Dockerfile.ui \
  -t nb4a-go127:1.27.5-compose docker/go127
sudo docker run --rm --network host \
  -e SOCKS_PROXY_HOST=127.0.0.1 -e SOCKS_PROXY_PORT=1080 \
  -e TEST_PACKAGE_SUFFIX=go127 \
  -v "$HOME/nb4a-sing114/gradle-cache:/root/.gradle" \
  -v "${RUN_DIR:?}/source.tar.gz:/tmp/source.tar.gz:ro" \
  -v "$RUN_DIR/out/libcore.aar:/out/libcore.aar:ro" \
  nb4a-go127:1.27.5-compose nb4a-build ui
```

This resolves Compose and Material 3 into the mounted Gradle cache, compiles
PreviewDebug Kotlin and runs Android JVM tests without building Go, downloading
geographic databases or installing an APK. The Gradle files in the archive
select library versions. Omit the proxy variables and host networking on a
network with direct access. Use the full regression runner for APK packaging.

After a successful run, repeat the UI check with `--network none` and no
proxy variables to verify the cache. Run this separately from other builds
using the same cache so Gradle can acquire its locks. This checks the UI
only. A full build still fetches Go Mobile and geographic databases.

The current build machine also has a small local Maven repository under
`gradle-cache/nb4a-compose`. Its `gradle-cache/init.d/nb4a-compose.gradle`
selects only `androidx.collection:collection-ktx:1.6.0` and
`androidx.lifecycle:lifecycle-common-java8:2.10.0` for this app in the
container. Both JARs were verified against their Google Maven module metadata
after proxy timeouts. This cache is separate from the Docker image. New hosts
can fetch these dependencies from Google Maven normally.

## Full toolchain

This image installs Go 1.27.5, JDK 17, Android SDK platforms 23 and 37.0, Build Tools 36.1.0, and NDK 29.0.14206865 on the existing `ubuntu:latest` base image. It does not install tools on the host.

Build the image from the repository root:

```sh
sudo docker build --pull=false --network host -t nb4a-go127:1.27.5 docker/go127
```

On a host that needs the local SOCKS5 proxy, add these build arguments:

```sh
--build-arg HTTP_PROXY=socks5h://127.0.0.1:1080 \
--build-arg HTTPS_PROXY=socks5h://127.0.0.1:1080 \
--build-arg 'SDKMANAGER_PROXY_ARGS=--proxy=socks --proxy_host=127.0.0.1 --proxy_port=1080'
```

The source archive must contain sibling directories `NekoBoxForAndroid-work`, `sing-box`, and `libneko`. The container entry point `nb4a-build all` produces the AAR and APK. `nb4a-build core` produces only the AAR, `nb4a-build apk` reuses `/out/libcore.aar`, and `nb4a-build tidy` exports the Go module files to `/out`. See the [Go 1.26 container instructions](../go126/README.md) for the full `docker run` command and replace the image tag with `nb4a-go127:1.27.5`.

The project installs both official `gomobile` and `gobind` from one pinned `golang/mobile` commit. It does not run `gomobile init`: that command installs `gobind@latest` and could break the pinned pair. Platform 23 supplies `android.jar` to `gomobile bind -androidapi 23`.
