# 六分仪的 Native Shell 界面

Android 主应用与独立运行的 NSH 应用共享 `src/LedgerScreen.tsx`。概览、收支日历、记账、筛选、周月年分析、预算、周期支出、分类、支付来源、商户规则、外观和备份使用同一套页面。浅色与深色都采用黑白主色，玻璃材质集中在导航和操作区。系统减少动态效果时，导航、选中项和按压反馈一起简化。

## 在 Android 手机上使用

从仓库根目录构建主应用。需要 JDK 21、Android SDK 37.2 和带 npm 的 Node.js 24。Gradle 会自动打包助手的 Pi 运行代码。

```powershell
.\gradlew.bat :android:app:testDebugUnitTest :android:app:assembleDebug
```

调试包路径为 `android/app/build/outputs/apk/debug/app-debug.apk`。调试版和热重载版支持 `arm64-v8a`、`armeabi-v7a` 和 `x86_64`，与正式版独立安装。正式版目前仅支持 `arm64-v8a`，包名仍为 `com.sextant.app`，账本仍为原来的 Room 数据库。符合架构要求的设备可以覆盖安装签名相同的新版。调试版可以通过设置里的备份与恢复手动导入账本。

`android/app/nsh.gradle.kts` 固定 NSH 0.12.0。首次构建下载并校验对应平台的命令行工具和 Android AAR，缓存到 `.gradle/nsh/0.12.0/`。可设置 `NSH_CLI` 指向本地同版本的可执行文件。Android 构建不需要编译 Rust 扩展。

`testDebugUnitTest` 运行 Android 单元测试和 `testNshHost`。后者对内嵌项目做类型检查，用 `Android.test.tsx` 测试实际界面与宿主事件，用 `Ledger.test.ts` 验证共享的日历和统计规则。这些测试不需要编译 Rust 扩展。

## Windows 离线检查

已有依赖缓存时，在仓库根目录用 PowerShell 运行。脚本只在执行期间调整环境变量，临时文件放在项目的 `.gradle/dev-tmp`。

| 命令 | 用途 |
| --- | --- |
| `.\scripts\dev.ps1 Doctor` | 查看工具路径、NSH 版本和临时目录 |
| `.\scripts\dev.ps1 Test` | Android 单测和宿主测试 |
| `.\scripts\dev.ps1 Android` | 同上，并构建 Debug APK |
| `.\scripts\dev.ps1 Live` | 构建 USB 真机使用的 Live APK |
| `.\scripts\dev.ps1 Standalone` | 独立版类型检查、Rust 和界面测试 |

首次构建或更新依赖后可用 `.\scripts\dev.ps1 Android -Online` 下载依赖。只开发独立版时，先运行 `.\gradlew.bat :android:app:prepareNshCli` 或设置 `NSH_CLI` 指向同版本的可执行文件，再用 `.\scripts\dev.ps1 Standalone -Online`。独立版另需 Rust 工具链和 C 编译器。

脚本默认给 Gradle、npm 和 NSH 的 Cargo 命令传递离线设置。Gradle 脚本下载的 NSH CLI、运行库以及 NSH 下载的 TypeScript 仍需提前缓存。`-Online` 不会改变沙箱权限。

离线运行 Android 单测时，脚本会把 `~/.m2/repository/org/robolectric/android-all-instrumented` 下已有的 SDK 文件路径写入临时索引，让 Robolectric 直接读取 JAR，避免在只读的 Maven 目录创建下载锁。如果提示缺少某个 SDK，可用 `Test -Online` 补齐缓存。仅出现 `analytics.settings` 写入警告时，以 Gradle 最终结果为准。

如果 Rust 安装在自定义位置，或沙箱内的 `LOCALAPPDATA` 随会话变化，可在本机创建 `scripts/dev.local.psd1`。这个文件由 Git 忽略。只填写需要的项，把尖括号占位符替换为本机实际值。已有环境变量优先，升级 NSH 后请核对对应的 TypeScript 版本。

```powershell
@{
    CargoHome = '<Cargo 主目录>'
    RustupHome = '<Rustup 主目录>'
    NshTsc = @{
        '<NSH 版本号>' = '<对应版本的 tsc.exe 绝对路径>'
    }
}
```

## 在 Android 主应用里热重载

`live` 是独立的开发包 `com.sextant.app.live`，使用真实的 Android 宿主和单独的 Room 账本。它只用于本地调试，请使用测试数据。日常使用的 `debug` 和 `release` 包从 APK 读取已打包的界面，不连接开发服务。

从仓库根目录运行。模拟器首次使用或改过 Kotlin、Android 资源、清单和依赖时，先构建开发包并装到目标模拟器。

```powershell
.\gradlew.bat :android:app:assembleLive -PnshEmulator=true
adb -s <模拟器序列号> install -r android/app/build/outputs/apk/live/app-live.apk
```

在 Android 16 的 x86_64 模拟器中，如果首次点按或拖动导航时闪退，且崩溃栈指向 `vulkan.ranchu.so` 的 `on_vkQueueSubmit`，可关闭该模拟器，用 `emulator -avd <模拟器名称> -feature -Vulkan -no-snapshot` 冷启动，再检查手势。该参数仅对这次模拟器启动生效，OpenGL ES 仍能显示玻璃折射。详见 [Android 模拟器排错指南](https://developer.android.com/studio/run/emulator-troubleshooting)。

USB 真机使用 `.\gradlew.bat :android:app:assembleLive` 构建，安装到指定测试设备，并在每次重新连接 USB 后执行 `adb -s <设备序列号> reverse tcp:18790 tcp:18790`。模拟器通过 `10.0.2.2` 访问电脑的回环地址，真机通过 USB 转发使用 `127.0.0.1`。开发包的地址在构建时固定。

使用 NSH CLI 0.12.0 在仓库根目录启动本机服务，然后打开「Sextant 开发版」。`embedded/Live.tsx` 加载同一份 `Android.tsx`，沿用 Android 宿主的能力声明。这个入口让开发服务只递归监听 `embedded`，并跟踪导入的共享源文件，无需构建或递归监听独立版的 Rust 产物。

```powershell
nsh dev crossplatform/embedded/Live.tsx --server-only --host 127.0.0.1 --port 18790 --auto-reload
```

保存 `crossplatform/src` 里的界面代码后，运行中的开发包自动重新加载。重载会重建界面，未保存的输入可能丢失。调试完成后关闭开发包，用 Ctrl+C 停止服务。USB 设备可以用 `adb -s <设备序列号> reverse --remove tcp:18790` 撤销本次转发。

## 界面与数据

- `Android.tsx` 由 `MainActivity` 内的 `NshView` 加载。`embedded/nsh.json` 只声明状态栏和 `ledger`、`system`、`agent` 三组宿主调用。
- `android/app/src/main/java/com/sextant/app/nsh/` 连接 Room、系统选取文件、自动记账、通知、小组件跳转、版本更新和在线助手。模型密钥由 Android 保管，读取偏好只返回是否已经配置。
- `AgentPresentation.kt` 按 `runId` 把执行过程挂在本轮最后一条可见消息上。生成时默认展开，完成后默认收起。当前页面按轮保留手动开合状态。只有展开时才向界面传递供应商返回的思考正文和工具摘要，省略协议记录、工具原始参数和结果。
- `AgentUpdates.kt` 与 `src/agentSession.ts` 同步聊天页。打开对话、加载更早的消息或开合思考时用 `state({ watch: true })` 读取一页快照。普通 `state` 查询不改变订阅。后续 `agentDelta` 带对话 ID 和递增序号，正文及思考优先追加，重试改写时替换。消息顺序变化、思考归属和预览清除在同一批次生效。界面忽略重复事件，在缺号、对话切换或目标消息缺失时重新读取快照。返回前台时若仍显示任务进行中，也会重新同步。
- `src/Agent.tsx` 用 NSH `List` 按消息 ID 复用视口附近的行。正文预览独立于列表，生成中启用 `TextView` 的流式 Markdown 模式。欢迎页从顶部开始，键盘变化时不自动滚到底部。对话默认定位到最新消息，用户上滑暂停跟随，加载旧消息时按消息 ID 和偏移量恢复位置。列表按顶栏高度和输入栏实测高度留白，宿主报错时避开重试栏。
- `src/AgentMessage.tsx` 按贴纸名和附件 ID 复用缩略图。引用和追问分别显示，保存草稿及提交时沿用原有的分行引用格式，历史消息也按同一规则还原。
- `src/LedgerScreen.tsx` 把主页面标题放在滚动内容内。概览只固定日历和助手，月份箭头按实测间距在靠近悬浮按钮时淡出。二级页与助手的标题随原生滚动偏移淡出，只有返回和操作按钮常驻。正文可在按钮之间滚动和点按，顶部仅保留短渐隐。出现重试提示时取消重叠，保留提示的点击区。
- `src/ui.tsx` 的 `controlGlass` 统一导航底座和悬浮按钮的材质。`GlassButtonGroup` 让相邻图标共用一层 NSH 玻璃，每个按钮保留独立的 44×44 点击区和读屏名称。Android 13 及以上使用 `regular`，旧版 Android 使用模糊和不透明度更高的底色。
- `src/ledger.ts` 处理导航、未保存提示、异步保存、撤销和刷新。`src/domain.ts`、`src/dates.ts`、`src/insights.ts` 负责整数分、当地日期和统计口径。转账单独展示。本月预算覆盖持续预算，额度为零表示停用。
- `src/Home.tsx` 按本地日界汇总今日支出，预算始终采用整月支出。
- `src/OverviewAmount.tsx` 让概览金额中变化的数位错开滚动。原生文本负责金额排版和读屏，动画画布只绘制前后两个金额的字符。中途切回会反向播放，系统开启减少动态效果时直接显示目标金额。
- `src/EntrySheet.tsx` 和 `src/EntryKeypad.tsx` 处理新增流水的底部面板与数字键盘。每次打开都用新的路由创建表单，避免收起动画期间再次打开时带入旧内容。面板与 `src/EntryEditor.tsx` 的全屏编辑共用 `createEntryForm` 校验和保存，只有编辑已有流水时才注册未保存提醒。
- 支付来源和日期面板的标题随正文滚动，返回键悬浮在左上角。日历切月按钮成组放在右侧，避免与返回键重叠。分类面板将返回、搜索和清除分类合为一行，大类、子类和搜索结果各自从这行控件后方滚过。横屏键盘过高时收起拖动条，优先显示搜索和首个结果。
- `src/EntryCategories.tsx` 供新增、编辑和筛选流水共用，按最近 60 笔的使用频次排列大类。编辑时点「分类」或「全部」打开同一个分类面板，选中后回到原表单，点「保存」才更新流水。筛选页选择「全部」时同时显示支出和收入分类，点「全部分类」只清除分类条件。大类与子类各自横向滚动，点按才变更选择。右侧「全部」固定在滚动范围外，完整目录沿用账本顺序，搜索结果按父级分组。新增时优先使用周期计划指定的来源，再依次查找已启用的微信、微信支付、上次使用的来源。编辑时保留原来源，包括未设置的情况。
- `src/Dock.tsx` 用 NSH 原生动画驱动滑块。点按立即切页，玻璃按距离滑动 300 至 426 毫秒。按下当前页签立即浮起。拖动时滑块与图标高亮共用原生位移，轮廓随速度拉伸，两端带阻尼。手指远离导航条时撤回预览，移回后继续，松手时才切页。加号仅响应点按，拖动经过时两侧分别归入「分析」和「计划」，停在正中时取起拖一侧的相邻页。横屏侧栏沿竖向使用同样的规则。
- `src/dockLens.ts` 用同一轮廓绘制底色、阴影、高光和折射。滑块中心保留图文原始比例，只有靠近边缘的内容随滑块拉伸，文字和加号的形变较小。静止和点按共用同一层，点按时只采样导航图文，拖动时额外采样背后的画面。底栏宽度变化或切换侧栏时重建图层，避免 Android 复用空白纹理。关闭动画或设备不支持着色器时使用普通选中框，仍可点按和拖动。
- `App.tsx` 与 `standalone.ts` 用于独立运行。`ext/sextant-native` 在本机应用目录维护 `ledger.sqlite`，保留旧版独立应用的流水和预算。独立包 `com.sextant.next` 与 Android 主应用没有自动同步。它支持本机一句话草稿与查询，支付监听、桌面小组件和在线助手依赖 Android 主应用的系统服务。

## 数据交换

当前导出格式是 `sextant-backup` 第 5 版，数据库版本为 16。`tests/fixtures/sextant-v5.json` 供两端做往返测试。恢复先给出预览，确认后才在事务中替换账本。备份文件为明文，不含模型密钥、聊天记录和自动记账配置。

Android 主应用可恢复旧版备份，恢复会重置自动记账配置和诊断记录。独立端可读取数据库版本 15 和 16 的备份。更早的备份需先用 Android 主应用恢复并重新导出。桌面独立端默认在 `Downloads` 文件夹打开保存窗口。`FileDialog.saveFile` 只授权写入用户选择的文件，单次最多 8 MB。

独立移动端可以手动复制备份。Android 主应用「设置 → 备份与恢复 → 预览剪贴板备份」会在点按时读取一条纯文本，和文件恢复共用校验与覆盖确认。NSH 只收到摘要，确认时使用已预览的文档。请留意系统剪贴板大小限制和跨设备同步，完成后及时清空。

## 开发与运行独立版

在本目录运行。需要 NSH CLI 0.12.0、Rust 2024 工具链和 C 编译器。Android 还需要 JDK、SDK、NDK 和对应的 Rust 目标。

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
