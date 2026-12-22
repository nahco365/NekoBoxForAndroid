# Go 1.27 Android build container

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
