# 协议模板

开发新协议时先看[协议适配与外部插件开发](protocol-development.md)。需要继续维护已有代码时看[当前代码与构建交接](development.md)。

## 在手机上导入

从首页打开「添加服务器配置 → 协议模板 → 导入模板」，选择本地 JSON。核对来源、类型、字段和默认值，在预览中确认导入或替换。返回「手动输入」即可使用。无需重新编译或重启。导入本身不会添加节点或发起连接。

可以先在管理页导出内置模板作为起点，也可以下载 [单出站 SOCKS5 示例](../app/src/test/resources/protocols/socks.json)。导出的是模板定义，不包含已保存节点的地址、密码或流量。文件中写入的默认值会原样导出，切勿在模板里写真实凭据。

要试字段联动，可以下载 [HTTP / HTTPS 示例](../app/src/test/resources/protocols/outbound-http.json)。在普通模式导入后，「手动输入」会同时出现原有 HTTP 和新的 HTTP / HTTPS (JSON)。新建后打开 TLS 可输入 SNI，关闭 TLS 后 SNI 隐藏，保存时会从 JSON 清除。端口默认 443，关闭 TLS 时请自己核对端口。示例使用现有 HTTP 内核支持，不会增加外部依赖。

移除本地文件时，原有内置版本会自动恢复。模板删除后，已创建的单出站节点依旧可以通过原始 JSON 编辑。协议模板不随节点备份迁移，换机前请单独导出。

## 统一目录

内置文件在 [app/src/main/assets/protocols/](../app/src/main/assets/protocols/)，本地导入文件在应用私有目录 `filesDir/protocols/`。APK 内资源只读，两处文件共用同一套解析、排序和查找逻辑。导入时按照模板内容生成文件名，不使用文件选择器返回的路径。

| 文件 | 用途 |
|---|---|
| `<type>.json` | 绑定应用内的专用编辑器，示例见 [SOCKS](../app/src/main/assets/protocols/socks.json) 和 [VLESS](../app/src/main/assets/protocols/vless.json) |
| `outbound-<type>.json` | 自动生成单个 sing-box 出站或已适配端点的表单 |

同类型的专用编辑器与单出站表单可共存。同类同类型的模板只有一份生效，本地版本优先。替换需要确认，删除本地版本不会找回更早的本地版本。模板保存采用同目录临时文件和原子替换。

## 字段说明

使用 UTF-8 JSON，每份最多 64 KiB，最多保存 128 份本地模板。禁止重复键、未知顶层字段、脚本入口和任意 Activity 类名。版本号为数字 1。所有模板均包含 `type` 和 `title`，可通过 `order` 指定手动输入菜单的排列顺序（0 至 9999，默认 155）。

### 调整专用编辑器

17 个内置入口各有一份 JSON。保留导出文件中的 `type`、`editor` 和可选的 `variant`。可修改 `title`、`order`、`fieldOrder`。VMess、VLESS 共用一个编辑器，VLESS 通过 `"editor": "vmess", "variant": "vless"` 选择。自定义配置和链式代理内置标题引用本地化字符串。

**调整顺序时请保留完整的字段列表。** Compose 动态表单直接遍历 `fieldOrder`，只写几个键会让其他控件消失，列表为空时会退回三个通用键。旧 Preference 页面才会在原分类中局部重排。导入时最多接受 128 个不重复的键，每个键必须来自该内置模板。

### 新增通用单出站

不填 `editor`、`variant` 或 `fieldOrder`，改用 `fields` 和可选的 `defaults`。模板适用于当前 APK 内核已支持的出站，以及已经在应用中登记的端点。内核实现、端点分类、外部进程、分享链接和订阅格式转换各有独立的代码入口。WARP 的 `usque` 保留给「工具 → WARP」，禁止本地覆盖。

| 属性 | 含义 |
|---|---|
| type | 内核的出站类型，重新打开表单时也用它匹配 |
| defaults | 新建时固定选项及默认值，不含 type 和 tag |
| fields | 按显示顺序排列，1 至 64 个输入字段 |
| path | 对象路径，如 `server_port`、`tls.enabled`，最多 160 字符、12 段。不支持数组下标，首段不能为 type 或 tag |
| label | 显示标题 |
| kind | `text` 普通文本，`secret` 遮盖文本，`port` 端口 1 至 65535，`integer` 有符号 64 位整数，`boolean` 开关，`pem` 多行文本，`private` 多行遮盖文本 |
| required | 布尔值，默认 false。必填开关需显式配置默认值 |
| choices | 下拉选项，最多 64 个互异字符串。数字选项也要写成字符串，例如 `["4","6"]`。保存时按 kind 转换 |
| when | 单个等值条件，例如 `"version=4"`、`"tls.enabled=true"`。只能引用排在前面的字段，按字符串比较 |

### 写入与排错

- `type` 以英文字母或下划线开头，其余可含数字和连字符，总长不超过 64。路径每段遵循相同字符规则。标题和字段标签最长 96 字符。不能重复声明路径，也不能同时声明 `tls` 和 `tls.enabled`。
- `defaults` 按真实 JSON 结构填写，例如 `{"tls":{"enabled":true}}`。端口、整数和布尔值不加引号。不要为 `secret` 或 `private` 写非空默认值，也不要把秘密放进 `choices`。下拉菜单会直接显示选项。
- 内嵌表单自动更新有效草稿，弹窗表单点「应用」更新草稿，最后用编辑器顶部的勾保存节点。隐藏或清空的已声明字段会被移除，未声明的原始选项通常保留。`pem`、`private` 可读取字符串数组，编辑后按多行字符串回写。
- 如果没有显示表单，先检查是否为单节点 JSON、`type` 是否匹配、字段类型是否正确。原始 JSON 模式可用于修复。模板通过校验只代表结构有效，实际连接还需测试。
- `secret` 和 `private` 仅负责界面遮盖。存储和分享沿用自定义配置的逻辑，分享前核对原始内容。
