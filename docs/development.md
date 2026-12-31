# 接续开发指南

基线为 2026-12-31 重新发布的 v1.4.7 和同日的 Beta3。本文记录这个时间点的结构。后续若标签、版本号或协议数量变化，以当前分支的源码为准。

- 想写一个能在手机上导入的表单，读[协议模板](protocols.md)。
- 想把一个协议接入内核、订阅和手动添加，读[协议适配与外部插件开发](protocol-development.md)。
- 想验证改动，先用下面的容器测试，再看[真机回归说明](../tools/regression/README.md)。

## 先选分支

| 项目 | 稳定分支 | 测试分支 |
|---|---|---|
| GitHub 分支 | `main` | `testing/sing-box-1.15` |
| 上次发布提交 | `f217ea6` | `2dbaa2c` |
| 发布标签 | `v1.4.7` | `v1.4.5-20261231-Beta3` |
| sing-box | 1.14.10，基础提交 `b6687472` | 1.15.0-beta.7，基础提交 `1914b704` |
| 外部依赖工作树 | `sing-box-1.14` | `sing-box-1.15` |
| 已发布包名 | `moe.nb4a` | `moe.nb4a.beta` |
| 协议目录 | 17 个专用入口、4 份单节点表单 | 17 个专用入口、5 份单节点表单 |
| MASQUE | WARP 专用 usque 出站 | 另有通用 masque-client 端点 |

本地可能有多个 worktree。先运行 `git worktree list`、`git status -sb` 和 `git log -1 --oneline`，按提交核对。目录名中的版本号可能滞后。本次稳定版工作树名仍含 1.4.6，分支名为 `fix/warp-114`。不要直接切换或重置其他正在使用的工作树。

两边共享的 Android 改动需分别验证。把握分支差异时可在有这两个远程引用的仓库运行以下命令。

```sh
git diff --name-status origin/main origin/testing/sing-box-1.15 -- app/src/main/assets/protocols app/src/main/java libcore buildScript/lib/core
```

## 代码位置

| 任务 | 先读这里 |
|---|---|
| 普通模式、简洁模式、分组切换 | [MainShell.kt](../app/src/main/java/io/nekohasekai/sagernet/ui/MainShell.kt)、[ProfilesScreen.kt](../app/src/main/java/io/nekohasekai/sagernet/ui/ProfilesScreen.kt) |
| 启动按钮、网速与延迟 | [ConnectionControls.kt](../app/src/main/java/io/nekohasekai/sagernet/ui/ConnectionControls.kt) |
| 系统栏避让、搜索图标和主题色 | [SystemBars.kt](../app/src/main/java/io/nekohasekai/sagernet/ui/SystemBars.kt)、[PaletteToolbar.kt](../app/src/main/java/io/nekohasekai/sagernet/widget/PaletteToolbar.kt)、[主题实现](../app/src/main/java/io/nekohasekai/sagernet/ui/compose/) |
| 协议注册、表单和文件导入 | [模板目录](../app/src/main/assets/protocols/)、[ui/protocol](../app/src/main/java/io/nekohasekai/sagernet/ui/protocol/)、[专用编辑器](../app/src/main/java/io/nekohasekai/sagernet/ui/profile/) |
| JSON 节点、订阅、运行时配置 | [ConfigBean 与编辑器](../app/src/main/java/moe/matsuri/nb4a/proxy/config/)、[RawUpdater.kt](../app/src/main/java/io/nekohasekai/sagernet/group/RawUpdater.kt)、[SingBoxProfiles.kt](../app/src/main/java/io/nekohasekai/sagernet/fmt/SingBoxProfiles.kt)、[ConfigBuilder.kt](../app/src/main/java/io/nekohasekai/sagernet/fmt/ConfigBuilder.kt) |
| WARP 账号与隧道 | [WarpTool.kt](../app/src/main/java/io/nekohasekai/sagernet/ui/WarpTool.kt)、[WarpDevice.kt](../app/src/main/java/io/nekohasekai/sagernet/database/WarpDevice.kt)、[warp_outbound.go](../libcore/warp_outbound.go)、[usque](../libcore/usque/) |
| 内核版本与补丁 | [固定版本](../buildScript/lib/core/get_source_env.sh)、[补丁](../buildScript/lib/core/patches/)、[Go 依赖](../libcore/go.mod)、[内核注册表](../libcore/box_include.go) |

本次整理把 ConfigBean 的节点类型显示名、端点分类和独立 JSON 导入清单收在 `SingBoxProfiles.registry`。它只管理复用 ConfigBean 的客户端。专用编辑器、外部可执行插件和 Go 的协议注册仍各自负责不同阶段。没有改动数据库格式和内核版本。

## 当前协议清单

- 专用入口包括 SOCKS、HTTP、Shadowsocks、VMess、VLESS、Trojan、Trojan-Go、Mieru、Naive、Hysteria、TUIC、ShadowTLS、AnyTLS、SSH、WireGuard、自定义配置、链式代理。VLESS 复用 VMess 编辑器。
- 普通单节点出站包括 Snell 和 usque。Snell 支持 4、6 两版，WARP 先从工具页选择本机账号。
- OpenVPN 客户端、OpenConnect、WireGuard 写入 endpoints。WireGuard 也有专用编辑器。Beta 另有通用 MASQUE 客户端。
- Trojan-Go、Mieru、Naive 的执行路径依赖外部程序。Hysteria 根据配置判断是否可用内核实现。现有 `TYPE_NEKO` 和 `NekoBean` 保留了旧数据结构，开发新插件时请沿上面的独立进程路径逐项验证。

## 构建与验证

当前使用 Go 1.27.5、JDK 17、Android SDK 37、Build Tools 36.1.0、NDK 29.0.14206865。最低 Android API 23。项目在编译机 Docker 内构建，详见 [Go 1.27 容器说明](../docker/go127/README.md)。

**已有本地工作树**。在相应项目根目录运行下列 PowerShell 命令。需要已有编译机配置、固定版本的 libneko 以及已应用本分支补丁的 sing-box 工作树。回归脚本读取 Git 信息检查依赖。编译机的 SOCKS5 默认端口为 1080，`--proxy-port 0` 可关闭。

```powershell
git status -sb
git diff --check
.\tools\regression\run.bat --build-only
```

**只改 Kotlin、Java、模板或测试**。若容器内已放好对应分支和核心版本的 `app/libs/libcore.aar`、SDK 及资源，可直接从项目根目录运行以下命令。

```sh
./gradlew :app:testPreviewDebugUnitTest --tests 'io.nekohasekai.sagernet.ui.protocol.*' --tests 'io.nekohasekai.sagernet.ui.WarpSettingsTest'
./gradlew :app:testPreviewDebugUnitTest
```

**改了 Go、补丁或编译标签**。重新生成 AAR 并跑 Go 测试。源码目录及依赖须按容器说明准备，容器中项目、`sing-box` 与 `libneko` 互为同级目录。已有打补丁的工作树用上面的回归脚本。干净的 CI 检出可参考 [.github/workflows/release.yml](../.github/workflows/release.yml) 的 `./run lib core` 与 `./run init action gradle`。避免混用两个版本的 AAR。

| 验证目标 | 测试代码 |
|---|---|
| 内置模板名称、权限、导入覆盖、字段类型、HTTP 联动 | [OutboundTemplateTest.kt](../app/src/test/java/io/nekohasekai/sagernet/ui/protocol/OutboundTemplateTest.kt) |
| 客户端显示名、端点分类、Snell 版本、OpenVPN 多服务器 | [NativeClientsTest.kt](../app/src/test/java/io/nekohasekai/sagernet/ui/protocol/NativeClientsTest.kt) |
| WARP 字段取值 | [WarpSettingsTest.kt](../app/src/test/java/io/nekohasekai/sagernet/ui/WarpSettingsTest.kt) |
| 内核实际解析 JSON | [client_protocols_test.go](../libcore/client_protocols_test.go) |

测试通过后，仍需真机核对手动添加、保存重开、分享再导入、订阅更新、端点与链式代理、断开重连。用假数据跑格式测试，真实连接另用测试账号。WARP 的握手测试和实际联网分开记录。测试报告不附订阅令牌、设备记录、私钥或签名信息。

## 发布前注意

- 日常本地试用沿用稳定核心的 `moe.nb4a.debug.go127` 与原调试签名。仅跑单元测试时无需安装 APK。完整真机回归会操作设备，先确认设备和包名。
- 稳定版正式 APK 的版本代码是 [nb4a.properties](../nb4a.properties) 中 VERSION_CODE 乘 5，当前 52 对应 260。重发同名标签时旧客户端的版本名比较不会提示更新。
- 稳定版预览和签名发布都需要手动触发工作流。**推送到 testing/sing-box-1.15 会自动构建并发布预发布版**。测试分支按其自身基准版本、日期和 Beta 序号命名，与本地 Debug 包分开。
- 提交前检查 `git diff --cached --stat`。签名密钥、凭据文件、个人订阅、手机数据库、构建缓存和临时 APK 不进仓库。
