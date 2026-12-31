# Go 1.27 Android build container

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
