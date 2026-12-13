# TelemetryCleaner：Magisk 挂载冻结功能

## 概述

在原项目基础上新增第三种组件处理方式 **Magisk 挂载冻结（MAGISK_FREEZE）**，与原有的"卸载""PM 冻结（disable-user）"并列。该模式通过 root shell 写入 Magisk 模块，用 `.replace` 空文件在 magic-mount 层隐藏组件 APK，效果比 `pm disable-user` 更彻底：PackageManager 完全扫描不到该包。

定位：root 用户专用。UI 中该按钮仅在 Root 访问方式下出现。

## 工作原理

写入的 Magisk 模块结构：

```
/data/adb/modules/tc_overlay_<包名>/
├── module.prop                       # 模块元信息
├── system[/product|/system_ext]/<APK目录>/.replace   # 空文件，隐藏 APK
└── uninstall.sh                      # 清理 package_cache
```

路径来自 `dumpsys package` 的 `codePath`（即 `DetectedPackage.systemPath`），动态转换，不硬编码。支持 `system`、`product`、`system_ext` 三个分区。

## 改动清单

### 新增文件

| 文件 | 说明 |
|---|---|
| `data/packagemanager/MagiskOverlayWriter.kt` | 模块写入器：freeze / restore / remount / cancelMount / inspect，含路径安全校验（拒绝 `..` 穿越，仅允许特权分区） |
| `feature/cleaner/MagiskManagerViewModel.kt` | 挂载模块管理页的状态与操作 |
| `ui/cleaner/MagiskManagerScreen.kt` | 挂载模块管理界面 |
| `ui/cleaner/MagiskDisclaimerDialog.kt` | 首次挂载的风险免责声明（须逐字确认），及已确认后的复核弹窗 |
| `app/src/test/.../MagiskOverlayWriterTest.kt` | 写入器单元测试 |

### 修改文件

| 文件 | 改动 |
|---|---|
| `RootPackageExecutor.kt` | 新增 `runShellScript()`，在已验证的 root shell 中执行脚本 |
| `PrivilegeSessionManager.kt` | 新增 `isRootReady()` / `runRootScript()`，供写入器获取 root shell |
| `CleanerModels.kt` | `PackageAction` 增加 `MAGISK_FREEZE` 与 `REMOUNT`；`ChangeFailure` / `ChangeOutcome` 增加相应字段 |
| `PackageCommands.kt` | 补齐新枚举分支 |
| `CleanerRepository.kt` | 拦截 Magisk 操作，走 `changeThroughMagisk()`；区分挂载已生效 / 未生效的恢复与重新挂载结果 |
| `CleanerContract.kt` / `CleanerReducer.kt` | 新增 `SetRemovalAction` 与 `REMOUNT` 操作，接入确认页与结果页流程 |
| `CleanerSheets.kt` | 确认页支持 Magisk 冻结与重新挂载；结果页区分重启 / 无需重启的提示 |
| `CleanerPackageCards.kt` | 已挂载 / 已取消挂载状态显示"已被挂载隐藏"标签并纵向排列 |
| `CleanerSettings.kt` / `SettingsViewModel.kt` / `SettingsScreen.kt` / `SettingsSections.kt` | 免责声明确认状态持久化与设置项 |
| `MainActivity.kt` | 接入挂载管理页；主界面"重新挂载"走确认 / 结果流程 |
| `strings.xml` / `values-zh-rCN/strings.xml` | 新增相关字符串（中英双语） |
| `build.gradle.kts` | 版本升至 1.7-magisk (versionCode 10) |

## 使用方式

1. 在设置中把访问方式切换为 **Root** 并授权。
2. 扫描后勾选目标组件，打开操作确认页。
3. 首次使用须阅读并逐字输入免责声明确认文字；选择 **Magisk** 按钮，确认写入。
4. 根据挂载是否已生效，按确认页提示决定是否**重启手机**。
5. 恢复 / 重新挂载：在挂载管理页或主界面操作，按结果页提示决定是否重启。

## 已知限制

- 若挂载尚未生效（APK 仍在），写入 / 取消挂载 / 重新挂载均无需重启即可生效；若已生效（APK 已隐藏），则需要重启。
- 仅 Root 后端可用；Shizuku 后端不显示该按钮。
- 恢复依赖模块目录存在；若被手动删除，NOT_FOUND 状态的恢复会报 `IdentityUnverified`。

## 验证状态

- 静态检查：所有 `when(PackageAction)` 分支穷尽覆盖；新增字符串在 en / zh-rCN 双语言齐全；符号引用链完整。
- 编译检查：`:app:assembleDebug` 通过。
