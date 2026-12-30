报告作者 [@foxdogcmd](https://github.com/foxdogcmd) · 真机提取、JADX 反编译与运行时 SQLite 数据库只读实测（AI 辅助分析与整理）

# 努比亚 NX721J (Nebula AIOS 2.0.15 / Android 16) 遥测与云控组件实测分析报告

本报告基于 **努比亚 NX721J（`CN_PQ83A01`）** 真机，通过 ADB 只读查询、Root 只读提取本地数据库及预置 APK 反编译（JADX 1.5.5）整理，旨在补充本项目在 **努比亚 / 中兴系运营商组件缺口** 以及 **厂商自有敏感数据收集组件（WIP）** 两方面的资料。

核心结论：
1. **内置清单中的 19 个运营商物理包在该机上一个都不存在**（用户 0 与用户 999 应用分身均无，含预留给红魔的 `cn.nubia.register`），预置分区全盘二进制检索也未发现 `CTAutoRegist`、`AutoRegSms`、`UEInfoCheck`、`fxltsbl`、`mobiletools` 等运营商 DM 签名。
2. 但该机预装了 **中兴/努比亚自家的遥测与云控三件套**（`com.zte.analytics`、`com.zte.device.state`、`com.zte.zteconfigupdate`），数据回传目标是 **中兴自有云 `*.ztems.com` 与热云归因 `api-data.nubia.com`**，而非三大运营商 DM 域名。
3. 核心包 `com.zte.analytics` 是 **UID 1000 系统埋点总线**，**不建议整包卸载或整包冻结**；但其 **22 个上传、云控、推送、定时触发与导出配置组件可通过 `pm disable <pkg>/<component>` 单独禁用**，禁用状态由 PMS 写入 `package-restrictions.xml`，**重启后无需 Root 依然生效**（特别适合临时 Root 场景）。

---

## 一、测试环境（仅保留公开型号与固件信息）

| 项目 | 信息 |
| --- | --- |
| 机型型号 | `NX721J`（设备代号 `PQ83A01`，产品型号 `CN_PQ83A01`） |
| 品牌 / 厂商 | nubia / 中兴（ZTE） |
| Android 版本 | Android 16（SDK 36） |
| 系统版本 | Nebula AIOS 2.0.15（`NebulaAIOS2.0.15_NX721J`，Build 增量 `20260917.092859`） |
| 关键特性属性 | `ro.vendor.feature.zte_feature_mindsync_analytics=true`（国行 MindSync 埋点链路） |
| 测试权限 | ADB shell（UID 2000）+ KernelSU 临时 Root（仅用于只读读取 `/data/user_de/0` 数据库和挂载 hosts，**分析完毕后已撤掉对 Root 的依赖**） |
| 已装用户空间 | 用户 0（主空间）、用户 999（应用分身） |

---

## 二、内置清单 19 个物理包扫描结果

对照 `app/src/main/java/com/eynnzerr/telemetrycleaner/data/PackageDirectory.kt` 的全部 19 个物理包逐一执行 `pm list packages -u -f --user 0/999` 并回查 `dumpsys package`（含已卸载残留 `-u` 记录）：

`com.mobiletools.systemhelper`、`com.oppo.ctautoregist`、`com.coloros.regservice`、`com.oplus.olc`、`com.xiaomi.registration`、`com.miui.dmregservice`、`com.xiaomi.security.onetrack`、`com.miui.misightservice`、`com.miui.analytics`、`com.vivo.devicereg`、`com.huawei.android.UEInfoCheck`、`com.huawei.android.AutoRegSms`、`com.huawei.regservice`、`com.hihonor.android.UEInfoCheck`、`com.hihonor.android.AutoRegSms`、`com.hihonor.regservice`、`com.meizu.regservice`、`com.motorola.regservice`、`cn.nubia.register` —— **全部不存在，亦无卸载残留记录**。

此外按关键字检索全机包列表（`reg|register|autoregist|ueinfo|track|onetrack|telemetry|analytics|dm|report`），除下文所列中兴自有组件外，未发现其他运营商入网/自注册应用。

> **对本项目扫描逻辑的意义**：该机安装当前版 TelemetryCleaner 扫描结果会是 0，属于真实情况而非漏扫——它缺的不是运营商 DM 组件，而是尚未纳入清单的**中兴自有遥测与云控组件**。

---

## 三、中兴自有遥测与云控三件套详解

| 包名 | 预置路径 | 版本 (versionCode) | 运行身份与特征 | 是否常驻 |
| --- | --- | --- | --- | --- |
| `com.zte.analytics` | `/system/app/Analytics_ZTE/Analytics_ZTE.apk` | `1.0` (`2`) | **共享 UID 1000 (`android.uid.system`)**；`directBootAware=true`（主要数据在 `/data/user_de/0/`）；桌面图标隐藏 | **是**，运行中被游戏空间（`cn.nubia.gamelauncher`）等系统组件绑定 |
| `com.zte.device.state` | `/system/priv-app/DeviceStateReporter/DeviceStateReporter.apk` | `1.0` (`1`) | `persistent="true"` 持久进程；独立普通 UID（本机 `u0_a280`，SELinux 域为公用的 `platform_app`）；禁止清除用户数据、隐藏图标 | **是**，开机自启，进程常驻 |
| `com.zte.zteconfigupdate` | `/system_ext/priv-app/ZteCloudUpdateProvider_mfv/ZteCloudUpdateProvider_mfv.apk` | `16` (`1`) | 系统特权应用，平时不常驻，由定时或开机触发联网 | 间歇运行（JobScheduler / 开机任务） |

### 1. 遥测中枢：`com.zte.analytics`

#### （1）默认免弹窗授予的高权限
反编译 `AndroidManifest.xml` 与 `dumpsys package` 确认，该包预置即默认授予（`granted=true`）：
- 精确 GPS 定位（`ACCESS_FINE_LOCATION`）、读取电话状态/手机号（`READ_PHONE_STATE`）、读取 SIM 序列号相关能力
- **发送短信（`SEND_SMS`）**、读写通话记录、读写联系人、相机
- **全量应用列表（`QUERY_ALL_PACKAGES`）**、读取账号列表（`GET_ACCOUNTS`）
- 修改系统设置/安全设置（`WRITE_SETTINGS`、`WRITE_SECURE_SETTINGS`）、跨用户/持久分区操作、`BIND_DATA_COLLECTION`（自定义签名权限 `zte.permission.BIND_DATA_COLLECTION` 保护的采集入口）

#### （2）本地数据库实锤的采集内容
由于开启设备保护存储，数据落在 `/data/user_de/0/com.zte.analytics/databases/`（提取后只读解析）：
- `originaldata.db`：提取时体积 **10.3 MB**，主表 `com_zte_analytics` 在约 3 天窗口内已有 **16,978 条事件**（读取时刻仍在实时写入）：
  - `app_foreground`（1,759 次）/ `app_background`（4,189 次）：精确到毫秒的切换时间戳、目标 App 包名、**具体 Activity 类名**（例如微信内部的小程序阅读页 `...MiniQBReaderUI`）、冷/热启动标记、停留时长、网络类型，并**附带蜂窝基站定位参数**：`card_1_ci`（小区 ID）、`card_1_tac`（跟踪区码）、`earfcn`（频点）、`pci`（物理小区 ID）——即便不读 GPS 也能还原粗略移动轨迹。
  - 分 App 流量统计：记录当日各 App 消耗流量字节数、走 SIM1 还是 SIM2、蜂窝还是 Wi-Fi。
  - 应用使用时长排行：各 App 使用时长按秒记录并排序，形成近期高频应用画像。
  - 应用安装快照：另一张表存有 **341 个包名 + 版本号** 的全量应用快照。
  - 系统与性能状态：信号强度变化（2,220 条）、电池充放电/电量变化（2,872 条）、亮屏解锁次数、各 App 掉帧时间点、ANR/崩溃、内核异常重启、夜间后台耗电唤醒锁、蓝牙/Wi-Fi 扫描发起者等。
- `filterdatainternal.db`：约 2.3 MB，存放过滤/聚合后的上报结果数据。
- 其他敏感接收器与 SDK（代码确认）：
  - `PayReceiver`（监听 `zte.intent.action.PAY_SUC`、`zte.intent.action.JD_COMMENT`）：记录**付款来源 App、支付渠道（微信/支付宝/云闪付等）**，收到京东评论广播时打包**商品名称、星级与评论文本**。
  - `RecognitionReceiver`（监听 `TB_RECOG`、`TM_RECOG`、`JD_RECOG` 等广播）：提取淘宝/天猫/京东/拼多多的**商品描述与价格**，并在内存中维护全量已装应用名称和版本表。
  - 内置**热云（ReYun）归因 SDK**（`com.nubia.reyun.sdk.*`），其设备 ID 类型配置为 `imei`，上报服务 `SendDataService`，上传域名 `api-data.nubia.com`（测试环境为 `api-data-test.nubia.com`）。
  - 通知栏监听服务 `NotificationService` 虽在 Manifest 声明，但实测系统 `enabled_notification_listeners` 中**未启用**。

#### （3）回传目标与上传触发方式（代码分析）
- 常规埋点接口：`https://conf.ztems.com/.../saveAnalyticsData`（POST JSON，正文采用 **AES-CTR 加密 + SHA-256 签名**，非明文 HTTP）。
- 部分异常数据接口：`dotdata.ztems.com`。
- 日志与整库上传：`TrackFilterUploadService`（`BIND_JOB_SERVICE`）将原始事件数据库打包上传，请求参数含 `upload_from=OriginalDb`、`fileType=db`，日志上传目标为 `fb.ztems.com`。
- 定时触发：在系统 JobScheduler 中挂有周期约 24 小时的定时任务，配合 `DataAlarmReceiver`（`action.ONE_DAY`）、`DailyReportReceiver`（`DailyReport`）、`loganalyticsuploadReceiver`（`HALF_HOUR`）等定时广播触发。
- **远程日志/整库拉取**：`CloudAnalyticsReceiver` 与 `push.PushReceiver` 接收推送消息（`com.analytics.action.PUSHMESSAGE`），支持 `START_LOG` / `CAPTURE_LOG` / `GET_FILE` 指令——即云端可远程下发指令抓取系统扩展日志并上传。
- 本地落库是否上传**与“用户体验计划”开关无强绑定**：常规链路在国行固件下独立运作。

#### （4）为什么不能整包卸载/冻结
`com.zte.analytics` 是系统通用埋点入口，游戏空间、系统 UI 等预置组件均持有 `zte.permission.BIND_DATA_COLLECTION` 绑定它的 `DataCollectionService`。整包 `pm uninstall --user 0` 或整包 `pm disable-user` 存在导致调用方绑定异常或统计功能失效的风险。**只禁用它负责联网上传/云控/推送的子组件**则不需要动 `DataCollectionService`。

### 2. 硬件异常采集器：`com.zte.device.state`

- **行为**：通过 native 库读取硬件/底层模块异常事件，再绑定 `com.zte.analytics` 的 `DataCollectionService` 写入事件库。实测数据库内已有 **230 条** `device_exception_event` 事件来自它，样本均为**屏下指纹模块指标**（解锁场景、按压耗时如 187ms、指纹图像质量评分等）。
- **无视用户体验开关**：`ZteDeviceExceptionManager` 等代码中，海外分支会检查 `user_exper_permission`（用户体验计划开关）；国行检测到 `ro.vendor.feature.zte_feature_mindsync_analytics=true` 后**直接绕过该开关检查**，无条件上报给 `com.zte.analytics`。
- **保活顽固点（实测）**：由于声明了 `android:persistent="true"`，系统 AMS 在开机时缓存持久应用名单。在当前这次开机中，仅执行 `pm disable-user` + `pm suspend` 后，AMS 仍会每数秒拉起一个 `*PERS*` 空壳进程；**必须同时 `pm disable` 其全部入口组件**，才能让该空壳内托管的服务/Provider 数降为 `0`（`currentHostingComponentTypes=0x0`、CPU 0%）。

### 3. 云端策略下发器：`com.zte.zteconfigupdate`

- 反编译 `CloudUpdateServiceTask` / `CloudUpdateRequestUtils` 确认：联网请求 `conf.ztems.com` 拉取云端配置表，请求参数中包含 **`encryptIMEI`（IMEI 的 SHA-256 哈希）**、机型与系统版本、`getRequestToken` 等字段。
- 拉下来的策略通过 Provider（`com.zte.zteconfigupdate`）开放给 `com.zte.analytics` 读取。也就是说，**中兴云端无需推送系统 OTA，就能远程动态开启/调整这台手机的埋点采集项、日志白名单或游戏状态监控开关**。
- 单独冻结该包不影响日常系统 OTA（OTA 由 `com.zte.zdm` 负责）。

---

## 四、易混淆包与 `10659401` 号码澄清（避免误伤/误判）

1. **`10659401` 不在普通电信组件里，而在天通卫星模块**：
   - 在 `/system`、`/system_ext`、`/product`、`/vendor` 全分区对预置 APK/JAR 做二进制字符串检索，`10659401` 仅命中 `/system_ext/framework/subsys-service.jar` 的 **`com.android.tt.RpcControllerService`**（`com.android.tt` = 天通卫星通信模块）。
   - 核实代码：只有当开启天通卫星功能、连接卫星网络且换卡或系统版本变化时，才会向 `10659401` 发送含**机型、IMEI、IMSI、系统版本**的注册短信。
   - 实机状态核实：`settings get global tt_sms_selfreg_enable`、`sms_selfreg_saved_version`、`sms_selfreg_failed_imsi` 三项均为 `null`，**从未触发过**。它不是地面电信卡的 `CTAutoRegist` / `AutoRegSms`（这两个包本机均不存在）。
2. **`com.zte.zdm` 是 OTA 升级客户端，不是 DM 遥测**：
   - 位于 `/system/priv-app/dm_mfv/dm_mfv.apk`（版本 `WNJ.FOTA.16.0.000.000.2609151707`），运行 `ZdmService` 与 `DataConnectivityJobService`（约 15–20 分钟一次网络 Job），连接 `dm.ztems.com` / `dmeu.ztems.com`。
   - 权限很高（电话状态、包列表、Recovery 重启等），但代码职能为 FOTA 固件升级，**未发现上传应用使用画像的证据**；分析 `com.zte.analytics` 时切勿因域名同根而误伤 `dm.ztems.com`（本方案保留 OTA 域名不封）。
3. **`com.qualcomm.qti.services.systemhelper` 是高通的系统服务**，名字与联通 `com.mobiletools.systemhelper` 相似，毫无关系，不可清理。
4. `com.zte.retrieve`（手机找回）具备后台推送与定位权限，属找回功能正常组成部分。

---

## 五、实测处置方案与「免 Root 重启保持」验证记录

### 1. 失败的常规做法（避坑记录）
- **`pm revoke ... android.permission.INTERNET`**：直接抛 `SecurityException: ... is not a changeable permission type`，普通权限不可通过运行时授权撤销。
- **iptables 按 UID 1000 封网**：`com.zte.analytics` 共享 `android.uid.system`，封 UID 1000 会把整个安卓系统（含设置、系统更新、SystemUI 网络请求）断网，严禁使用。
- **仅 `pm disable-user` / `pm suspend` 冻结 `com.zte.device.state`**：因 `*PERS*` 持久进程机制，当前开机会被 AMS 反复拉起。

### 2. 最终采用的「原生组件禁用」方案（不依赖 Root 持久生效）

原理：组件级 `pm disable 包名/类名` 与包级 `disable-user`/`suspend` 全部由 PMS 写入 `/data/system/users/0/package-restrictions.xml`（已直接 `grep` 磁盘 XML 确认写入）。**下次开机时 PMS 在无 Root 状态下自动恢复这些禁用态**。

#### （1）`com.zte.zteconfigupdate`
- `pm disable-user --user 0` + `pm suspend --user 0`（包级 `enabled="3"`、`suspended="true"`，已确认写入 XML）。

#### （2）`com.zte.device.state`
- 包级：`pm disable-user --user 0` + `pm suspend --user 0`。
- 组件级（5 个全部禁用）：
  ```sh
  for c in \
    com.zte.device.state.ZteDeviceExceptionService \
    com.zte.device.state.BootCompletedBroadcastReceiver \
    com.zte.device.state.MainActivity \
    androidx.startup.InitializationProvider \
    androidx.profileinstaller.ProfileInstallReceiver
  do
    pm disable "com.zte.device.state/$c"
  done
  pm disable-user --user 0 com.zte.device.state
  pm suspend --user 0 com.zte.device.state
  ```

#### （3）`com.zte.analytics`（保留 `DataCollectionService`，禁用以下 22 个不重复联网/云控/定时/导出配置组件）

以下命令在具备 Root 或 root 权限的 shell 环境执行（22 = 上传任务 9 + 云控与推送 6 + 定时广播 4 + 配置 Provider 3）：

```sh
for c in \
  com.nubia.reyun.sdk.SendDataService \
  com.zte.analytics.loganalyticsupload.LogUploadService \
  com.zte.analytics.datacollection.UploadLogJob \
  com.zte.analytics.loganalyticsupload.loganalyticsUploadJob \
  com.zte.analytics.datacollection.PeriodicWork \
  com.zte.analytics.datacollection.StandyByWork \
  com.zte.analytics.trackcenter.trackfilterProcess.TrackFilterUploadService \
  com.zte.analytics.datacollection.TrackVersionSummaryService \
  com.zte.analytics.datacollection.CloudAnalyticsCheckService \
  cn.nubia.neopush.sdk.MessageHandleService \
  cn.nubia.neopush.sdk.PushMessageHandler \
  com.zte.analytics.datacollection.CloudAnalyticsReceiver \
  com.zte.analytics.push.PushReceiver \
  com.zte.analytics.loganalyticsupload.loganalyticsuploadReceiver \
  com.zte.analytics.push.nubia.MyPushMessageReceiver \
  com.zte.analytics.datacollection.DataAlarmReceiver \
  com.zte.analytics.trackcenter.DailyReportReceiver \
  'com.zte.analytics.util.TrackAlarm$TrackAlarmBroadcastReceiver' \
  com.zte.analytics.datacollection.BootReceiver \
  com.zte.analytics.datacollection.CloudUpdateProvider \
  com.zte.analytics.datacollection.ExternalProvider \
  com.zte.analytics.analyticsConfig.db.AnalyticsConfigProvider
do
  pm disable "com.zte.analytics/$c"
done
am force-stop com.zte.analytics
```

- 禁用后执行 `am force-stop com.zte.analytics` 清理旧进程，并等待约 12 秒让 PMS 防抖写入 `package-restrictions.xml`（随后 `sync`）。实测 `dumpsys package` 的 `disabledComponents` 列表与磁盘 XML `<disabled-components>` 的 22 个 `<item>` 完全一致。

#### （4）当前会话内的附加网络层（仅临时 Root 期间有效，重启自动失效）
- 对 `com.zte.device.state` 当时的独立 UID 加了 `iptables -I OUTPUT 1 -m owner --uid-owner 10280 -j DROP`（IPv4/IPv6 各一条，仅针对该独立 UID，不误伤其他应用）。
- 用全局挂载命名空间 `mount --bind` 自定义 hosts 到 `/system/etc/hosts`，仅将 `conf.ztems.com`、`dotdata.ztems.com`、`fb.ztems.com`、`api-data.nubia.com`、`api-data-test.nubia.com` 指向 `127.0.0.1` / `::1`；保留 `dm.ztems.com`（OTA）与 `push-route.nubia.com`（努比亚推送通道）。
- 验证：`ping` 上述 5 个域名全部返回 `127.0.0.1`，外网对照域名正常解析。下次重启后这两层自动消失，由 PMS 组件禁用单独接管。

### 3. 局限性与诚实声明
- 未对整机做重启后实测（重启会丢失临时 Root，但 PMS 原生禁用记录不依赖 Root，已通过磁盘 XML 与 AOSP 加载机制确认）。
- 上传正文做了 AES-CTR 加密，本报告的“上传内容”结论来自**反编译字段构造代码 + 本地待上传数据库实表内容交叉比对**，未解密抓包流量。
- 因保留 `DataCollectionService` 供系统应用绑定，本地 SQLite 数据库仍可能继续追加埋点记录，但负责上传的全部 JobService/Service 与触发广播/接收器均已禁用。

---

## 六、对 TelemetryCleaner 的收录与检测建议

1. **努比亚运营商包扫描**：NX721J 上 `cn.nubia.register` 确实不存在（README 表格注明它是“初代红魔”包名，建议维持原样，不要因 NX721J 未检出而标为已卸载验证）；用户报告 0 检出时可参考本报告判断是否为“未预装”而非“卸载后复活”。
2. **可选的「厂商自有敏感数据收集组件」新增候选**（对应 README WIP 第 2 项）：
   - `com.zte.device.state`：纯采集上报包，卸载或禁用风险相对低（停掉硬件异常/指纹指标上报，不影响指纹解锁功能本身——采集的是耗时/质量评分遥测）。
   - `com.zte.analytics`：**不建议作为整包卸载项直接放入普通一键卸载列表**（共享 UID 1000 且是系统埋点总线）。如果收录，建议标记为**高风险/高级选项，或仅提供「按组件禁用联网上传能力」的专用策略**（即本文第五节第 2（3）条的 22 个组件禁用方案）。
   - `com.zte.zteconfigupdate`：云控策略下发器，与 OTA 分离，冻结后不影响系统固件升级（`com.zte.zdm` 保留）。
