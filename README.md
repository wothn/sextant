<p align="center">
  <img src="assets/branding/sextant-logo.png" width="96" alt="Sextant logo">
</p>

<h1 align="center">Sextant</h1>

<p align="center">记录日常收支，和 AI 一起看懂账本。</p>

<p align="center">
  <a href="https://github.com/wothn/sextant/releases/latest">下载 APK</a> ·
  <a href="https://github.com/wothn/sextant/issues">反馈问题</a> ·
  <a href="LICENSE">MIT</a>
</p>

Sextant 是一款本地优先的记账应用。界面由 Native Shell（NSH）渲染，采用黑白主题和半透明玻璃导航。你可以在设置里选择浅色、深色或跟随系统。

## 功能

- **日常账本**支持记录收支与转账，按分类、支付来源、金额和日期筛选。可以在日历上补记，也可以从周、月、年统计查看对应流水。
- **概览**优先显示今日支出，下方列出整月收支、结余和预算。切换到其他月份时显示当月支出。账本会自动更新，也可以下拉刷新。
- **快速切页**支持点按标签，或按住下方导航拖动玻璃滑块，松手后打开选中的页面。横屏时沿左侧导航上下拖动。
- **自动记账**：识别支付通知和支付页面，结合商户规则减少手动录入。
- **AI 助手**：用文字、账单图片或文件分析消费。默认模型可按需联网搜索和阅读链接，回复可朗读。账本变更由你确认后执行。
- **预算与计划**：设置分类预算，管理房租、订阅等周期支出。
- **桌面小组件**：查看近期账目、预算和待办支出，快速添加记录。
- **备份与恢复**：导出账本，保留自己的数据副本。

## 下载

在 [Releases](https://github.com/wothn/sextant/releases/latest) 下载 APK，支持 Android 8.0 及以上版本。

## 数据与 AI

账本保存在本机。输入「午餐 26.5」即可在本机生成草稿，核对后保存。备份文件为明文，建议妥善保管。

从独立手机版 Sextant Next 迁移时，先在主应用「设置 → 备份与恢复」导出原账本，再到新版 Next 的同一页面点「复制备份到剪贴板」。回到主应用点「预览剪贴板备份」，核对日期和记录数后再决定是否覆盖。恢复会替换当前账本并重置自动记账设置。剪贴板可能跨设备同步，请在操作后及时清空。

在线助手需要自行配置 DeepSeek API Key。使用时相关对话、图片和查询结果会发送到 DeepSeek。点按发送后，选择云端解析的文件会上传到 DeepSeek，云端有效期为 7 天。点按助手回复的朗读按钮时，回复正文会发送到 DeepSeek 合成语音。API 费用由你的账户承担。

## 开发

需要 JDK 21 和 Android SDK Platform 37.2，可用 Android Studio 打开仓库。首次构建由 Gradle 下载并校验 NSH 0.10.1 的命令行工具和 Android 运行库。

```powershell
.\gradlew.bat :android:app:testDebugUnitTest :android:app:assembleDebug
```

macOS / Linux 使用 `./gradlew`。调试包位于 `android/app/build/outputs/apk/debug/app-debug.apk`。它使用独立包名 `com.sextant.app.debug`，可与正式版并存。需要体验已有账本时，请在原应用导出备份，再在调试版的「设置 → 备份与恢复」中选择文件并核对预览。恢复会覆盖目标应用的本机账本。

界面和交互位于 [crossplatform](crossplatform/README.md)。Android 模块 `:android:app` 负责 Room、系统服务、助手和小组件。正式版沿用 `com.sextant.app` 和原 Room 数据库。同签名覆盖升级无需在两套数据库之间搬运数据。

欢迎通过 [Issues](https://github.com/wothn/sextant/issues) 反馈问题、提出建议，或提交 Pull Request。发布流程见 [发布文档](.github/RELEASING.md)。

## 许可证

[MIT](LICENSE)。第三方依赖遵循各自的许可证。
