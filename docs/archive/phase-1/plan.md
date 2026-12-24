# myNote · Android 首版实现计划

**当前进度：一阶段开发已完成并归档（`1.0.3` / `versionCode = 5`），跨品牌真机及压测等项目待补测。** [HANDOFF.md](./HANDOFF.md) 为历史交接记录，[design.md](../../design.md) 定义产品行为，[myNote.html](./myNote.html) 用于交互比对。以下技术选型、兼容范围与性能数值已按一阶段结果记录，未测真机项仍保持未勾选。

| 范围 | 当前状态 | 对应证据 |
| --- | --- | --- |
| 交互设计 | 已确认 | design.md 第 1 节列出的原型对照路径 |
| P0 本机环境 | 已验证 | 第 2 节工具链与 `mynote_api36` 模拟器记录 |
| P0 正式工程 | 已完成 | 单模块 `:app`、`gradlew`、主题、图标、备份规则、`app.mynote` 与 `.debug` 构建及模拟器冷启动通过 |
| P1～P7 核心实现 | 已完成（模拟器与单测已验） | 加密库（SQLCipher）、Tink 流式加密、原生 `RichNoteEditText`、表格、CameraX/Media3、BiometricPrompt 应用锁、`.mynote` v1 与 Markdown ZIP；详见下方记录 |
| P8 发布与跨品牌真机 | 部分完成（待真机验收） | 签名正式包 `app-release.apk` 已生成并通过 `apksigner` / `zipalign -P 16` / 模拟器冷启动验证；跨品牌真机、无 GMS、API 29～32、真实指纹及 4 GiB 压测标为未验证 |

### 当前构建与验证快照（2026-12-24）

- **applicationId**：正式包 `app.mynote`（`versionCode = 5`，`versionName = "1.0.3"`）；调试包 `app.mynote.debug`。
- **构建命令**：`source .tooling/env.sh && ./gradlew --offline :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease`。
- **依赖版本基线**：JDK 17.0.21.1、Gradle 9.5.0、AGP 9.3.1、Kotlin / Compose 2.4.20、Compose BOM 2026.03.00、Activity Compose 1.12.3、Fragment 1.7.1、Lifecycle 2.10.0、SQLCipher Android 4.10.0、SQLite 2.5.2、Tink Android 1.18.0、Biometric 1.1.0、Media3 1.7.1、CameraX 1.4.2、EXIF 1.4.1、Coroutines 1.10.2、minSdk 29、compileSdk / targetSdk 36。
- **单元测试**：17/17 通过（`DocumentEditorEngineTest` 9、`DocumentJsonCodecTest` 2、`StreamingCipherTest` 2、`MyNotePackageManagerTest` 3、`ThemeTokensTest` 1）。
- **Lint**：0 错误（已通过引入 `fragment:1.7.1` 修复 `InvalidFragmentVersionForActivityResult`；AGP 9.3.1 与 Kotlin 2.4.20 在 `ExperimentalDetector` 的已知崩溃仅禁用该两项检测）。
- **权限审计**：正式包与调试包均无 `INTERNET` 和 `ACCESS_NETWORK_STATE`（已使用 `tools:node="remove"` 阻断第三方库合并）。仅包含 `CAMERA`、`RECORD_AUDIO`、`USE_BIOMETRIC`、`USE_FINGERPRINT`、`DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`。
- **签名正式包**：`app/build/outputs/apk/release/app-release.apk`（52 MB），已导出至 `~/Desktop/myNote.apk`。
  - APK SHA-256：`41cf9a6bfc22da1b7f8ded9063705a06ee00b803e1d6980b3fe5906c80a75acb`
  - 证书指纹（SHA-256）：`716796537a9299f87cfab57aa70a3749dac948f769e31ea52488d562dd1446f1`
  - 密钥文件：`.tooling/signing/mynote-release.jks` 与 `keystore.properties`（已被 `.gitignore` 忽略，请项目所有者独立备份保管）。
  - 16 KB 页面对齐：`zipalign -c -P 16 4` 通过（`16KB_ALIGN_OK`）。
- **迁移格式文档**：[docs/mynote-format-v1.md](../../mynote-format-v1.md)。
- **模拟器验收（`emulator-5562` / `mynote_api36` / Android 16 API 36）**：
  - 调试包冷启动（1055 ms）、正式包冷启动（518 ms），0 崩溃。
  - 已实测空目录首屏、不透明「更多」菜单、新建文件夹与跨重启 SQLCipher 持久化、独立标题聚焦禁用格式栏、正文输入与 `H` 菜单、H2 禁用五键、`＋` 插入菜单、3×3 表格插入与单元格编辑及「编辑表格」胶囊、格式栏收起悬浮球、设置面板、深浅色切换及深色状态栏图标对比度。
- **未验证项（须真机 / 多版本补测）**：
  - 至少两台不同厂商品牌 Android 真机之间的 `.mynote` 往返与微信/QQ/蓝牙实际分享接收。
  - 无 Google Play 服务环境、API 29、API 30～32 最近任务快照遮挡时序与主动截屏兼容性。
  - 真实中文拼音输入法连续组合输入、跨段拖动手柄、长按选字与外接键盘快捷键。
  - 真机 CameraX 拍照/录像、MediaRecorder 录音、相册原件删除后回放与公共媒体库零新增核对。
  - 真实指纹传感器认证弹窗、生物特征变更与密钥失效恢复流程。
  - 大规模压测（1 万篇短笔记、10 万字单篇、4 GiB+ 迁移包）。

每次完成阶段后更新本表和对应复选框，注明验证命令、设备、结果、产物位置及未验证项。环境测试、浏览器原型测试与正式应用验收分别记录。

**交付目标**　同一份签名 APK 可安装在不同品牌的 Android 手机上。用户在旧机离线导出完整包，新机离线导入，继续编辑并再次导出。两次迁移后文字、格式、层级和附件可核对，已删除的相册原件不会影响笔记。

## 1. 执行顺序与里程碑

按 P0 至 P8 推进。先做会影响整体方案的验证，再做完整功能。每阶段结束交付可复现的验证步骤和实际结果，未测的 OEM 行为单列，不能用模拟器结果代替。

| 阶段 | 依赖 | 完成时可以做什么 | 验收 |
| --- | --- | --- | --- |
| P0 环境与空工程 | 无 | 在设备安装无网络权限的空应用 | 构建、运行、依赖基线 |
| P1 技术验证 | P0 | 输入中文并选择跨段文字，加密读写大附件，验证锁屏与截图，完成最小包往返 | A3、A4、A6、A8 的高风险路径 |
| P2 数据与保存 | P1 | 写入一篇带格式笔记，杀进程重开仍可读取，对比导入导出模型 | A3、A6、A8 |
| P3 主界面 | P2 | 建目录、整理、搜索、恢复笔记 | A1、A2 |
| P4 编辑器 | P2、P3 | 在真实输入法下完成原型全部文字和表格操作 | A3、A4、A5 |
| P5 媒体 | P2、P4 | 从本地或现场插入附件，离线浏览和播放 | A5 |
| P6 隐私与应用锁 | P1、P2、P5 | 应用进后台立即锁定，解锁后恢复操作 | A8 |
| P7 换机与分享 | P2、P4、P5、P6 | 完成全部范围与两种格式的导出、完整包恢复及冲突处理 | A6、A7、A8 |
| P8 回归与发布 | P0～P7 | 从源代码复现构建，跨品牌迁移，旧版覆盖升级 | A1～A8 |

## 2. P0 · 工程与环境

### 本机环境

- [x] 核实 JDK、Android SDK、Gradle、模拟器和已连接设备。复用记账项目的工具文件，在本项目 `.tooling/` 建立独立副本，未复制其应用、调试密钥或模拟器数据。无需全局安装。检查时 ADB 未发现已连接的真机。
- [x] 创建并启动 `mynote_api36`，Pixel 7 配置，Android 16 / API 36、Google APIs、arm64-v8a。使用 macOS 硬件加速，ADB 已确认系统启动完成。无 Google 服务环境及其他系统版本留待兼容性测试。

在项目根目录加载本地配置。每个新终端执行一次，退出终端即失效。仅本机使用，`.tooling/` 由 Git 忽略。

```sh
source .tooling/env.sh
java -version
gradle --version
emulator -list-avds
adb devices
```

工具版本为 Temurin JDK 17.0.21.1、Gradle 9.5.0、SDK Platforms 35 / 36、Build Tools 36.0.0、Platform Tools 37.0.3、Command-line Tools 22.0、NDK 28.2.13676358 和 Emulator 37.3.10。启动命令为 `emulator -avd mynote_api36 -port 5562 -no-audio -no-snapshot -gpu software`，避开记账模拟器的 5560 端口。

- [x] 使用独立的临时 Kotlin / Compose 工程验证中文路径、调试签名、离线构建和模拟器启动。测试组合为 AGP 9.3.1、Kotlin 与 Compose 编译器 2.4.20、Compose BOM 2026.03.00、Activity Compose 1.12.3、Lifecycle ViewModel Compose 2.10.0、JUnit 4.13.2，minSdk 29、compileSdk / targetSdk 36。此组合用于验证环境，正式工程版本尚未锁定。
- [x] 仅加载上述环境后运行 `./gradlew --offline clean :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`，52 个任务成功，中文与 emoji 单测 1/1 通过。离线 Lint 0 错误、4 警告，涉及版本更新和临时工程未配置图标、备份规则。已验证 APK 签名和无 INTERNET 权限，模拟器冷启动成功并读到「P0 OK」。已卸载测试包、清理临时工程并关闭模拟器。只缓存了已验证组合，新增依赖首次构建仍可能需要联网。

### 正式工程

- [ ] 在当前根目录建 Android Gradle 工程，保留现有文档、原型、`.gitignore` 和 `.tooling/`。采用 Kotlin、Gradle Kotlin DSL、Gradle Wrapper、单个 `:app` 模块。对照 [AGP 兼容表](https://developer.android.com/studio/releases/gradle-plugin) 选择匹配的 JDK、Gradle 与 SDK，锁定依赖版本，记录构建命令和依赖缓存准备方法。构建依赖下载与 APK 运行权限分开核验。
- [ ] 先按 Android 10（API 29）作为最低兼容目标，compileSdk 和 targetSdk 在开工时取经过验证的稳定组合。无需 Google Play 服务。测试 API 29、30～32、33 及以上的行为差异。遇到无法满足的机型限制，记录实测结果并单独确认，不能自行提高最低版本或放宽隐私要求。
- [ ] 确定长期使用的 applicationId，区分调试和正式包。单 Activity 承载应用，Kotlin Coroutines、Flow、ViewModel 管理状态，Compose 构建页面和菜单，正文通过 AndroidView 接入原生编辑控件。原型 HTML 只作参照，不打包示例数据、模拟键盘和浏览器依赖。
- [ ] 建立明暗主题、圆角、字号、间距、图标和系统栏规范。首屏以空目录启动。检查合并后的 Manifest，移除互联网、无关权限及不必要的导出组件。
- [ ] 运行一次调试构建、单元测试、Lint 和设备启动，保存工具链版本、APK 路径和启动结果。未通过前不进入完整 UI 开发。

**首次构建顺序**　先在根目录加载本机环境并创建 Gradle 配置及 `:app`。当前尚无 `gradlew`，需先用本地 Gradle 生成 Wrapper。沿用已测组合时使用以下命令，`all` 与本机已有缓存一致。

```sh
source .tooling/env.sh
gradle wrapper --gradle-version 9.5.0 --distribution-type all
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
./gradlew --offline clean :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

用上方模拟器命令在独立终端启动 AVD。确认 `adb -s emulator-5562 emu avd name` 为 `mynote_api36`，并且 `adb -s emulator-5562 shell getprop sys.boot_completed` 返回 `1`，再安装正式工程的调试 APK。检查冷启动首屏、合并权限和签名。记录实际 applicationId、版本、APK 路径、测试执行数、Lint 警告及设备结果。空测试任务不算单测通过。

建议源码按职责分包，先保持一个构建模块。

| 包 | 职责 | 可单独验证的边界 |
| --- | --- | --- |
| `app`、`ui` | 导航、主题、首页、搜索、回收站、设置 | 界面事件及状态恢复 |
| `document` | 文档结构、选区归纳、编辑命令、撤销重做 | 纯 Kotlin 输入文档与选区，输出文档、选区、工具栏状态 |
| `editor` | EditText、Span、IME、表格焦点、格式栏 | Android 输入与文档模型双向映射 |
| `data` | Room、迁移、目录树、仓储、搜索、保存队列 | 存储事务、版本迁移、并发写入 |
| `media` | 采集、私有附件、缩略图、预览、播放器 | 输入流到附件 ID，附件 ID 到受控读取流 |
| `security` | 密钥、加解密、应用锁、任务预览 | 认证结果与可见状态、密钥失效行为 |
| `transfer` | 快照、完整包、Markdown、导入预检、分享 | 独立于设备和数据库文件的往返测试 |

## 3. P1 · 先验证四条关键路径

以下验证用合成数据和最小界面完成。任何一项失败，先修正实现并重测，保留已确认的交互。

| 验证 | 最小实现 | 通过条件 |
| --- | --- | --- |
| 中文编辑 | 单个正文 EditText 支持连续段落、三级标题、列表、一个媒体占位和表格单元格。记录 IME 组合区与选区变化，不记录文字 | 拼音候选不断、中文不重复、emoji 不拆分、跨段选择稳定。滑字号不丢焦点，混合选区只改正文 |
| 数据与媒体 | 在 Room 接入 SQLCipher。Keystore 保护本机密钥。以流式加密写入一个大视频，使用 Media3 从加密源定位和播放 | 冷启动可读，拖动进度条可用，无整段明文副本或整文件入内存。验证原生库兼容 16 KB 页面 |
| 系统隐私 | 测试 Home、最近任务、锁屏、快速切换、旋转、系统选择器和生物认证弹窗 | 后台立即锁，回前台无正文闪现，最近任务无笔记内容，解锁时可主动截图。API 29～32 单独记录 |
| 最小迁移 | 两套独立数据库及不同本机密钥，构建含空文件夹、中文、标题、待办、表格和附件的样例包 | 两端解包后比对语义和附件字节。错误密码、损坏包、空间不足不改目标库。断开旧机后仍能恢复 |

依据 [InputConnection](https://developer.android.com/reference/android/view/inputmethod/InputConnection) 验证组合输入，依据 [IME Insets](https://developer.android.com/develop/ui/views/layout/sw-keyboard) 跟随软键盘。存储验证参照 [SQLCipher Android 集成](https://github.com/sqlcipher/sqlcipher-android) 和 [16 KB 页面兼容性](https://developer.android.com/guide/practices/page-sizes)。

## 4. P2 · 文档、数据库与保存

### 4.1 数据合同

使用稳定 UUID，时间统一保存 UTC 毫秒，展示时换为本地时间。数据库版本、正文结构版本和迁移包版本分别演进。可移植数据不引用 SQLite 行号、Android URI、旧设备路径、HTML、Span 对象或本机密钥。

| 对象 | 核心数据 | 约束 |
| --- | --- | --- |
| Folder | id、parentId、name、createdAt、updatedAt、deletedAt | 根目录使用固定语义；同一有效父目录下名称唯一，禁止环路 |
| Note | id、folderId、title、documentVersion、document、revision、pinned、createdAt、updatedAt、deletedAt | 标题允许为空，显示名不回填。revision 只用于本地并发控制 |
| Document | 有序 blocks，每块有稳定 blockId | 文字段落、媒体、表格按编辑顺序保存 |
| TextBlock | 段落类型、runs、待办完成状态 | 段落类型为普通、H1～H3、圆点或待办。run 含文字、字号、粗斜体。标题只保留预设级别和内容 |
| TableBlock | 行列顺序、单元格文本及支持的文字样式 | 保留空单元格，行列编辑可撤销，不嵌套表格 |
| Attachment 与引用 | attachmentId、媒体类型、原名、MIME、字节数、摘要、宽高或时长、内部存储标识 | 文档块引用 ID，原件独立存放。引用表与正文同步提交，摘要按原始字节计算 |
| ImportRecord | 来源标识、导入版本摘要、目标标识、导入时目标摘要 | 识别已保留的冲突副本，避免再次导入同一版本产生新副本 |

- [ ] 实现文档校验与标准化，合并相邻同样式文本，保留空行、空标题、空文件夹和重复附件的位置。未知文档版本停止并明确报告。
- [ ] 实现 Room 实体、DAO、索引和事务。目录移动校验目标与后代关系。删除目录时整棵子树对外不可见，原先已单独删除的子项不随父目录恢复。最近删除按 30 天到期，在启动和进入回收站时清理过期项。
- [ ] 在加密库内维护可重建的标题、纯文字和摘要投影。先做目录范围内的参数化子串检索，验证中文、英文大小写、换行、表格和特殊字符。查询在后台执行，输入变化时取消旧查询。只在实测需要时增加索引方案。
- [ ] 单篇笔记用有序写入队列。每次编辑递增 revision，短暂停顿合并写入，持续输入也定期提交。返回、移动、导出和进入后台时主动提交最新版本。旧异步写入不得覆盖新内容。锁屏遮挡不能等待数据库写完。
- [ ] 保存失败保留草稿并提示重试。异常终止后恢复最后成功提交的版本。首次提交后才让新笔记参与列表计数。只改选区不触发保存。数据库升级必须提供显式迁移与旧样本测试，禁止升级失败后删库重建。

### 4.2 本机加密与文件一致性

- [ ] 数据库使用随机密钥。由 [Android Keystore](https://developer.android.com/privacy-and-security/keystore) 中的设备密钥保护数据库密钥和附件密钥集。附件与缩略图使用成熟库的[流式认证加密](https://developers.google.com/tink/streaming-aead)。密钥、正文、文件名和密码不写入日志、崩溃报告或普通偏好文件。
- [ ] 应用锁控制界面访问，静态加密独立启用。生物特征变化和锁屏凭据变化需实测。密钥不可用时停止打开旧数据，说明原因及从独立完整包恢复的路径，不自动重置或覆盖数据库。
- [ ] 新文件用随机内部名在私有暂存区写完、校验、落盘，再移入正式目录并提交数据库引用。数据库与文件系统不能共用一个事务。记录待提交文件，重启按操作记录核对，清除未被引用的残留，已提交记录不可指向不存在的文件。
- [ ] 回收站、编辑撤销栈和正在导出的快照均持有附件引用。彻底删除或过期后仅在无引用时回收原件。对写入、移动、数据库提交和清理各阶段注入失败，验证重启后数据仍一致。

## 5. P3 · 首页与目录管理

- [ ] 还原设计稿的层级、卡片、黄色强调色、自适应应用图标及空状态。显示直属笔记数和递归文件夹计数。视图、排序和主题选择存为非敏感配置。
- [ ] 实现目录路径、逐级返回、全局及子树搜索、结果路径与高亮、置顶、时间升降序和滚动位置恢复。
- [ ] 实现点击、长按、滚动和拖放的互斥判定。多选支持全选、取消、拖入文件夹和按路径移动。选中父子条目时折叠为最上层，不重复执行。提交前再核验目标仍存在、无重名和循环。
- [ ] 实现删除确认、最近删除、恢复与彻底删除。测试原父目录已移除、同名恢复、删除嵌套目录、无效拖放和到期边界。移动或恢复遇到同名文件夹时提示处理，不能静默合并。
- [ ] 对照 A1、A2 录制或截图，至少包含长中文标题、深路径、空结果、宫格、明暗主题及多选状态。

## 6. P4 · 原生编辑器

### 6.1 编辑内核

- [ ] 独立标题栏与正文分开。正文用单一可选文本区域承载跨段落选区，块 ID 和块内偏移映射到 Android UTF-16 位置。段落级样式、字符级样式、列表标记分开渲染。编辑过程增量更新，避免每次输入都整篇 setText。
- [ ] 文档模型保存语义。EditText 的 Editable 负责当前输入与组合区，组合尚未结束时不重建正文或移除系统 composing spans。提交后归并编辑记录。保留方向选区，处理粘贴、删除、换行、移动光标、撤销与重做。
- [ ] 媒体和表格使用稳定占位块，正文选区不会切断一个附件。表格在占位位置布置原生单元格编辑层，进入时单独管理焦点和选区，离开时提交。插入、增删行列、删表和单元格编辑进入同一撤销历史。
- [ ] 光标状态由当前输入位置和待输入属性计算。选区按覆盖的段落与文字区间归纳，对粗体、斜体、字号、圆点、待办分别求一致值。字号不设激活底纹。按钮、快捷键和输入法操作共用一套命令。

### 6.2 操作规则与界面

| 命令 | 执行范围 | 必测边界 |
| --- | --- | --- |
| 应用 H1～H3 | 覆盖到的文字段落整体 | 清除列表和自定义格式，固定 26、22、19 sp。标题末尾回车与「非标题」回到普通正文 |
| 字号、I、B | 选中正文字符或下一次输入 | 纯标题禁用，混选排除标题。字号 12～32 sp，步长 1，拖动只产生一次撤销记录 |
| 圆点与待办 | 覆盖到的正文段落 | 单级互斥，连续回车、空项退出、项首退格、批量取消及切换类型。勾选不移动段落 |
| 标题混选 | 只选不同级标题时五键仍禁用，含正文时按正文匹配 | H2 和两段不同字号的加粗正文混选，B 高亮，字号显示 16，调整后 H2 保持原样 |
| 插入与返回 | 保存选区锚点和当前文档版本 | 打开菜单、键盘升降、切换应用、取消选择后定位正确，不用过期位置改写另一篇笔记 |

- [ ] 按原型顺序实现悬浮栏、标题菜单、滑条、插入菜单及收起球。监听 IME 和系统导航区 Insets，避免重复加底部间距。屏幕变窄或字号变大时确保控件可达、文字不重叠。
- [ ] 编辑页提供修改时间、字数、撤销重做可用状态、更多菜单和保存失败反馈。用真实中文输入法验证选词、长按选字、跨段拖动手柄、物理键盘和中英文混输。通过 A3、A4 和表格用例后再接媒体。

## 7. P5 · 私有媒体

- [ ] 图片和视频经 [Android Photo Picker](https://developer.android.com/training/data-storage/shared/photopicker) 选取，使用 AndroidX 合约覆盖无系统照片选择器的设备。音频经系统文档选择器选取。读取授权 URI 后复制并校验原始字节，不长期依赖外部 URI。不申请全盘文件权限。
- [ ] 通过 CameraX 拍照及录像，采用[文件输出](https://developer.android.com/media/camera/camerax/video-capture)，录音用 MediaRecorder。只在采集时请求 CAMERA 和所需的 RECORD_AUDIO。临时采集文件放内部私有目录，结束后立即加密入库并清理。取消、拒绝、空间不足、进程中断有对应清理路径。
- [ ] 图片按显示尺寸解码，原件不压缩。视频显示封面与时长，音频显示进度。通过 [Media3 自定义 DataSource](https://developer.android.com/media/media3/exoplayer/customization) 读取已加密媒体，支持暂停、定位和释放。锁屏时停止播放、遮挡预览。不可解码时保留原件并报告格式问题。
- [ ] 分别测试相册选取、现场拍摄、录音和迁移导入。比较前后公共媒体库，核对删除原件、撤销权限、重启及新机恢复后的可用性。确认临时文件、缩略图和播放器缓存无公开副本。

## 8. P6 · 应用锁与系统隐私

- [ ] 用 AndroidX BiometricPrompt 接入系统指纹和锁屏凭据。先检查可用认证方式，再验证并保存开关。API 30 及以上按系统支持组合设置。API 29 不直接使用不支持的强生物识别与设备凭据组合，分别验证指纹及系统凭据入口。参照 [Android 生物认证限制](https://developer.android.com/identity/sign-in/biometric-auth)。
- [ ] 统一管理「未启用、已锁定、验证中、已解锁」状态。启用后进程冷启动默认锁定，不能从持久化状态直接恢复已解锁。验证失败或取消不显示笔记。认证结果只对当前有效请求生效。
- [ ] 最外层窗口在失去前台时及时遮挡敏感内容，Activity 真正退后台、设备锁屏时立即失效当前会话。区分配置重建、输入法、系统验证弹窗和外部 Activity。不要只依赖带延迟的 [ProcessLifecycleOwner](https://developer.android.com/reference/androidx/lifecycle/ProcessLifecycleOwner)。返回时先完成认证再处理暂存的文件结果，不能重复插入或重复弹验证。
- [ ] API 33 及以上在首次显示内容前调用 [setRecentsScreenshotEnabled(false)](https://developer.android.com/reference/android/app/Activity#setRecentsScreenshotEnabled(boolean))，提供不含笔记信息的窗口背景。API 29～32 验证转后台前遮挡与任务快照时序。不能长期启用 [FLAG_SECURE](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#FLAG_SECURE)，它也会妨碍主动截图。对无法同时满足两项目标的 ROM 记录机型、路径和结果，不宣称已支持。
- [ ] 按 [Android 备份规则](https://developer.android.com/identity/data/autobackup) 配置 allowBackup、旧版 fullBackupContent 和新版 dataExtractionRules，分别排除云备份与设备迁移中的私有数据、密钥材料和缓存。部分厂商对设备迁移的行为不同，不能仅依靠 allowBackup。手动完整包应可独立恢复。
- [ ] 检查后台快照、系统状态恢复 Bundle、日志、调试输出、分享授权和最近任务。禁止向这些位置写入可还原的笔记正文、备份密码或私有文件路径。使用合成隐私标记实测，不能用真实笔记做测试样本。

## 9. P7 · 迁移与分享

### 9.1 固定 v1 文件格式

- [ ] 在实现导出前编写 `docs/mynote-format-v1.md` 和可公开的测试样本。记录版本、UTF-8 编码、时间单位、ID、空值、块顺序、媒体校验、兼容规则和示例。约束逻辑模型与正式版保持一致，数据库 schema 变化不应直接改变文件格式。
- [ ] 未加密 `.mynote` 使用标准 ZIP。写入和读取支持流式处理、大文件及 ZIP64。建议的包内布局如下。

```text
manifest.json             格式版本、导出范围、条目数、文件长度和 SHA-256
folders.json              目录 ID、父 ID、名称和时间，含空目录
notes/<note-id>.json       笔记元数据、文档版本、有序块及附件 ID
attachments/index.json    媒体 ID、类型、原名、长度和摘要
attachments/<media-id>    未重编码的原始媒体字节
```

- [ ] 整包保留完整树。局部导出只含选中子树与其必要路径信息，不带同级其他笔记。包内文件名使用受控 ID，不能直接把用户标题当解包路径。附件按 ID 去重，多次插入仍保留多处引用。普通包摘要用于发现损坏，不当作身份认证。
- [ ] 可选密码加密保护整个 ZIP，包括标题、文件名和目录。选择维护中的密码派生库及 Tink Streaming AEAD 等已验证实现。独立密码与随机盐经标准口令派生函数得到包密钥保护材料，与本机 Keystore 无关。格式文档写明算法、参数上限、密钥封装、版本和认证范围，提供跨设备测试向量。P1 在低端目标机验证资源消耗后确定参数，不手写加密算法。
- [ ] 加密路径流式写出，不留未加密整包。密码二次确认，不记录、不随包保存。错误密码或认证失败时停止导入，不尝试按明文读取。更高且不支持的版本明确提示升级，不丢弃未知块继续导入。

### 9.2 导出、保存与立即分享

1. 提交当前笔记，按范围解析目录、去重及排除回收站。冻结文档版本和附件引用，生成数量预览。大文件读取期间不长期持有数据库写事务。
2. 用户选择完整包或 Markdown ZIP。检查临时空间、显示进度并支持取消。在应用私有导出目录写入临时文件，关闭并校验成功后才展示完成页。中断时回收临时资源。
3. Markdown 目录沿用原层级，处理空标题、重名、路径保留字符和中文。标题、粗斜体、单级列表、待办和基础表格按语义输出。图片用相对路径，音视频用可打开的相对链接。保留原始附件字节，导出前明确样式损失和明文风险。
4. 保存使用 [Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files) 的 ACTION_CREATE_DOCUMENT。完成页区分「包已生成」与「已写入目标」。目标拒绝写入或空间不足时提示失败，保留本次重试入口，明确未写完的外部文件状态。
5. 立即分享使用限定导出目录的 [FileProvider](https://developer.android.com/training/secure-file-sharing)、临时只读 URI、[ACTION_SEND 与系统选择器](https://developer.android.com/develop/ui/compose/sharing/send)。不暴露附件目录和数据库。明确临时文件的有效期，在授权结束或到期后清理，避免一跳转就删除正在读取的文件。验证微信、QQ、蓝牙等设备实际可见目标，记录不接受扩展名或大小的情况。

### 9.3 导入与一致性

- [ ] 通过 ACTION_OPEN_DOCUMENT 读取用户指定的完整包，核对实际内容及版本。对加密包先验证口令和完整性。检查条目数量、单项与累计展开大小、路径、重复 ID、父子环、缺失引用、摘要和空间。拒绝绝对路径、越界路径和无效条目，不信任外部文件名。
- [ ] 生成只读导入计划。对比稳定 ID、正文语义、附件摘要、目录及置顶状态，忽略本机派生缓存和纯技术字段。显示新增、跳过、冲突明细。「保留两个版本」默认开启，关闭时只保留本机版本。不同 ID 的同名文件夹不能误合并。
- [ ] 为冲突副本建立旧 ID 至新 ID 映射，一并重写子目录、笔记与附件引用。记录已导入版本，重复导入同一冲突版本时跳过已存在的相同副本。用户确认后重新核对本机 revision，若预览期间数据改变则重新预览。
- [ ] 暂存附件时改用新机本地密钥加密并校验原始字节。按 P2 的一致性规则，先准备文件，再在单个数据库事务内写入目录、笔记、引用和导入记录。提交前取消或失败不改变可见笔记。提交后按实际结果统计，不重复执行。
- [ ] 记录四个中断点的恢复结果：解密中、文件落盘后、数据库提交前、提交后清理前。每次恢复都检查原库、孤立附件、重复条目和后续重试。删除旧机测试数据前必须在无旧机访问条件下验证新机。

## 10. P8 · 回归、签名与交付

### 10.1 验收矩阵

| 编号 | 数据与操作 | 判定与证据 |
| --- | --- | --- |
| A1 | 飞行模式首次启动；深路径、长标题、置顶、搜索、排序、宫格和主题切换 | 空状态正确，根与子目录计数不混淆，中文命中位置及路径可核对。留明暗截图 |
| A2 | 多选父子项，拖动至合法与非法目录，删除后恢复，模拟保留期到期 | 不成环、不重复、不误删，恢复和附件引用数正确。保留树结构测试结果 |
| A3 | 两种中文输入法、候选词、emoji、长按选字、撤销重做、进程中断、模拟写入失败 | 最后提交的草稿可重开，整篇无重复输入，失败不谎报保存，空标题持续为空 |
| A4 | 三级标题及混选矩阵、字号最小和最大值、列表批处理、外接键盘、IME 升降和悬浮球 | 核对工具栏状态、文档前后差异和撤销粒度。保留原型与真机对照片 |
| A5 | 现场采集和本地选取三类媒体，删除相册原件，插入并修改表格后重启 | 原件摘要一致，视频和音频可定位，公共媒体库无新增，表格空格与行列顺序一致 |
| A6 | 不同品牌甲机导出，乙机离线恢复并编辑，再导回甲机。测空包、局部包、整包、加密、错密、损坏、重复和冲突 | 初次恢复逐项比较 ID、层级、空标题、时间、置顶、块顺序、格式、勾选、表格和附件摘要。重复导入新增数为零，失败不改变既有数据 |
| A7 | 在独立目录打开 Markdown ZIP；单篇、多选、全量分别保存、取消和分享 | 离开 myNote 后相对链接可用，导出范围无额外笔记，接收方只能读指定导出包。记录实际接收结果 |
| A8 | 验证权限、匿名日志、冷启动、立即切回、外部文件选择器、锁屏、指纹失败、凭据验证、截屏及最近任务 | 无 INTERNET 权限，无未授权文件读取；最近任务与锁定帧不露内容，主动截图可用，回前台操作只恢复一次 |

### 10.2 设备、规模与构建

- [ ] 至少两台不同厂商品牌的 Android 真机进行 A5～A8。覆盖一个无 Google 服务的环境、API 29、30～32、33 及以上、当前目标 API、16 KB 页面环境。可用模拟器补版本覆盖，真指纹、厂商任务快照、系统相册和分享仍按真机分别记录。
- [ ] 覆盖 320、360、约 400 dp 宽屏，系统默认与放大字号、横竖屏、手势和三键导航。测试输入法候选栏、长按选择手柄、TalkBack 标签、禁用状态与长按操作的菜单等价入口。
- [ ] 工程压测样本建议包含 1 万篇短笔记、单篇 10 万字、多层目录、重复附件、单个大视频和总量超过 4 GiB 的包。使用合成数据，记录设备、时间、内存峰值、剩余空间与失败原因。导入导出不随完整包大小线性占用内存，编辑、搜索和滚动不阻塞主线程。
- [ ] 建立 JVM 模型单测、Room 迁移测试、仪器化 UI 测试和完整包固定样本。复用 P0 生成的 Wrapper，执行以下命令并记录版本及结果。

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
./gradlew :app:connectedDebugAndroidTest
./gradlew --offline :app:assembleDebug
./gradlew :app:assembleRelease
```

- [ ] 测试正式签名构建，检查合并权限、混淆后序列化、数据库迁移和 APK 签名。版本号递增，签名证书和 applicationId 保持可升级。用前一测试版本写入样本后覆盖安装，验证数据库、附件、密钥与历史完整包仍可用。禁止用卸载重装替代升级测试。
- [ ] 按 [Android 应用签名说明](https://developer.android.com/studio/publish/app-signing) 管理长期签名密钥。密钥归项目所有者保管，密码和私钥不提交源码或放入 APK。发布前落实独立安全保管，记录证书指纹、APK SHA-256 和版本号。

### 10.3 交付清单

- [ ] 完整 Android 源码、Gradle Wrapper、依赖版本与许可证清单、可复现构建说明。
- [ ] 可直接安装的签名 APK、校验值、支持版本范围和升级说明。首版不包含应用商店发布。
- [ ] 版本化迁移格式说明、合成测试包、跨品牌验收记录及限制清单。记录机型、系统版本、输入法、执行日期、结果和证据位置。
- [ ] 简短换机说明，包括旧机导出、新机导入、恢复核对、密码保管和卸载风险。更新本文阶段状态并同步设计变更。

**发布条件**　A1～A8 全部有对应证据。数据丢失、迁移后附件不可读、隐私内容泄露、未授权覆盖或签名无法升级均阻止正式交付。缺少对应设备或未验证的行为标记为「未验证」，不得写成已支持。
