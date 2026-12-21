# Go 1.26 Android build container

This image uses the machine's existing `ubuntu:latest` image and installs Go 1.26.12, JDK 17, Android SDK 35, Build Tools 35.0.1, and NDK 25.0.8775105 inside the container. It does not install these tools on the host.

Build the image on the Linux build machine:

```sh
sudo docker build --pull=false -t nb4a-go126:1.26.12 docker/go126
```

The build command expects a read-only `/tmp/source.tar.gz` with these sibling directories at its root: `NekoBoxForAndroid-work`, `sing-box`, and `libneko`. The latter two must be checked out at the commits in `buildScript/lib/core/get_source_env.sh`. It unpacks them into the disposable container filesystem. Mount a separate output directory at `/out`.

```sh
mkdir -p out
sudo docker run --rm --network host \
  -e HTTPS_PROXY=socks5h://127.0.0.1:1080 \
  -e HTTP_PROXY=socks5h://127.0.0.1:1080 \
  -e ALL_PROXY=socks5h://127.0.0.1:1080 \
  -e SOCKS_PROXY_HOST=127.0.0.1 \
  -e SOCKS_PROXY_PORT=1080 \
  -v "$PWD/source.tar.gz:/tmp/source.tar.gz:ro" \
  -v "$PWD/out:/out" \
  nb4a-go126:1.26.12 nb4a-build all
```

Use `nb4a-build core` to produce only `libcore.aar`, or `nb4a-build apk` to use an existing `/out/libcore.aar`. To install beside the existing debug app, pass `-e TEST_PACKAGE_SUFFIX=go126` to `docker run`; this changes the application ID only in the disposable build copy.
