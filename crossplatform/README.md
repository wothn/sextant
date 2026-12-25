# 六分仪的 Native Shell 界面

Android 主应用与独立运行的 NSH 应用共享 `src/LedgerScreen.tsx`。概览、收支日历、记账、筛选、周月年分析、预算、周期支出、分类、支付来源、商户规则、外观和备份使用同一套页面。浅色与深色都采用黑白主色，玻璃材质集中在导航和操作区。系统减少动态效果时，导航、选中项和按压反馈一起简化。

## 在 Android 手机上使用

从仓库根目录构建主应用。需要 JDK 21 和 Android SDK 37.2。

```powershell
.\gradlew.bat :android:app:testDebugUnitTest :android:app:assembleDebug
```

调试包路径为 `android/app/build/outputs/apk/debug/app-debug.apk`。它与正式版独立安装。正式版包名仍为 `com.sextant.app`，账本仍为原来的 Room 数据库。已有用户在签名相同的正式版上覆盖升级即可。调试版可以通过设置里的备份与恢复手动导入账本。

`android/app/nsh.gradle.kts` 固定 NSH 0.10.1。首次构建下载并校验对应平台的命令行工具和 Android AAR，缓存到 `.gradle/nsh/0.10.1/`。可设置 `NSH_CLI` 指向本地同版本的可执行文件。Android 构建不需要编译 Rust 扩展。

`testDebugUnitTest` 同时运行 Android 测试、迁移前行为对照测试和 `testNshHost`。后者会对内嵌项目做类型检查，使用 `Android.test.tsx` 模拟宿主事件。旧界面只在 `src/testReference` 参与历史测试，调试包和正式包都以 NSH 渲染。

## 界面与数据

- `Android.tsx` 由 `MainActivity` 内的 `NshView` 加载。`embedded/nsh.json` 只声明状态栏和 `ledger`、`system`、`agent` 三组宿主调用。界面从 APK 内加载本地字节码。
- `android/app/src/main/java/com/sextant/app/nsh/` 连接 Room、系统选取文件、自动记账、通知、小组件跳转、版本更新和在线助手。模型密钥由 Android 保管，读取偏好只返回是否已经配置。
- `src/ledger.ts` 处理导航、未保存提示、异步保存、撤销和刷新。`src/domain.ts`、`src/dates.ts`、`src/insights.ts` 负责整数分、当地日期和统计口径。转账单独展示。本月预算覆盖持续预算，额度为零表示停用。
- `src/Home.tsx` 按本地日界汇总今日支出，预算始终采用整月支出。`src/Dock.tsx` 把拖动距离绑定到 NSH 原生动画，按住只预览，松手才切页。普通点按和辅助功能共用切页逻辑。
- `App.tsx` 与 `standalone.ts` 用于独立运行。`ext/sextant-native` 在本机应用目录维护 `ledger.sqlite`，保留旧版独立应用的流水和预算。独立包 `com.sextant.next` 与 Android 主应用没有自动同步。它支持本机一句话草稿与查询，支付监听、桌面小组件和在线助手依赖 Android 主应用的系统服务。

## 数据交换

当前导出格式是 `sextant-backup` 第 5 版，数据库版本为 16。`tests/fixtures/sextant-v5.json` 供两端做往返测试。恢复先给出预览，确认后才在事务中替换账本。备份文件为明文，不含模型密钥、聊天记录和自动记账配置。

Android 主应用可恢复旧版备份，恢复会重置自动记账配置和诊断记录。独立端可读取数据库版本 15 和 16 的备份。更早的备份需先用 Android 主应用恢复并重新导出。桌面独立端的文件写入限于用户目录的 `Downloads` 文件夹，单次最多 8 MB。

独立移动端可以手动复制备份。Android 主应用「设置 → 备份与恢复 → 预览剪贴板备份」会在点按时读取一条纯文本，和文件恢复共用校验与覆盖确认。NSH 只收到摘要，确认时使用已预览的文档。请留意系统剪贴板大小限制和跨设备同步，完成后及时清空。

## 开发与运行独立版

在本目录运行。需要 NSH CLI 0.10.1、Rust 2024 工具链和 C 编译器。Android 还需要 JDK、SDK、NDK 和对应的 Rust 目标。

```sh
cargo test --locked --manifest-path ext/sextant-native/Cargo.toml
nsh check
nsh test
nsh run
nsh package --target android --abi arm64-v8a
```

首次构建会生成 `.nsh/` 下的工程和类型声明。Rust 单测会在临时目录创建独立数据库，覆盖重新打开账本、跨月预算和事务回滚。NSH 无界面运行器没有应用数据目录，`tests/Memory.tsx` 为每次测试单独创建内存 SQLite 连接。生产入口只使用磁盘，不在打开文件失败时回退到内存。

从 Windows 交叉编译 Android 时，QuickJS 的绑定生成需要 64 位 `libclang.dll`。如果系统路径中没有该库，可在当前 PowerShell 会话设置 `LIBCLANG_PATH` 指向它所在的目录。设置 `ANDROID_NDK_HOME` 指向已安装的 NDK，若缺少目标头文件可使用以下参数。

```powershell
$llvm = "$env:ANDROID_NDK_HOME/toolchains/llvm/prebuilt/windows-x86_64"
$resource = & "$llvm/bin/clang.exe" -print-resource-dir
$env:BINDGEN_EXTRA_CLANG_ARGS_aarch64_linux_android = "--target=aarch64-linux-android26 --sysroot=$llvm/sysroot -resource-dir=$resource"
```

`nsh package --target android` 生成独立版。需要 Android 系统服务时，请使用本文开头的 Gradle 命令构建主应用。
