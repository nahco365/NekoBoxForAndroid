# Go 1.26 Android 容器构建

Historical Go 1.26 build baseline. The active build uses Go 1.27.5 and the pinned upstream gomobile/gobind pair; see [Go 1.27](../go127/README.md).

此镜像基于编译机已有的 `ubuntu:latest`（本次为 Ubuntu 26.04），在镜像内安装 Go 1.26.12、JDK 17、Android SDK 37.0 与 23、Build Tools 36.1.0 和 NDK 29.0.14206865。Android 23 平台供 `gomobile bind -androidapi 23` 使用；Android 37.0 平台供 Gradle 编译使用。编译机无需安装或更换这些工具。当前 Dockerfile 下载的是 Linux x86-64 的 Go 包，编译机也必须是 x86-64。

## 构建镜像

在编译机上，从仓库根目录运行：

```sh
sudo docker build --pull=false --network host -t nb4a-go126:1.26.12 docker/go126
```

这台编译机的普通用户不能直接访问 Docker socket，所以使用已有的 `sudo` 权限；不需要修改用户组。`--pull=false` 保证使用现有的 Ubuntu 镜像。若必须通过宿主机的 SOCKS5 代理下载，构建命令再加上 `--build-arg HTTP_PROXY=socks5h://127.0.0.1:1080 --build-arg HTTPS_PROXY=socks5h://127.0.0.1:1080 --build-arg 'SDKMANAGER_PROXY_ARGS=--proxy=socks --proxy_host=127.0.0.1 --proxy_port=1080'`。`sdkmanager` 不识别 `socks5h://` 环境变量，因此 Dockerfile 会清除这类变量并单独传入它支持的代理参数。

## 准备源码并构建

在包含 `NekoBoxForAndroid-work`、`sing-box`、`libneko` 三个并列目录的上级目录，生成源码包。`sing-box` 和 `libneko` 应使用 `buildScript/lib/core/get_source_env.sh` 指定的提交。

```sh
tar --exclude='*/.git' --exclude='*/.gradle' --exclude='*/build' \
  -czf source.tar.gz NekoBoxForAndroid-work sing-box libneko
mkdir -p out debug-signing
sudo docker run --rm --network host \
  -e HTTPS_PROXY=socks5h://127.0.0.1:1080 \
  -e HTTP_PROXY=socks5h://127.0.0.1:1080 \
  -e ALL_PROXY=socks5h://127.0.0.1:1080 \
  -e SOCKS_PROXY_HOST=127.0.0.1 \
  -e SOCKS_PROXY_PORT=1080 \
  -v "$PWD/source.tar.gz:/tmp/source.tar.gz:ro" \
  -v "$PWD/out:/out" \
  -v "$PWD/debug-signing:/root/.android" \
  nb4a-go126:1.26.12 nb4a-build all
```

源码包只读挂载，并在一次性容器里解压；AAR 和 APK 写入宿主机的 `out` 目录。`debug-signing` 保存容器生成的 Debug 签名，供后续测试包复用；不要将其提交到仓库或用于公开发布。可用 `nb4a-build core` 只构建 `libcore.aar`，或用 `nb4a-build apk` 复用 `/out/libcore.aar`。`nb4a-build tidy` 会同步 Go 依赖并将 `libcore/go.mod`、`go.sum` 导出到 `/out`。需要和原 Debug 版并存时，给 `docker run` 增加 `-e TEST_PACKAGE_SUFFIX=go126`，只会修改容器内构建副本的应用 ID。

## 本次遇到的问题

- 此目录保留 Go 1.26.12 镜像以复现旧基线；当前 CI 使用 Go 1.27.5。旧版 `gomobile` 使用的 `gotypesalias=0` 在 Go 1.27 已移除。
- 宿主机的 Java 版本不适合当前 Gradle 基线；镜像安装 JDK 17，构建过程不依赖宿主机 Java。
- 官方 `gomobile` 和 `gobind` 安装在 `GOPATH/bin`；Dockerfile 已将该目录加入 `PATH`。
- Windows 检出的 shell 脚本可能是 CRLF；`nb4a-build` 只在容器内将脚本转为 LF，不修改宿主机源码。
- 编译机的 SOCKS5 代理在 `1080` 端口；`--network host` 让容器访问 `127.0.0.1:1080`，`SOCKS_PROXY_HOST` 同时为 Gradle 配置代理。
- 一次性容器默认每次产生不同的 Debug 签名，相同包名的 APK 无法直接覆盖安装。示例通过 `debug-signing` 挂载固定签名；首次从旧测试包迁移时可使用新的测试包名。
- sing-box 1.14.10 至少要求 Go 1.26；当前 `libcore/go.mod` 使用 Go 1.27。Android 工程使用 SDK 37、Build Tools 36.1.0 和 NDK 29.0.14206865，容器内的 `local.properties` 也须指向同一 NDK。
