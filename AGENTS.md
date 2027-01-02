# Sextant

Sextant is a native Android finance app built with Kotlin, Jetpack Compose, and Room.

- Check assumptions and feedback against the code and tests. Explain your reasoning when challenged and correct mistakes when the evidence changes.
- Make routine decisions independently. Preserve user edits, stay within scope, and try another approach when blocked. Ask before changing the requested outcome.
- Finish and verify all work you can. Report significant findings during long tasks and summarize results, blockers, and unverified behavior at handoff.
- Write release notes for users and keep implementation details in developer documentation.

## Repository essentials

- Use Live hot reload (`com.sextant.app.live`) first for UI, gesture, and animation work. Follow [the Android hot reload guide](crossplatform/README.md#在-android-主应用里热重载). Reuse the installed Live app and dev server for TS/TSX edits. Rebuild Live when the Android host, resources, manifest, dependencies, or server address change.
- Install Debug when checking packaged behavior or when Live is unavailable. Before handing off code changes, run `.\gradlew.bat :android:app:testDebugUnitTest` (Unix: `./gradlew`). Add `:android:app:assembleDebug` for UI, resources, manifest, build, or dependency changes. Skip Android checks for docs-only changes.
- Room schema changes require a version bump, a migration, and the regenerated schema JSON.
- Use Conventional Commits with a Chinese summary, e.g. `fix(update): 修复更新说明显示`.

## Windows checks

- With cached dependencies, run `.\scripts\dev.ps1 Test` for the Gradle unit tests above or `.\scripts\dev.ps1 Android` to include the Debug build. Use `.\scripts\dev.ps1 Live` for the USB Live build and `.\scripts\dev.ps1 Standalone` for `nsh check` and `nsh test` including Rust. Run in the normal workspace sandbox first.
- Run `.\scripts\dev.ps1 Doctor` to inspect tool paths. The optional ignored `scripts/dev.local.psd1` stores machine paths. See [Windows setup](crossplatform/README.md#windows-离线检查).
- For new dependencies or an identified cache miss, use network access for the affected download or rerun that task with `-Online`. Return to the normal sandbox for tests that need writable temp files. A standalone Android `analytics.settings` warning does not require elevation. Check the task result.
