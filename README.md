# myNote

仅面向 Android 的极简离线笔记应用，核心目标是解决不同品牌 Android 手机之间的无损笔记迁移问题。

- **完全离线**：不申请 `INTERNET` 或 `ACCESS_NETWORK_STATE` 权限，不依赖账号、云同步或 Google Play 服务。
- **原生实现**：Kotlin + Jetpack Compose + 原生 `EditText` 富文本编辑内核（零 WebView）。
- **本地加密**：SQLCipher 数据库 + Tink `AesGcmHkdfStreaming` 流式附件加密 + Android Keystore 密钥保护 + 可选 `BiometricPrompt` 应用锁。
- **完整迁移**：自包含 `.mynote` v1 迁移包（可选独立口令加密）、Markdown + 附件 ZIP 导出、SAF 保存与 `FileProvider` 系统分享。

## 当前状态（一阶段完成）

- **版本**：`1.0.3`（`versionCode = 5`），正式包 `app.mynote`，调试包 `app.mynote.debug`。
- **兼容范围**：`minSdk = 29`（Android 10），`compileSdk = targetSdk = 36`（Android 16）。
- **已验证**：离线调试与发布构建、17/17 单元测试、Lint 0 错误、无联网权限审计、16 KB 页面对齐、模拟器（API 36）核心流程冷启动与交互验证，以及真机反馈迭代（1.0.1～1.0.3）。
- **待真机补测**：跨品牌双机 `.mynote` 往返、微信/QQ/蓝牙分享接收、无 GMS 环境、API 29～32 最近任务预览与主动截屏兼容、真实指纹与大规模压测。详见 [一阶段实现计划](./docs/archive/phase-1/plan.md)。

## 目录结构

```text
.
├── app/                          # Android 应用源码、资源与单元测试
│   └── src/
│       ├── main/java/app/mynote/
│       │   ├── app/              # Application 与单 Activity 入口
│       │   ├── data/             # SQLCipher 数据库、仓储与偏好设置
│       │   ├── document/         # 纯 Kotlin 文档模型、命令、撤销重做与 JSON 编解码
│       │   ├── editor/           # 原生 EditText 与 Span 桥接
│       │   ├── media/            # 加密私有附件存储与 Media3 DataSource
│       │   ├── security/         # Keystore、流式加密与 BiometricPrompt 应用锁
│       │   ├── transfer/         # .mynote v1 与 Markdown ZIP 导入导出
│       │   └── ui/               # Compose 页面、主题、图标与弹窗
│       └── test/                 # JVM 单元测试（17 用例）
├── docs/
│   ├── design.md                 # 产品设计与交互规范
│   ├── mynote-format-v1.md       # .mynote v1 迁移包格式规范
│   └── archive/
│       └── phase-1/              # 一阶段过程文件归档（计划、交接、HTML 原型）
├── gradle/                       # Version Catalog 与 Gradle Wrapper
├── build.gradle.kts
├── settings.gradle.kts
└── gradlew / gradlew.bat
```

## 文档入口

- [产品设计与交互规范](./docs/design.md)
- [.mynote v1 迁移包格式规范](./docs/mynote-format-v1.md)
- [一阶段过程文件归档](./docs/archive/phase-1/README.md)

## 构建与测试

依赖基线：JDK 17、Gradle 9.5.0、AGP 9.3.1、Kotlin / Compose 2.4.20、Compose BOM 2026.03.00。

若本机使用项目独立的 `.tooling/` 工具链，请先加载环境变量：

```sh
source .tooling/env.sh
```

执行单元测试、Lint 检查与构建：

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
./gradlew :app:assembleRelease
```

（依赖已缓存时可附加 `--offline` 参数。）

### 正式签名说明

发布签名密钥和口令**不随仓库提交**。`app/build.gradle.kts` 会优先读取以下环境变量，其次读取被 `.gitignore` 忽略的 `.tooling/signing/keystore.properties`：

- `MYNOTE_KEYSTORE_PATH`
- `MYNOTE_KEYSTORE_PASSWORD`
- `MYNOTE_KEY_ALIAS`
- `MYNOTE_KEY_PASSWORD`

未配置签名材料时仍可正常编译调试包或未签名发布包。
