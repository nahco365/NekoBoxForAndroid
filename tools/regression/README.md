# 一键回归测试

在 Windows 上连接已解锁的 Android 手机，开启 USB 调试。手机中需已配置可用的测试节点。编译机使用现有的 `ssh.txt`、`nb4a-go127:1.27.5` Docker 镜像和宿主机 SOCKS5 1080 端口。电脑需有 Python 3、`paramiko` 和 ADB。

在本仓库根目录运行：

```powershell
tools\regression\run.bat
```

命令将当前源码和依赖工作树打包到编译机。在 Docker 容器中重新生成 AAR 与预览 APK，运行 libcore、sing-box 定制模块和 Android 单元测试。测试通过后会更新手机上已有的 `moe.nb4a.beta.debug.go127` 包，保留应用数据。接着检查连接循环、应用内 URL 测试、通过手机混合代理的 HTTPS 请求、后台服务、上传下载速率字段、分组与规则等页面、崩溃记录。结束时恢复运行前的代理连接状态。测试过程中请保持手机解锁和 USB 连接。

每次运行的 `report.md`、`report.json`、日志和 APK 位于 `build/regression/<时间编号>/`。报告中的 `FAIL` 表示检测失败，`BLOCKED` 表示环境阻止了检测，`SKIP` 表示未选择可选项目。程序退出码分别为 1、2、0。报告不采集完整手机日志、节点地址、订阅内容或认证信息。APK 和源码压缩包可能包含敏感配置与项目素材，请按本地构建产物管理。

只检查已安装版本、不重新编译时运行 `tools\regression\run.bat --device-only`。只做容器构建和单元测试时运行 `tools\regression\run.bat --build-only`。使用 `--wifi-reconnect` 会临时关闭再恢复 Wi-Fi，须使用 USB ADB。若手机的混合代理端口与默认的 2080 不同，加入 `--mixed-port 端口`。多台 ADB 设备时加入 `--serial 设备序列号`。代理端口可用 `--proxy-port 端口` 指定。

应用的 UI 自动点击依赖 ADB 输入事件。部分 MIUI 设备还需打开开发者选项中的“USB 调试（安全设置）”。工具只操作指定的调试包，并在报告中明确列出未覆盖的协议组合、规则结果、订阅更新、备份恢复和长期稳定性。这些项目需要对应的测试节点、数据或更长时间的专项测试。

如果 MIUI 的 `uiautomator dump` 在流量刷新时返回空界面，可在 Python 虚拟环境中安装 `uiautomator2`，然后运行 `tools\regression\run.bat --device-only --uiautomator2 --serial 设备序列号`。此选项会通过 ADB 启动辅助进程读取控件，结束时停止该辅助进程。默认仍使用系统自带的 UIAutomator。

在 Compose 首页测试分组切换时加入 `--group-switches`。测试需要两个可见且名称不同的相邻分组，会往返切换三次并尝试恢复原分组。运行时不要操作屏幕。报告记录每次切换的帧数和最大 Vsync 间隔，不记录分组名称。通过表示能完成切换并读取帧统计，间隔可能包含空闲时间，不能单独用来判定流畅度。

使用新版 Compose 侧边栏时可加入 `--drawer-back`。测试在设置页打开侧栏，第一次返回应收起侧栏并留在设置页，第二次返回应回到配置页。
