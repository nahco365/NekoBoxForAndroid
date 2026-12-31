# 协议适配与外部插件开发

从实际需要决定改哪一层。同一个协议可同时有模板、订阅转换器和内核实现。先查看[当前分支与验证方法](development.md)，在对应分支开发。

| 需求 | 最小改动 | 对照实现 |
|---|---|---|
| 改现有协议的菜单标题或控件次序 | 导出专用模板，保留全部字段键，修改后导入 | [SOCKS](../app/src/main/assets/protocols/socks.json) |
| 已有内核能处理目标 JSON，只缺手动编辑表单 | 写一份单节点模板，先在手机导入 | [HTTP / HTTPS 例子](../app/src/test/resources/protocols/outbound-http.json) |
| 让新客户端支持独立 JSON 和订阅导入 | 登记客户端并测试导入，按需补具体格式的转换 | [Snell](../app/src/main/assets/protocols/outbound-snell.json) |
| sing-box 将该协议定义为 endpoint | 同步登记 Android 与 Go 两侧的端点类型 | [OpenConnect](../app/src/main/assets/protocols/outbound-openconnect.json) |
| 用文件配置多个服务器、证书 | 模板加专用文件解析器和编辑器入口 | [OpenVPN](../app/src/main/assets/protocols/outbound-openvpn-client.json) |
| 需要本机账号和注册流程 | 工具页管理账号，节点只引用本地 ID | [WARP](../app/src/main/assets/protocols/outbound-usque.json) |
| 运行独立可执行程序 | Android 插件声明、进程启动、端口衔接和清理 | [Mieru](../app/src/main/java/io/nekohasekai/sagernet/fmt/mieru/) |

## 1. 做第一份可导入的模板

参考[字段规格](protocols.md)。要复制完整示例，直接用上表的 HTTP / HTTPS 文件。下面展示只有 4 个字段的版本，保存为 UTF-8 JSON 即可导入。

```json
{
  "version": 1,
  "type": "http",
  "title": "HTTP TLS 示例",
  "order": 21,
  "defaults": { "server_port": 443, "tls": { "enabled": true } },
  "fields": [
    { "path": "server", "label": "服务器", "kind": "text", "required": true },
    { "path": "server_port", "label": "端口", "kind": "port", "required": true },
    { "path": "tls.enabled", "label": "启用 TLS", "kind": "boolean", "required": true },
    { "path": "tls.server_name", "label": "SNI", "kind": "text", "when": "tls.enabled=true" }
  ]
}
```

1. 打开普通模式的「添加服务器配置 → 协议模板 → 导入模板」。确认预览中的类型和默认值。相同身份的本地模板会被替换，试验前先导出已有版本。
2. 从「手动输入」选择上面的标题。填入 `proxy.example` 和 SNI，保存并重开。示例地址仅用于表单测试。
3. 关闭 TLS、保存、重开。预期单节点对象为 `{"type":"http","server":"proxy.example","server_port":443,"tls":{"enabled":false}}`。原来的 SNI 应清除。节点名称和运行时 tag 分开管理。
4. 要让所有安装用户默认获得这份表单，将完整文件放到 `app/src/main/assets/protocols/outbound-http.json`，并调整示例共存测试。已有 `http.json` 绑定专用编辑器，两者可共存。

给其他协议写模板时，先准备一份同版本内核可解析的单节点样例。把稳定、非敏感的固定值写进 `defaults`，把用户要修改的值映射成 `fields`。外层 `version` 表示模板格式版本，协议本身的版本在 `defaults.version` 或字段路径 `version`。可参考 Snell 的 4、6 两个版本。切换版本时，声明了 `when` 且变为隐藏的选项会清除。多级联动要单独测，因为当前只比较一个前置字段的值。

## 2. 从菜单跟到运行时

以下路径以 [sagernet](../app/src/main/java/io/nekohasekai/sagernet/) 为根。另一个源码目录是 [nb4a](../app/src/main/java/moe/matsuri/nb4a/)。

| 步骤 | 文件与定位词 | 需要保持的行为 |
|---|---|---|
| 读入 | [ProtocolSpec.kt](../app/src/main/java/io/nekohasekai/sagernet/ui/protocol/ProtocolSpec.kt) 的 `read`、`ProtocolSnapshot.validate` | 先查结构，再按内置定义验证本地覆盖权限。仅调用 parse 不会检查覆盖权限 |
| 安装 | [ProtocolCatalog.kt](../app/src/main/java/io/nekohasekai/sagernet/ui/protocol/ProtocolCatalog.kt) 的 `snapshot/install/remove` | 合并内置与本地定义，按 order 和文件名排序。安装时核对上次预览的内容，写临时文件后原子替换，通知菜单刷新 |
| 手动添加 | [ProtocolEditors.kt](../app/src/main/java/io/nekohasekai/sagernet/ui/protocol/ProtocolEditors.kt) 的 `attach/edit` | 专用入口只启动已登记 Activity。通用模板走 config.json，通过 EXTRA_TEMPLATE 传类型 |
| 编辑 | [ProfileSettingsActivity.kt](../app/src/main/java/io/nekohasekai/sagernet/ui/profile/ProfileSettingsActivity.kt) 的 `DynamicProtocolForm`，以及 [TemplateDialog.kt](../app/src/main/java/io/nekohasekai/sagernet/ui/protocol/TemplateDialog.kt) 的 `OutboundFields` | 重开时根据节点 JSON 的 type 找表单，读取失败保留原始 JSON 编辑路径 |
| 保存 | [OutboundTemplate.kt](../app/src/main/java/io/nekohasekai/sagernet/ui/protocol/OutboundTemplate.kt) 的 `values/apply` 和 [ConfigSettingActivity.kt](../app/src/main/java/moe/matsuri/nb4a/proxy/config/ConfigSettingActivity.kt) | 从原 JSON 合并修改，保留未声明选项。ConfigBean.type 为 1 表示单节点，0 表示整份配置 |
| 导入 | [RawUpdater.kt](../app/src/main/java/io/nekohasekai/sagernet/group/RawUpdater.kt) 的 `parseRaw/parseJSON/profile` | 区分订阅格式、完整文档和独立对象。名称优先取 tag，再取 server 或首个 servers 地址 |
| 分类 | [SingBoxProfiles.kt](../app/src/main/java/io/nekohasekai/sagernet/fmt/SingBoxProfiles.kt) 的 `registry` | 集中维护单节点显示名、独立 JSON 导入和端点分类。未知类型保留原来按类型名显示的行为 |
| 运行 | [ConfigBuilder.kt](../app/src/main/java/io/nekohasekai/sagernet/fmt/ConfigBuilder.kt) 的 `buildConfig` 和 [box_include.go](../libcore/box_include.go) | 将单节点放进 outbounds 或 endpoints，再由对应的核心注册表解析。整份自定义配置走独立分支 |

## 3. 新增内核客户端

先看 `libcore/box_include.go` 和本分支的 `libcore/go.mod`。上游 sing-box 支持某个协议，不代表当前 APK 已把它编入。以下步骤适用于复用 ConfigBean 的客户端。

1. **登记内核。** 普通出站看 `nekoboxAndroidOutboundRegistry`，端点看 `nekoboxAndroidEndpointRegistry`。缺失时加入对应 import 和注册调用，在 [client_protocols_test.go](../libcore/client_protocols_test.go) 增加能被实际注册表解析的最小配置。修改 Go 后重新生成 AAR。
2. **登记 Android 元数据。** 在 `SingBoxProfiles.registry` 选择一条相似的记录。现有写法如下。

```kotlin
"snell" to Client("Snell"),
"openconnect" to Client("OpenConnect", endpoint = true),
"usque" to Client("WARP · MASQUE", standalone = false)
```

3. **加一份表单。** 新文件按 `outbound-<type>.json` 命名，type 与核心一致。只需要通用单节点的协议可以复用 `ProxyEntity.TYPE_CONFIG`，避免增加数据库字段。节点列表显示名来自 `displayType`，手动菜单标题来自模板。
4. **核对导入方式。** `standalone` 控制裸 JSON 对象能否直接走单节点分支。完整文档中的 `outbounds` 会过滤特殊类型，`endpoints` 只接收登记过的端点。`standalone = false` 不会过滤完整文档。检查 `excludedClients` 和 `nonProfiles` 是否还排除了新类型。让完整文档、端点文档、裸对象各有测试。
5. **补格式转换。** Clash YAML 对照 `RawUpdater.parseRaw` 和 `SingBoxProfiles.snell`。分享 URI 对照 `ktx/Formats.kt:parseProxies`、`database/ProxyEntity.kt:toStdLink`、`fmt/UniversalFmt.kt`，按需要给 AndroidManifest 增加 scheme。导入成功和分享后能还原是两项独立测试。
6. **跑验收。** 更新 [NativeClientsTest.kt](../app/src/test/java/io/nekohasekai/sagernet/ui/protocol/NativeClientsTest.kt)，核对类型集合、显示名、手动创建与重开、订阅格式转换。再用测试节点验证独立连接和链式前后置。

### 现有例外

- **OpenVPN** 的文件入口只在编辑器内。[OpenVpnPicker.kt](../app/src/main/java/io/nekohasekai/sagernet/ui/protocol/OpenVpnPicker.kt) 读取文件，[OpenVpnImport.kt](../app/src/main/java/io/nekohasekai/sagernet/fmt/OpenVpnImport.kt) 处理支持的指令。多 remote 配置只编辑 `servers[0]` 的地址、端口和网络，保留其他服务器。外部密钥文件和脚本指令有拒绝用例。
- **WARP** 通过 `ui/WarpTool.kt` 选择账号，`ui/WarpNetwork.kt` 负责专用校验，`database/WarpDevice.kt` 管理本机记录。节点用 account 引用本地账号，不能靠分享节点迁移账号。保持 `ProtocolEditors.attach` 跳过 usque 和 `ProtocolSnapshot.validate` 拒绝本地覆盖。两分支均保留 `libcore/warp_outbound.go` 和 `libcore/usque/`。Beta 额外支持通用 `masque-client` 端点。
- **专用编辑器** 若涉及新 Bean，参考 `fmt/mieru/`、`database/ProxyEntity.kt`、`fmt/KryoConverters.java`、`fmt/TypeMap.kt` 以及 `ProtocolEditors.adapters`。核对类型编号、旧数据反序列化、Room 迁移、Activity 声明和导入导出。Compose 字段在 `ProfileSettingsActivity` 里还涉及 `booleanKeys`、`integerKeys`、`choiceOptions` 和 `visible`。确认 JSON 键与 `init/serialize` 使用的缓存键完全一致。链式代理另外检查 `ChainSettingsActivity`。

## 4. 接入独立 Android 可执行插件

先确认当前 Android 应用会怎样找到插件，再写启动逻辑。现有程序通过本机 SOCKS 端口把核心与外部进程接起来。有独立插件 APK 需求时，优先阅读 [Plugins.kt](../app/src/main/java/moe/matsuri/nb4a/plugin/Plugins.kt)、[PluginManager.kt](../app/src/main/java/io/nekohasekai/sagernet/plugin/PluginManager.kt)、[BoxInstance.kt](../app/src/main/java/io/nekohasekai/sagernet/bg/proto/BoxInstance.kt) 和 [MieruFmt.kt](../app/src/main/java/io/nekohasekai/sagernet/fmt/mieru/MieruFmt.kt)。

### 插件 APK 侧

下面是供宿主发现插件的 Manifest 片段。替换示例的 Provider 类、authority、插件 ID 和库名。插件 APK 还需自行提供 Provider 实现与对应 ABI 的可执行文件。请勿把这个片段直接添加到 NekoBox 主程序。

```xml
<provider xmlns:android="http://schemas.android.com/apk/res/android"
    android:name=".PluginProvider"
    android:authorities="moe.matsuri.exe.example"
    android:exported="true">
    <intent-filter>
        <action android:name="io.nekohasekai.sagernet.plugin.ACTION_NATIVE_PLUGIN" />
        <data android:scheme="plugin" android:host="moe.matsuri.lite"
            android:path="/example-plugin" />
    </intent-filter>
    <meta-data android:name="io.nekohasekai.sagernet.plugin.id"
        android:value="example-plugin" />
    <meta-data android:name="io.nekohasekai.sagernet.plugin.executable_path"
        android:value="libexample.so" />
</provider>
```

- `Plugins.getExtPluginOld` 查询导出的 Provider，匹配 `plugin://moe.matsuri.lite/<id>` 或 `plugin://io.nekohasekai.sagernet/<id>`。插件 ID 必须与调用 `initPlugin` 的参数、元数据及路径一致。
- 备用发现路径使用包缓存和首个 Provider，识别 `moe.matsuri.exe.`、`io.nekohasekai.sagernet.plugin.` 两类 authority 前缀。多个应用声明同一 ID 会产生冲突。导出的 Provider 仅用于发现，不能暴露账号、文件或任意执行接口。
- 宿主从插件应用的 `nativeLibraryDir` 解析可执行文件名并检查 `canExecute()`。检查目标 ABI、解压方式和实际路径。当前内置库回退只明确处理 Hysteria 相关 ID。缺少外部 APK 时，其他类型需要提供相应实现或显示缺失提示。

### NekoBox 侧

1. 在 [PluginEntry.kt](../app/src/main/java/io/nekohasekai/sagernet/fmt/PluginEntry.kt) 登记展示名、ID、包名及来源。同步处理 Bean、编辑器、导入和导出。只增加元数据不会启动程序。
2. 在 `ProxyEntity.needExternal()` 明确何时使用外部进程。`ConfigBuilder` 分配本机端口、写入 `externalIndex`，并在 sing-box 内放置指向该端口的 SOCKS 出站。需要链式代理时检查地址映射、detour 和流量去向。
3. 参考 Mieru 的 `buildMieruConfig(port)`。传入的是本地 SOCKS 监听端口，远端连接使用映射后的 `finalAddress` 和 `finalPort`。如果新进程提供其他本地协议，需同步更改核心侧的衔接出站。
4. `BoxInstance.init()` 解析程序路径并准备配置，`launch()` 通过进程池启动，`close()` 清理文件。不同插件的命令参数、环境变量和 VPN 保护方式各异。比如 Mieru 使用 `MIERU_CONFIG_JSON_FILE`、`MIERU_PROTECT_PATH` 和 `run`。不要把凭据写进命令行、模板默认值或日志。
5. 分别验证缺插件、错误 ABI、配置损坏、进程意外退出、前置和后置、断开重连、后台恢复及临时文件清理。检查实际设备对插件 APK 的包可见性。

## 5. 常见定位顺序

| 现象 | 先查 |
|---|---|
| 模板预览成功却无法安装 | `ProtocolSnapshot.validate` 的内置身份、字段集合、保留类型和本地数量，替换前的源文本是否已变化 |
| 有手动入口但导入裸 JSON 没节点 | `standaloneTypes`、`excludedClients`、`RawUpdater.parseJSON` 的分支次序 |
| 能保存但启动报未知协议 | 最终 JSON 所在数组、`box_include.go`、编译标签和本次构建实际使用的 AAR |
| 重开后字段消失 | `fieldOrder`、缓存键、`when` 和字段类型，检查本地模板是否覆盖了内置模板 |
| 找到插件却启动失败 | ID 冲突、Provider 元数据、实际可执行路径、ABI、参数及本地端口 |
| 单节点能连，链式连接失败 | 分清端点和出站，跟踪 `ConfigBuilder` 的映射及 `BoxInstance` 的进程配置，分别测试链首和链尾 |
