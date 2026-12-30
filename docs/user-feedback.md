# 机型实测与使用反馈

整理自 [GitHub Issues](https://github.com/Eynnzerr/TelemetryCleaner/issues?q=is%3Aissue) 与 [Discussions](https://github.com/Eynnzerr/TelemetryCleaner/discussions) 的社区真机反馈（截至 2026-12-16，涉及 v1.3–v1.6）。表中「—」表示原反馈未提供，欢迎在 [Discussions](https://github.com/Eynnzerr/TelemetryCleaner/discussions) 继续提交新机型实测。

## 各厂商实测速览

| 厂商 | 实测结论 | 注意点与分析报告 |
| --- | --- | --- |
| **小米 / REDMI** | 免 Root 可正常卸载运营商三项及小米三项组件 | `com.miui.analytics` 卸载后需等 PMS 异步落盘再重启，部分反馈疑与应用商店联动复活（亦有重启及更新应用后未复活案例）；部分 HyperOS 4 机型无 `SecurityOnetrackService`；v1.5 在 Android 12–15 检出为 0 已于 v1.5.1 修复 |
| **华为 / 荣耀** | 免 Root 可正常卸载电信、移动三项组件（已覆盖至 MagicOS 11 / Android 17） | 部分机型 `UEInfoCheck` 同包内置联通分支；[华为报告](reports/huawei-telemetry-components.md) · [荣耀三项分析](https://github.com/Eynnzerr/TelemetryCleaner/discussions/55#discussioncomment-19922055) |
| **OPPO / 一加 / realme** | 运营商三项可免 Root 卸载（部分机型未预装联通组件）；`com.oplus.olc`（v1.6 正式收录）需主空间 Dhizuku 增强或 Root 卸载，不支持冻结 | **个案风险**：realme 有 1 例卸载移动组件重启后流量变卡（改 Root 停用正常），湖南电信有 1 例卸载 `CTAutoRegist` 约 3 日后无法识别电信卡（恢复并重启后正常，[Discussion #67](https://github.com/Eynnzerr/TelemetryCleaner/discussions/67)）；[OPPO 报告](reports/oppo-telemetry-components.md) · [OLC 保护分析](reports/oplus-olc-protection.md) |
| **三星（国行）** | One UI 7.0 / 8.5 可免 Root 卸载 `SystemHelper`（支持跨空间） | 已覆盖 S21、S24 Ultra、A54 等机型；One UI 9.0 / Android 17 在 v1.3 扫描触发 Watchdog 整机重启的问题**已于 v1.5 修复**（[#5](https://github.com/Eynnzerr/TelemetryCleaner/issues/5)） |
| **vivo / iQOO** | 联通 `SystemHelper` 可免 Root 卸载；`com.vivo.devicereg` 纯 Shizuku 均被拦截，需 Root 或 v1.6「Dhizuku 增强」（已有 Android 11–17 / OriginOS 5–7 多机型免 Root 成功实测） | Root 实测卸载后通话录音正常；激活 Dhizuku 前需关闭应用分身/隐私空间并退出 vivo 账号（`com.bbk.account`），OriginOS 7 可在重启后经 USB ADB 激活（[#95](https://github.com/Eynnzerr/TelemetryCleaner/issues/95)、[#98](https://github.com/Eynnzerr/TelemetryCleaner/issues/98)）；v1.6 已有 1 例 Dhizuku 就绪但报 `REQUEST_DELETE_PACKAGES` 异常（[#7 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/7#issuecomment-7236680867)）；[vivo 报告](reports/vivo-telemetry-components.md) |
| **摩托罗拉 / 联想** | 已拆包核实 `com.motorola.regservice`（移动 DM + 电信数据/短信自注册）并纳入内置清单；实测免 Root ADB 可停用，卸载待真机进一步验证 | 拆包确认其使用 `android.uid.phone` 且 `persistent=true`，并按 `ro.carrier` 触发（[#59](https://github.com/Eynnzerr/TelemetryCleaner/issues/59)） |
| **努比亚 / 中兴** | NX721J（Nebula AIOS 2.0.15 / Android 16）未预装内置清单全部 19 个运营商包（含 `cn.nubia.register`）；内置中兴自有遥测三件套，其中 `com.zte.analytics` 为 UID 1000 系统埋点总线，不建议整包卸载 | 可按组件原生禁用上传/云控入口（写入 `package-restrictions.xml`，临时 Root 下禁用后重启免 Root 保持）；`10659401` 在该机属于天通卫星自注册（`com.android.tt`）且从未触发；[努比亚 NX721J 报告](reports/nubia-telemetry-components.md) |

## 小米 / REDMI

- 运营商三项：联通 `SystemHelper`（`com.mobiletools.systemhelper`）、电信 `AutoRegistration`（`com.xiaomi.registration`）、移动 `RegService`（`com.miui.dmregservice`）
- 小米三项（v1.4 新增）：`SecurityOnetrackService`（`com.xiaomi.security.onetrack`）、`MiSightService`（`com.miui.misightservice`）、`Analytics`（`com.miui.analytics`）

| 机型 | 系统版本 | 工具 / 权限 | 卸载范围 | 实测结果 | 来源 |
| --- | --- | --- | --- | --- | --- |
| 小米 6X | MIUI 10 `9.9.3` / Android 9 | Shizuku（PR #94 兼容分支） | 联通 `SystemHelper` | 在 Android 9 实机完整走通「扫描 → 卸载 → 恢复」流程，组件状态回读正常 | [PR #94](https://github.com/Eynnzerr/TelemetryCleaner/pull/94) |
| 小米 14（`23127PN0CC`） | HyperOS `3.0.307.0.WNCCNXM` / Android 16 | ADB（`uninstall -k --user 0`） | `Analytics` | 卸载后立刻 `adb reboot` 会因 PMS 异步落盘（默认延迟 10 秒）未提交而恢复；等待落盘提交后再重启未恢复；单独 `pm suspend` 无法阻止后台拉起，整包 `disable-user` 被拒 | [Discussion #54](https://github.com/Eynnzerr/TelemetryCleaner/discussions/54) |
| 小米 14 | HyperOS `3.0.307.0.WNCCNXM.C11` | Shizuku | 全部六项 | 截图确认 6 项均卸载成功（0 个已安装），重启并经小米应用商店更新、下载新应用后均未恢复 | [Discussion #54 评论](https://github.com/Eynnzerr/TelemetryCleaner/discussions/54#discussioncomment-20053950) |
| 小米 14 Pro | HyperOS `1.0.5.0.UNBCNXM` | v1.4 · Shizuku | 全部六项 | 主空间均卸载成功 | [#31 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/31#issuecomment-7004983516) |
| 小米 14 Pro | HyperOS 3 | Shizuku | 全部六项 | 自述均已卸载，使用正常（附卸载前截图） | [#40](https://github.com/Eynnzerr/TelemetryCleaner/issues/40) |
| 小米 14 Ultra | HyperOS `3.0.306.0` | v1.3 · Shizuku | 运营商三项 | 均卸载成功，日常使用正常 | [#18](https://github.com/Eynnzerr/TelemetryCleaner/issues/18) |
| 小米（未说明型号） | HyperOS `3.0.306.0` | ADB（`uninstall --user 0`） | 电信、移动两项 | 重启后通话、短信与流量均正常 | [#26](https://github.com/Eynnzerr/TelemetryCleaner/issues/26) · [#21 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/21#issuecomment-6988262763) |
| 小米 15 Pro | HyperOS `3.0.309.0.WOBCNXM.C11` | v1.4 · Shizuku | 全部六项 | 均卸载成功 | [#31 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/31#issuecomment-7011264238) |
| 小米 17 | HyperOS `4.0.6.0` | Shizuku | 运营商及小米组件 | 自述全部清除，使用正常 | [#41](https://github.com/Eynnzerr/TelemetryCleaner/issues/41) |
| 小米 17 Pro Max | HyperOS `4.0.5.0.XPBCNXM.D01` | v1.4 · Shizuku | 运营商三项、`MiSightService`、`Analytics` | 5 项均卸载成功（未检出 `SecurityOnetrackService`） | [#31](https://github.com/Eynnzerr/TelemetryCleaner/issues/31) |
| Redmi K70 | HyperOS `1.0.20.0.UNKCNXM` / Android 14 | v1.4 / v1.5.1-beta.1 · Shizuku | 扫描复测（全部六项） | v1.5 因 Android 12–15 `overlay paths:` 解析截断检出为 0；v1.5.1 修复后复测 6 项、XSpace 及权限页均正常检出 | [#46](https://github.com/Eynnzerr/TelemetryCleaner/issues/46) · [复测截图](https://github.com/Eynnzerr/TelemetryCleaner/issues/46#issuecomment-7122434247) |
| REDMI K90 标准版 | HyperOS `3.0.307.0.WPKCNXM` / Android 16 | ADB（`uninstall -k --user 0`） | 运营商三项、`Analytics` | 四项卸载后等待约 1 分钟待 PMS 落盘再重启均未恢复（`installed=false`），双移动卡复查正常；移动与电信两项 `pm disable-user` 被拒（`Cannot disable system packages`） | [Discussion #128](https://github.com/Eynnzerr/TelemetryCleaner/discussions/128) |
| REDMI K90 Pro Max | HyperOS `4.0.6.0.XPMCNXM.D01` | — | 三项（未逐一列名） | 卸载后正常重启，未卡开机 | [#12 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/12#issuecomment-6905915536) |
| REDMI K100（`M786BC`） | HyperOS `4.0.6.0.XHPCNXM` / Android 17 (API 37) | ADB · `app_process`（shell UID 2000） | 运营商三项（SystemHelper 34 / RegService 41 / AutoRegistration 69） | 均卸载成功，重启后未恢复；恢复并再卸载成功；电信/广电双卡分别单卡测试通话、短信、移动数据均正常 | [Discussion #119](https://github.com/Eynnzerr/TelemetryCleaner/discussions/119) |
| REDMI K100 Pro | — | Shizuku | 运营商三项 | 主空间与 XSpace 均已卸载，使用正常 | [#12](https://github.com/Eynnzerr/TelemetryCleaner/issues/12) |
| REDMI K100 Pro Max | HyperOS `4.0.8.0.XGNCNXM.D02` | v1.4 · Shizuku | 运营商三项、`MiSightService`、`Analytics` | 截图确认 5 项卸载成功、剩余 0 个已安装（原文字沿用 6 项模板），重启不卡 Logo | [#31 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/31#issuecomment-7062126228) · [重启反馈](https://github.com/Eynnzerr/TelemetryCleaner/issues/31#issuecomment-7072634316) |

> 补充：
> - 社区反馈 MIUI 14 卸载后不卡米、`com.miui.analytics` 卸载后可能复活（疑与应用商店静默更新或 OTA 联动，小米 15 亦有复现反馈：[Discussion #106](https://github.com/Eynnzerr/TelemetryCleaner/discussions/106)）；AOSP 源码核查亦确认 `pm suspend` 仅限制前台交互，不拦截 Service / Broadcast / Alarm / Job / ContentProvider，不适合作为后台遥测组件清理手段（[#2 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/2#issuecomment-6943223760)、[suspend 测试](https://github.com/Eynnzerr/TelemetryCleaner/issues/2#issuecomment-6958290836)、[小米三项反编译分析](https://github.com/Eynnzerr/TelemetryCleaner/issues/2#issuecomment-7067375637)、[AOSP 核查](https://github.com/Eynnzerr/TelemetryCleaner/discussions/54#discussioncomment-19921964)）。
> - 未纳入内置清单的小米系统组件社区实测：`com.miui.guardprovider`（系统安全组件）卸载一周除手机管家查杀/应用安全锁/安全键盘等功能不可用外无系统异常，MIUI 14 卸载或冻结不卡米；`com.miui.daemon`（系统质量服务）涉及性能调优与底层日志采集，MIUI 14 卸载或冻结不卡米，但部分 Android 13+ 机型可能出现功耗异常（[#2 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/2#issuecomment-7108438960)、[MIUI 14 验证](https://github.com/Eynnzerr/TelemetryCleaner/issues/2#issuecomment-7133557749)）。

## 华为 / 荣耀

| 机型 | 系统版本 | 卸载组件 | 实测结果 | 来源 |
| --- | --- | --- | --- | --- |
| 华为（未说明型号） | HarmonyOS `4.2.0.196 (C00E182R8P6)` | `com.huawei.regservice`、`com.huawei.android.UEInfoCheck`、`com.huawei.android.AutoRegSms` | 主空间均卸载成功，未自行恢复，无功能异常 | [#4](https://github.com/Eynnzerr/TelemetryCleaner/issues/4) · [分析报告](reports/huawei-telemetry-components.md) |
| 荣耀 50 Pro | — | `com.hihonor.regservice`、`com.hihonor.android.UEInfoCheck`、`com.hihonor.android.AutoRegSms` | 自述识别出的 3 项已全部卸载，暂未遇到异常（附卸载前截图） | [#23](https://github.com/Eynnzerr/TelemetryCleaner/issues/23) |
| 荣耀 Magic7 Pro | MagicOS `11.0.0.117 (SP2C0OE117R102P1H8)` / Android 17 | `com.hihonor.regservice`、`com.hihonor.android.UEInfoCheck`、`com.hihonor.android.AutoRegSms` | Shizuku 模式下 3 项均卸载成功（未检出联通 `SystemHelper`），重启后未自动恢复，未见功能性异常（附卸载后截图） | [Discussion #57](https://github.com/Eynnzerr/TelemetryCleaner/discussions/57) |

> 补充：社区针对荣耀三项组件的静态分析显示，`com.hihonor.regservice` 为中国移动 Richinfo DM 客户端（CoAP/LWM2M + HTTP），`com.hihonor.android.UEInfoCheck` 含电信/联通信号采集与 VoLTE 状态上报，`com.hihonor.android.AutoRegSms` 会在开机、换卡或 IMS 变化时向 `10659401` 发送注册短信并附带卫星注册服务（[Discussion #55 评论](https://github.com/Eynnzerr/TelemetryCleaner/discussions/55#discussioncomment-19922055)）。

## OPPO / 一加 / realme

| 机型 | 系统版本 | 工具 / 权限 | 实测结果 | 来源 |
| --- | --- | --- | --- | --- |
| OPPO（作者自测） | ColorOS | Shizuku | `SystemHelper`、`CTAutoRegist`、`RegService` 卸载及重启均正常 | [分析报告](reports/oppo-telemetry-components.md) · [#21 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/21#issuecomment-6944764017) |
| OPPO Find X6 Pro（`PGEM10`，作者自测） | ColorOS 16 / Android 16 · `PGEM10_16.0.2.401(CN01)` | v1.6 · Shizuku + Dhizuku 增强 | `com.oplus.olc`（`16.0.63`）纯 Shizuku/ADB 卸载与停用均被拦截；开启 Dhizuku 增强后主空间免 Root 卸载与恢复均成功，但「仅冻结」仍被拒绝，系统分身（用户 10）需 Root | [OLC 保护分析](reports/oplus-olc-protection.md) |
| OPPO Find X8s+（`PLB110`） | ColorOS 16 / 17 · `PLB110_16.0.3.501(CN01)` / `PLB110_17.0.1.201(CN01)` | v1.6 · Shizuku + Dhizuku 增强 | 截图确认 `SystemHelper` 已卸载；未开 Dhizuku 增强时 `com.oplus.olc`（`16.0.63` / `17.1.1`）均被 `OplusForbidUninstallAppManager` 拦截，ColorOS 17 下启用 Dhizuku 增强后卸载正常 | [#65](https://github.com/Eynnzerr/TelemetryCleaner/issues/65) · [#126](https://github.com/Eynnzerr/TelemetryCleaner/issues/126) |
| OPPO Find X8 Ultra（`PKU110`） | ColorOS 17 · `PKU110_17.0.1.201(CN01)` | ADB（`disable-user`） | 主空间（用户 0）与系统分身（用户 10）免 Root 成功停用 `SystemHelper`、`RegService`、`CTAutoRegist` 三项（未测重启与卫星业务影响） | [Discussion #55 评论](https://github.com/Eynnzerr/TelemetryCleaner/discussions/55#discussioncomment-19922050) |
| OPPO Find X9s（`PME110`） | ColorOS 17 / Android 17 · `PME110_17.0.1.200(CN01)` | v1.6 · Shizuku + Dhizuku 增强 | 截图确认 `CTAutoRegist`、`RegService` 已卸载；`com.oplus.olc`（`17.1.1`）未开增强前报 `only root can delete system app for a particular user`，在设置页开启 Dhizuku 增强后成功解决 | [#69](https://github.com/Eynnzerr/TelemetryCleaner/issues/69) · [已解决反馈](https://github.com/Eynnzerr/TelemetryCleaner/issues/69#issuecomment-7313320918) |
| OPPO Reno 9 Pro（`PGX110`） | ColorOS 15 · `PGX110_15.0.0.2001(CN01C30P01)` | 临时 Root | 卸载后重启无异常（未测试对双卡的影响） | [Discussion #81](https://github.com/Eynnzerr/TelemetryCleaner/discussions/81) |
| 一加 12 | ColorOS 16 | — | 仅检出电信 `CTAutoRegist` 与移动 `RegService`，查国行固件确认本身未预装 `SystemHelper` | [#6](https://github.com/Eynnzerr/TelemetryCleaner/issues/6) |
| 一加 13（`PJZ110`） | ColorOS 16 / Android 16 · `PJZ110_16.0.5.701(CN01)` / `16.0.10.501(CN01)` | v1.6 · Shizuku + Dhizuku 增强 | 未开 Dhizuku 增强时 `com.oplus.olc`（`16.0.63` / `16.0.69`）报 `DELETE_FAILED_INTERNAL_ERROR`；开启增强后主空间（用户 0）卸载成功，系统分身（用户 10）仍被拦截（符合 Dhizuku 仅支持主空间的限制） | [#71](https://github.com/Eynnzerr/TelemetryCleaner/issues/71) · [Discussion #83](https://github.com/Eynnzerr/TelemetryCleaner/discussions/83) · [Discussion #84](https://github.com/Eynnzerr/TelemetryCleaner/discussions/84) |
| 一加 15T | — | v1.6 · Shizuku + Dhizuku 增强 | 未检出联通 `SystemHelper`；Shizuku 顺利卸载 `CTAutoRegist`、`RegService`；`com.oplus.olc` 纯 Shizuku 无法卸载或冻结，开启 Dhizuku 增强后成功卸载（截图确认 0 个已安装） | [Discussion #62 评论](https://github.com/Eynnzerr/TelemetryCleaner/discussions/62#discussioncomment-19950722) |
| 一加 Ace 5（`PKG110`） | ColorOS 15 / 16 · `PKG110_15.0.0.860(CN01)` / `16.0.10.500(CN01)` | v1.6 · Root / Shizuku | ColorOS 15 经 Root 全分区查找与 `install-existing` 核实固件本身未预装 `SystemHelper`；ColorOS 16 纯 Shizuku 卸载 `com.oplus.olc`（`16.0.69`）被 `OplusForbidUninstallAppManager` 拦截 | [#79](https://github.com/Eynnzerr/TelemetryCleaner/issues/79) · [#115](https://github.com/Eynnzerr/TelemetryCleaner/issues/115) |
| 一加 Ace 6T（`PLR110`） | ColorOS 16 / Android 16 · `PLR110_16.0.1.306(CN01)` | v1.6 · Shizuku + Dhizuku 增强 | `com.oplus.olc`（`16.0.63`）未启用 Dhizuku 时报 `DELETE_FAILED_INTERNAL_ERROR`，开启 Dhizuku 增强后直接卸载成功 | [Discussion #62](https://github.com/Eynnzerr/TelemetryCleaner/discussions/62) · [成功反馈](https://github.com/Eynnzerr/TelemetryCleaner/discussions/62#discussioncomment-19966550) |
| 一加 Turbo 6X（`PYS110`） | ColorOS 16 / Android 16 · `PYS110_16.0.5.1301(CN01)` | KernelSU Root（主空间 user 0） | 检出全部四项（`SystemHelper` `3.0.1-20260313`、`CTAutoRegist` `16.1.5`、`RegService`、`com.oplus.olc` `16.0.63`）；前三项 `disable-user` 正常停用，实测 Root 下对 `com.oplus.olc` 仅 `disable-user` 会因 `PERSISTENT` 标记在终止后 1–2 秒被拉起，改 `pm uninstall -k --user 0` 后彻底停运（未测重启） | [Discussion #141](https://github.com/Eynnzerr/TelemetryCleaner/discussions/141) |
| realme（未说明型号） | realme UI 7.0 | Shizuku / Root | 联通、电信已卸载；移动 `com.coloros.regservice` 卸载重启后反馈流量变卡（孤例），改用 Root `pm disable-user` 停用后显示「已冻结」且可恢复 | [#21](https://github.com/Eynnzerr/TelemetryCleaner/issues/21) · [停用截图](https://github.com/Eynnzerr/TelemetryCleaner/issues/21#issuecomment-6945151632) · [重启反馈](https://github.com/Eynnzerr/TelemetryCleaner/issues/21#issuecomment-6970161717) |
| realme GT Neo5 / GT7 Pro | Android 13（GT Neo5）/ Android 15（GT7 Pro） | —（仅扫描对比） | GT Neo5 截图确认检出 `com.oplus.olc`（`V13.3.13`，位于 `/system_ext/app/Olc`，主空间、系统分身、新用户、访客等空间已安装）；同用户称 GT7 Pro 未检出，并认同主要系应用版本差异（`v1.6` 起才在发布版正式收录 OLC）或机型固件预装差异所致 | [Discussion #82](https://github.com/Eynnzerr/TelemetryCleaner/discussions/82) |
| 欧加真（未说明型号，湖南电信） | — | — | **个案异常**：反馈卸载电信 `com.oppo.ctautoregist` 约 3 日后电信卡无法识别（疑似当地电信白名单失效），恢复该应用并重启后电信号卡恢复正常 | [Discussion #67](https://github.com/Eynnzerr/TelemetryCleaner/discussions/67) |

> 补充：
> - `com.oplus.olc` 受 `OplusForbidHideOrDisableManager` 限制**不支持冻结**（实测同机可冻结 `CTAutoRegist`、`RegService`，但冻结 `OLC` 后状态不变，[#63](https://github.com/Eynnzerr/TelemetryCleaner/issues/63)）；`com.coloros.regservice` 反编译补充分析见 [Discussion #55 评论](https://github.com/Eynnzerr/TelemetryCleaner/discussions/55#discussioncomment-19922048)。
> - **关于 `com.oplus.olc` 的检出差异与职责边界**：该包是 ColorOS / realme UI 预置的厂商系统**「日志服务」**（位于 `/system_ext`），并非运营商组件，公开发布版本自 **v1.6** 起才随 Dhizuku 增强通道正式纳入内置清单（v1.5.1 及更早发布版未收录）。双机对比或升级后出现“一台扫到、一台未扫到”通常源于应用版本差异或机型固件预装差异（可在 v1.6+ 复测或用 `adb shell pm list packages | grep olc` 核实）。社区已补充 `com.oplus.olc` `16.0.69` 的静态逆向分析（含 LogCollector、Crashbox、OStats、OplusTrack、HeyTap MCS 及每日 18:00 定时状态请求等，[Discussion #104](https://github.com/Eynnzerr/TelemetryCleaner/discussions/104)）；另尚无证据表明其与访问特定网站触发反诈预警存在直接因果关系（[Discussion #82](https://github.com/Eynnzerr/TelemetryCleaner/discussions/82) · [OLC 保护分析](reports/oplus-olc-protection.md)）。
> - 待评估组件线索：一加 Ace 5 竞速版（ColorOS `17.0.0.1`）提报疑似移动组件 `com.cmcc.dcservice`（已附 `DcSDK` APK，自述卸载后系统功能无影响，[#66](https://github.com/Eynnzerr/TelemetryCleaner/issues/66)）；OPPO A5 5G（`PKQ110_16.0.5.1300(CN01C30P01)`）提报 `com.oplus.mediaturbo` 与 `com.heytap.openid`（自述已冻结，[#72](https://github.com/Eynnzerr/TelemetryCleaner/issues/72)）；一加 Ace 5（ColorOS 15）抓包发现壁纸与个性化 `com.oplus.uxdesign` 上报应用列表（[#78](https://github.com/Eynnzerr/TelemetryCleaner/issues/78)）；一加 Turbo 6X（ColorOS 16）实测提报统一上报代理 `com.oplus.framework.network.drs` 与 `com.coloros.securityguard`、`com.oplus.thirdkit` 联动线索（[#142](https://github.com/Eynnzerr/TelemetryCleaner/issues/142)）；社区另有欢太移动服务 `com.heytap.htms` 静态分析供参考（[Discussion #107](https://github.com/Eynnzerr/TelemetryCleaner/discussions/107)）。

## 三星（国行）

| 机型 | 系统版本 | 工具 / 权限 | 实测结果 | 来源 |
| --- | --- | --- | --- | --- |
| Galaxy A54（`SM-A5460`） | One UI 8.5 | Shizuku（13.5） | 检出预装联通 `SystemHelper` 并正常卸载，重启后未自动恢复 | [Discussion #109](https://github.com/Eynnzerr/TelemetryCleaner/discussions/109) |
| Galaxy S21（`SM-G9910`） | One UI 7.0 / Android 15（`CHC` · `G9910ZCSGHZB1`） | Shizuku | 检出预装联通 `SystemHelper`（`/system/priv-app/SystemHelper`，`3.0.1-20240717`），主空间卸载成功（`installed=false`） | [#68](https://github.com/Eynnzerr/TelemetryCleaner/issues/68) |
| Galaxy S24 Ultra（`SM-S9280`） | One UI 8.5 / Android 16 | Shizuku | 主空间、应用分身（`DUAL_APP`）与安全文件夹（`Secure Folder`）内的 `SystemHelper` 均卸载成功，重启及连扫两日未恢复（分身/安全文件夹需在设置勾选检测范围） | [#29](https://github.com/Eynnzerr/TelemetryCleaner/issues/29) · [后续](https://github.com/Eynnzerr/TelemetryCleaner/issues/29#issuecomment-7046241686) · [#8 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/8#issuecomment-6914128036) |
| Galaxy Z Fold8（`SM-F9710`） | One UI 9.0 / Android 17（`F9710ZCU3AZJ8`） | v1.3 · Shizuku | **严重异常（已于 v1.5 修复）**：v1.3 扫描阶段因 `pm dump` 触发 AMS 全量 dump 持锁，多次引发 `system_server` Watchdog 整机重启；未卡死时单轮扫描耗时约 2 分钟 | [#5](https://github.com/Eynnzerr/TelemetryCleaner/issues/5) · [v1.5 修复说明](https://github.com/Eynnzerr/TelemetryCleaner/issues/5#issuecomment-7096972099) |

## vivo / iQOO

| 机型 | 系统版本 | 权限 / 方式 | 实测结果 | 来源 |
| --- | --- | --- | --- | --- |
| vivo X200 Ultra（`V2454DA`） | OriginOS 6 / Android 16 · `PD2454C_A_16.1.17.2.W10` | KernelSU Root | `com.vivo.devicereg`（`5.4.0.0`）卸载成功且可恢复，通话与通话录音正常；`SystemHelper` 固件有包但默认未注册 | [#7](https://github.com/Eynnzerr/TelemetryCleaner/issues/7) · [分析报告](reports/vivo-telemetry-components.md) |
| vivo X90 Pro+ | OriginOS 5 | v1.6 · Shizuku + Dhizuku 增强 | v1.4 卸载失败，升级 v1.6 并完成 Dhizuku 授权后直接卸载成功 | [Discussion #105](https://github.com/Eynnzerr/TelemetryCleaner/discussions/105) |
| vivo Y55s（`V2164A`） | OriginOS / Android 11 · `RP1A.200720.012` | v1.6 · Shizuku + Dhizuku 增强 | 初因系统内登录 vivo 账号（`com.bbk.account`）导致 Dhizuku 无法激活；在系统设置退出 vivo 账号后顺利激活并成功免 Root 卸载 `com.vivo.devicereg`（`5.1.5.2`） | [#95](https://github.com/Eynnzerr/TelemetryCleaner/issues/95) · [成功反馈](https://github.com/Eynnzerr/TelemetryCleaner/issues/95#issuecomment-7586754116) |
| iQOO 11S（`V2304A`） | OriginOS / Android 16 | v1.6 · Shizuku + Dhizuku 增强 | `SystemHelper` 纯 Shizuku 卸载成功；`com.vivo.devicereg` 开启 Dhizuku 增强后成功卸载，重启后未复活且无相关进程 | [Discussion #112](https://github.com/Eynnzerr/TelemetryCleaner/discussions/112) |
| iQOO Neo9 | OriginOS 7 | v1.6 · Shizuku + Dhizuku 增强 | `SystemHelper` 纯 Shizuku 卸载成功；重启后不启动 Shizuku，通过 USB ADB 执行 `dpm set-device-owner --user 0 com.rosan.dhizuku/.server.DhizukuDAReceiver` 成功激活 Dhizuku 并卸载 `com.vivo.devicereg` | [#98](https://github.com/Eynnzerr/TelemetryCleaner/issues/98) · [成功反馈](https://github.com/Eynnzerr/TelemetryCleaner/issues/98#issuecomment-7607215236) |
| iQOO Z10 Turbo+ | — | v1.6 · Shizuku + Dhizuku 增强 | 激活 Dhizuku 并开启「Dhizuku 增强」后，免 Root 成功卸载三大运营商遥测组件（截图确认主空间与 XSpace User 的 `SystemHelper` 与 `com.vivo.devicereg` 均已卸载） | [Discussion #64](https://github.com/Eynnzerr/TelemetryCleaner/discussions/64) |
| iQOO Z9 Turbo+ | OriginOS 6 / Android 16 | Shizuku + Dhizuku（第三方工具） | 社区首次实测通过 Shizuku + Dhizuku + 幻·实验室免 Root 卸载 `com.vivo.devicereg`（促成 v1.6 集成 Dhizuku 增强） | [Discussion #56](https://github.com/Eynnzerr/TelemetryCleaner/discussions/56) · [实测说明](https://github.com/Eynnzerr/TelemetryCleaner/discussions/56#discussioncomment-19922173) |
| vivo X Fold3 Pro（`V2337A`） | Android 16 · `PD2337B_A_16.2.18.6.W10` | v1.6 · Shizuku + Dhizuku 增强 | **Dhizuku 权限异常**：Dhizuku 已处于就绪状态（`enabled=true, status=READY`），卸载 `com.vivo.devicereg`（`5.4.0.0`）仍失败并抛出 `SecurityException: uid 10444 does not have android.permission.REQUEST_DELETE_PACKAGES` | [#7 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/7#issuecomment-7236680867) |
| iQOO 15 / vivo S30 Pro mini / iQOO 11 / vivo S15 Pro | Android 13–16 | Shizuku | 联通 `SystemHelper` 卸载成功（纯 Shizuku 下 `com.vivo.devicereg` 失败） | [#3 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/3#issuecomment-6857652051) · [#3 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/3#issuecomment-6888108641) · [#25 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/25#issuecomment-6970639283) · [Discussion #101](https://github.com/Eynnzerr/TelemetryCleaner/discussions/101) |
| vivo / iQOO 多机型（34 份样本） | Android 11–17 | 免 Root（纯 Shizuku / ADB 或 Dhizuku 未激活） | `com.vivo.devicereg`（`5.1.5.1`–`5.5.1.3`）卸载与停用均被 PMS 保护名单拦截：Android 11–16 报 `DELETE_FAILED_USER_RESTRICTED`，Android 17 报 `only root can delete system app for a particular user`，停用报 `no root permission`，ADB `suspend` 亦失败；另有多例因多用户/分身或账号导致 Dhizuku 无法设为设备所有者（`there are already several users`，需关闭应用分身/隐私空间；OriginOS 7 上 ADB 另报 `onCommand block shell`） | 见下方清单 · [#30 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/30#issuecomment-7007767143) · [#53 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/53#issuecomment-7211571716) · [Discussion #70](https://github.com/Eynnzerr/TelemetryCleaner/discussions/70) |

<details>
<summary>展开查看 34 份免 Root 卸载 <code>com.vivo.devicereg</code> 失败的完整机型清单</summary>

「用户受限」对应 `DELETE_FAILED_USER_RESTRICTED`，「需 Root」对应 `only root can delete system app for a particular user`；以下样本均在主空间执行（v1.3–v1.5.1 样本回退停用亦失败；v1.6 起已移除自动回退停用）。

| 机型（代号） | 系统 / 构建号 | App | 组件版本 | 卸载错误 | 来源 |
| --- | --- | --- | --- | --- | --- |
| iQOO 11（`V2243A`） | OriginOS 3 / Android 13 · `TP1A.220624.014` | v1.4 | `5.1.5.1` | 用户受限 | [#25](https://github.com/Eynnzerr/TelemetryCleaner/issues/25) |
| iQOO 11S（`V2304A`） | Android 14 · `PD2304_A_14.1.14.2.W10.V000L1` | v1.4 | `5.2.2.3` | 用户受限 | [#3 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/3#issuecomment-7031975942) |
| iQOO 12（`V2307A`） | Android 14 · `UP1A.231005.007` | v1.4 | `5.2.2.0` | 用户受限 | [#33](https://github.com/Eynnzerr/TelemetryCleaner/issues/33) |
| iQOO 12（`V2307A`） | Android 16 · `PD2307C_A_16.2.21.1.W10` | v1.4 | `5.5.0.0` | 用户受限 | [#32](https://github.com/Eynnzerr/TelemetryCleaner/issues/32) |
| iQOO 13（`V2408A`） | Android 16 · `PD2408E_A_16.1.19.11.W10` | v1.3 | `5.4.0.0` | 用户受限 | [#10](https://github.com/Eynnzerr/TelemetryCleaner/issues/10) |
| iQOO 15（`V2505A`） | Android 16 · `PD2505E_A_16.0.30.14.W10` | v1.3 | `5.4.0.0` | 用户受限 | [#3 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/3#issuecomment-6857652051) |
| iQOO 15（`V2505A`） | Android 17 · `PD2505D_A_17.1.11.4.W10` | v1.5.1 | `5.5.0.0` | 需 Root | [#25 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/25#issuecomment-7184429496) |
| iQOO 15（`V2505A`） | Android 17 · `PD2505E_A_17.1.11.4.W10` | v1.3 | `5.5.0.0` | 需 Root | [#7 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/7#issuecomment-6896961948) |
| iQOO 15（`V2505A`） | Android 17 · `PD2505E_A_17.1.11.4.W10` | v1.4 | `5.5.0.0` | 需 Root | [#30](https://github.com/Eynnzerr/TelemetryCleaner/issues/30) |
| iQOO 15 Ultra（`V2546A`） | Android 17 · `PD2546C_A_17.1.10.17.W10` | v1.4 | `5.5.0.0` | 需 Root | [#38](https://github.com/Eynnzerr/TelemetryCleaner/issues/38) |
| iQOO Neo9 Pro（`V2339A`） | Android 16 · `PD2339D_A_16.2.13.1.W10` | v1.3 / v1.6 | `5.4.0.0` | 用户受限（v1.6 未装 Dhizuku） | [#13](https://github.com/Eynnzerr/TelemetryCleaner/issues/13) · [v1.6 复测](https://github.com/Eynnzerr/TelemetryCleaner/issues/13#issuecomment-7251510260) |
| iQOO Neo10（`V2425A`） | Android 16 · `PD2425_A_16.1.17.10.W10` | v1.4 | `5.4.0.0` | 用户受限 | [#7 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/7#issuecomment-7004260545) |
| iQOO Neo10 Pro+（`V2463A`） | Android 16 · `PD2463D_A_16.1.21.6.W10` | v1.4 | `5.4.0.0` | 用户受限 | [#36](https://github.com/Eynnzerr/TelemetryCleaner/issues/36) |
| iQOO Neo 11（`V2520A`） | Android 16 · `PD2520D_A_16.0.28.2.W10` | v1.6 | `5.4.0.0` | 用户受限（未装 Dhizuku） | [#86](https://github.com/Eynnzerr/TelemetryCleaner/issues/86) |
| iQOO Z6x（`V2164KA`） | Android 11 · `RP1A.200720.012` | v1.4 | `5.1.5.1` | 用户受限 | [#39](https://github.com/Eynnzerr/TelemetryCleaner/issues/39) |
| iQOO Z9（`V2361A`） | Android 16 · `PD2361B_A_16.2.12.2.W10` | v1.3 | `5.4.0.0` | 用户受限 | [#9](https://github.com/Eynnzerr/TelemetryCleaner/issues/9) |
| iQOO Z9（`V2361A`） | Android 16 · `PD2361_A_16.2.12.2.W10` | v1.4 | `5.4.0.0` | 用户受限 | [#35](https://github.com/Eynnzerr/TelemetryCleaner/issues/35) |
| iQOO Z9 Turbo 长续航（`V2352GA`） | Android 16 · `PD2352H_A_16.2.18.0.W10` | v1.6 | `5.4.0.0` | 用户受限（未装 Dhizuku） | [#116](https://github.com/Eynnzerr/TelemetryCleaner/issues/116) |
| iQOO Z9x（`V2353A`） | Android 14 · `PD2353_A_14.0.14.16.W10.V000L1` | v1.4 | `5.3.0.6` | 用户受限 | [#37](https://github.com/Eynnzerr/TelemetryCleaner/issues/37) |
| iQOO Z10 Turbo Pro（`V2453A`） | OriginOS 5 / Android 15 · `PD2453D_A_15.0.8.15.W10` | v1.5.1 | `5.3.0.6` | 用户受限 | [#7 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/7#issuecomment-7137702919) |
| iQOO Z10 Turbo Pro（`V2453A`） | Android 16 · `PD2453_A_16.1.11.2.W10` | v1.3 | `5.4.0.0` | 用户受限 | [#16](https://github.com/Eynnzerr/TelemetryCleaner/issues/16) |
| iQOO Z10 Turbo+（`V2507A`） | Android 16 · `PD2507_A_16.1.16.3.W10` | v1.4 | `5.4.0.0` | 用户受限 | [#3 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/3#issuecomment-7034905329) |
| iQOO Z11 Turbo（`V2536A`） | Android 16 · `PD2536_A_16.0.12.12.W10` | v1.5.1 / v1.6 | `5.4.0.0` | 用户受限（Dhizuku 多用户激活失败） | [#53](https://github.com/Eynnzerr/TelemetryCleaner/issues/53) · [v1.6 复测](https://github.com/Eynnzerr/TelemetryCleaner/issues/53#issuecomment-7211571716) |
| vivo S15 Pro（`V2207A`） | Android 14 · `PD2207_A_14.2.11.5.W10.V000L1` | v1.6 | `5.3.0.6` | 用户受限（未装 Dhizuku） | [Discussion #101](https://github.com/Eynnzerr/TelemetryCleaner/discussions/101) |
| vivo S20 Pro（`V2430A`） | Android 16 · `PD2430B_A_16.1.13.2.W10` | v1.6 | `5.4.0.0` | 用户受限（未装 Dhizuku） | [#7 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/7#issuecomment-7301956708) |
| vivo S30 Pro mini（`V2465A`） | Android 16 · `PD2465B_A_16.1.13.5.W10` | v1.3 | `5.4.0.0` | 用户受限 | [#3 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/3#issuecomment-6888108641) |
| vivo X100 Pro（`V2324A`） | OriginOS 7 / Android 17 · `CP2A.260605.016` | v1.6 | `5.5.1.3` | 需 Root（Dhizuku 多用户激活失败） | [Discussion #70](https://github.com/Eynnzerr/TelemetryCleaner/discussions/70) |
| vivo X200（`V2415A`） | Android 16 · `PD2415C_A_16.1.13.1.W10` | v1.6 | `5.4.0.0` | 用户受限（未装 Dhizuku） | [#122](https://github.com/Eynnzerr/TelemetryCleaner/issues/122) |
| vivo X200s（`V2458A`） | OriginOS 5 / Android 15 · `PD2458D_A_15.0.33.5.W10` | v1.6 | `5.3.0.6` | 用户受限（Dhizuku 未激活） | [#7 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/7#issuecomment-7309138750) |
| vivo X Fold3 Pro（`V2337A`） | Android 16 · `PD2337B_A_16.2.18.6.W10` | v1.6 | `5.4.0.0` | 用户受限；Dhizuku 就绪但缺 `REQUEST_DELETE_PACKAGES` | [#7 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/7#issuecomment-7236680867) |
| vivo X Fold3 Pro（`V2337A`） | Android 17 · `CP2A.260605.016` | v1.4 | `5.5.0.0` | 需 Root | [#7 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/7#issuecomment-7083565760) |
| vivo Y75s（`V2069BA`） | Android 11 · `RP1A.200720.012` | v1.6 | `5.1.5.2` | 用户受限（未装 Dhizuku） | [Discussion #108](https://github.com/Eynnzerr/TelemetryCleaner/discussions/108) |
| vivo Y100t（`V2314DA`） | Android 13 · `TP1A.220624.014` | v1.4 | `5.2.2.2` | 用户受限 | [#30 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/30#issuecomment-7002735856) |
| vivo Y500（`V2506A`） | Android 16 · `PD2506B_A_16.1.15.0.W10` | v1.3 | `5.4.0.0` | 用户受限 | [#15](https://github.com/Eynnzerr/TelemetryCleaner/issues/15) |

</details>

## 摩托罗拉 / 联想

| 机型 | 系统版本 | 发现组件 | 实测与线索说明 | 来源 |
| --- | --- | --- | --- | --- |
| Moto g100s | 国行（未说明版本） | `com.motorola.regservice`（`2.0.001.0013`，移动 / 电信） | 已提取上传 `RegService.apk`；实测免 Root `adb shell pm disable-user --user 0` 可停用 | [#59](https://github.com/Eynnzerr/TelemetryCleaner/issues/59) · [APK 附件](https://github.com/Eynnzerr/TelemetryCleaner/issues/59#issuecomment-7215700174) · [#118](https://github.com/Eynnzerr/TelemetryCleaner/issues/118) |
| 联想 Y70 新一代（海外对应 motorola edge 70 max） | — | `com.motorola.regservice`（`2.0.001.0027`，移动 / 电信） | 同样预装该组件并已提取上传 APK；反馈插入联通卡时该组件默认处于冻结状态 | [#59 评论](https://github.com/Eynnzerr/TelemetryCleaner/issues/59#issuecomment-7238870989) |

> 补充：两份实机 APK（`2.0.001.0013` / `2.0.001.0027`）的静态拆包分析显示，该包声明 `sharedUserId="android.uid.phone"`（UID 1001）且 `android:persistent="true"`，内部同时集成两套模块：
> - **中国移动 DM（`cn.richinfo.dm` + `com.dmyk.android.telephony`）**：在 `ro.carrier` 为 `cmcc` / `cbncn` 且非 CTA 模式时启动，连接 `https://a.fxltsbl.com`，具备应用列表、使用时长与启动次数（`UsageStatsManager`）、按应用流量（`NetworkStatsManager`）、定位、Wi-Fi、蓝牙及设备/SIM 标识采集能力，并含 `DexClassLoader` 动态加载 `patch.jar` 逻辑；
> - **中国电信自注册（`com.motorola.ctdm`）**：在 `ro.carrier` 为 `ctcn`（或特定机型 `retcn`）时启动，经 `http://zzhc.vnet.cn` 上报双卡/设备/基站/5G JSON，并通过 `10659401` 发送二进制注册短信且实现 `CarrierMessagingService` 拦截回执短信。不含中国联通分支，普通 `retcn` 固件未命中对应运营商属性时默认不触发。

## 努比亚 / 中兴

| 机型 | 系统版本 | 发现组件 | 实测与线索说明 | 来源 |
| --- | --- | --- | --- | --- |
| 努比亚 NX721J（`CN_PQ83A01`） | Nebula AIOS 2.0.15 / Android 16 (`20260917.092859`) | 运营商三项均未预装；发现厂商自有 `com.zte.analytics`、`com.zte.device.state`、`com.zte.zteconfigupdate` | 内置 19 个运营商物理包在 u0/u999 均无；`com.zte.analytics`（UID 1000）本地库实锤采集页面级轨迹、基站 CI/TAC、分卡流量、支付/电商广播与热云归因；采用原生 `pm disable` 子组件方式切断上传并写入 `package-restrictions.xml`，临时 Root 场景下重启无需 Root 保持；`10659401` 核实为天通卫星自注册（`com.android.tt`），本机从未触发 | [努比亚 NX721J 报告](reports/nubia-telemetry-components.md) |

> 注意：`com.zte.analytics` 为系统埋点总线（游戏空间等会绑定其 `DataCollectionService`），且与 OTA 客户端 `com.zte.zdm` 不同，**不建议直接整包卸载**；如需处置请参照上述报告按子组件禁用。
