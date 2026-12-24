# myNote 完整迁移包格式规范（v1）

**状态**：首版实现规范，与正式版 `NoteDocument` v1 和 `app.mynote.transfer` 同步。

## 1. 设计目标

- 完全离线、跨品牌 Android 手机可逆迁移。
- 不依赖设备 Keystore、Android URI、SQLite 行号、本机路径、HTML 或 Span 对象。
- 保留目录层级（含空目录）、稳定 UUID、独立标题留空状态、正文块顺序、格式、置顶、创建与修改时间、待办勾选、表格及未重编码原始附件。
- 不迁移应用锁设置、设备密钥、系统凭据及最近删除条目。

## 2. 外层容器

### 2.1 未加密包（`.mynote`）

标准 ZIP 文件（UTF-8 条目名），扩展名 `.mynote`，MIME `application/octet-stream`。支持流式写入与读取，避免把整包或单个大附件读入内存。

```text
manifest.json             格式版本、导出范围、条目计数、各文件长度与 SHA-256
folders.json              有效目录列表（含空目录）
notes/<note-id>.json      单篇笔记元数据、文档版本、有序块与附件引用
attachments/index.json    附件元数据索引（按 attachmentId 去重）
attachments/<media-id>    原始未重编码媒体字节
```

安全约束：
- 包内路径只使用受控 ASCII UUID 或固定文件名，绝不将用户标题或原始文件名用作解包路径。
- 导入时拒绝包含 `..`、前导 `/`、反斜杠、重复条目、超限条目数或超出声明大小/磁盘可用空间的包。

### 2.2 加密包（`.mynote`）

当用户启用「密码加密」时，外层文件采用自描述二进制信封保护整个 ZIP（包括目录名、标题、文件名与附件）：

```text
Bytes  0.. 7 : Magic "MYNOTE01" (ASCII)
Bytes  8.. 8 : Format version (uint8 = 1)
Bytes  9.. 9 : KDF algorithm (uint8 = 1 -> PBKDF2WithHmacSHA256)
Bytes 10..13 : KDF iterations (uint32 big-endian, default 210000, max 1000000)
Bytes 14..14 : Salt length (uint8 = 32)
Bytes 15..46 : Random salt (32 bytes)
Bytes 47..47 : Cipher algorithm (uint8 = 1 -> Tink AES256_GCM_HKDF_1MB Streaming AEAD / chunked AES-GCM)
Bytes 48..   : Authenticated encrypted payload stream (wrapping the entire ZIP archive)
```

实现要点：
- 采用独立备份密码与随机盐派生 256 位主密钥材料，与设备 Keystore 完全无关。
- 使用分块认证加密（Streaming AEAD），支持大文件流式加解密，任意字节篡改或密码错误均在验证失败后立即终止，绝不回退为明文读取。
- 密码不记录、不随包存储、不可通过指纹找回。
- 对本机加密文件与导出加密包均使用相同原则：若使用 Tink `AesGcmHkdfStreaming`，header 由 Tink 自身写入并在 Associated Data 中绑定上述固定前缀（`magic || version || kdf || iterations || salt`），防止降级与参数篡改。

## 3. JSON 数据合同

所有 JSON 文件使用 UTF-8 无 BOM 编码。时间戳为 UTC 毫秒整数（`epochMs`）。

### 3.1 `manifest.json`

```json
{
  "formatVersion": 1,
  "appVersion": "0.1.0",
  "scope": "all",
  "exportedAt": 1766548800000,
  "folderCount": 2,
  "noteCount": 5,
  "attachmentCount": 3,
  "entries": [
    { "path": "folders.json", "size": 256, "sha256": "..." }
  ]
}
```

- `formatVersion` 高于客户端支持版本时，导入端必须停止并提示升级，不得丢弃未知块继续导入。
- `scope` 取值为 `"all"`、`"selection"` 或 `"single"`。

### 3.2 `folders.json`

```json
{
  "folders": [
    {
      "id": "folder-uuid",
      "parentId": null,
      "name": "工作",
      "createdAt": 1766548000000,
      "updatedAt": 1766548000000
    }
  ]
}
```

- `parentId` 为 `null` 表示根目录。
- 导入局部包时，若某个父目录不在包内且目标机不存在该有效目录，则该目录或笔记作为顶层导入预览提示。

### 3.3 `notes/<note-id>.json`

```json
{
  "id": "note-uuid",
  "folderId": null,
  "title": "",
  "documentVersion": 1,
  "document": {
    "version": 1,
    "blocks": [
      {
        "type": "text",
        "id": "block-uuid",
        "style": "paragraph",
        "checked": false,
        "runs": [
          { "t": "示例正文", "s": 16, "b": true, "i": false }
        ]
      }
    ]
  },
  "pinned": false,
  "createdAt": 1766548000000,
  "updatedAt": 1766548800000
}
```

- `title` 为空字符串 `""` 时保持留空状态，不回填正文首行。
- `document.blocks[].style` 允许值：`paragraph`、`h1`、`h2`、`h3`、`bullet`、`task`。
- `runs[]` 中 `s`（字号 12..32 sp）、`b`（加粗）、`i`（斜体）为可选字段，缺省为 `16`、`false`、`false`。

### 3.4 `attachments/index.json`

```json
{
  "attachments": [
    {
      "id": "att-uuid",
      "kind": "photo",
      "originalName": "lake.jpg",
      "mimeType": "image/jpeg",
      "size": 102400,
      "sha256": "...",
      "width": 1920,
      "height": 1080,
      "durationMs": 0
    }
  ]
}
```

- `sha256` 按未加密原始字节计算，用于导入完整性校验与内容比对。

## 4. 冲突与去重语义

导入端按稳定 `id` 对比本机有效/最近删除条目：
1. 本机不存在该 `id`：新增。
2. 本机存在有效条目，且语义内容（目录名/父目录、标题、正文 JSON、置顶、附件摘要）一致：跳过。
3. 内容或位置不同，或本机同 `id` 处于最近删除：冲突。
   - 默认「保留两个版本」：为冲突子树分配新 UUID，重写内部父子引用和附件引用，名称/显示名追加「（导入）」，并记录导入版本摘要，避免再次导入同一版本时重复生成副本。
   - 关闭「保留两个版本」：跳过该冲突项，绝不覆盖本机数据。
4. 不同 `id` 的同名笔记各自保留；不同 `id` 的同层同名文件夹禁止静默合并。
