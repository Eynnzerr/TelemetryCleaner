# TelemetryCleaner

[简体中文](README.md) · **English**

> [!IMPORTANT]
> **The official TelemetryCleaner app will always be free, with no ads, paid features, or donation prompts.** We have never authorized anyone to collect money on our behalf.
> A third-party version adds donation prompts and analytics. Download the official APK from [GitHub Releases](https://github.com/Eynnzerr/TelemetryCleaner/releases/latest) and verify its source before granting Shizuku, Dhizuku, or root access. [Read the official announcement in Chinese](https://github.com/Eynnzerr/TelemetryCleaner/discussions/149).

<details>
<summary>Verify the official APK and signing certificate</summary>

The official package name is `com.eynnzerr.telemetrycleaner`. Compare the SHA-256 fingerprint of the signing certificate with the value below.

```text
1ba42519397788d5c86d983f5316786e3983d5da5853631673ca092b46714d35
```

Run [apksigner from the Android SDK](https://developer.android.com/tools/apksigner) on your computer. Replace the example filename with the name of the APK you downloaded.

```sh
apksigner verify --verbose --print-certs TelemetryCleaner-v1.7.apk
```

Check that the output includes `Verifies` and `Number of signers: 1`, and that `Signer #1 certificate SHA-256 digest` exactly matches the fingerprint above. To verify the **SHA-256 hash of the APK file**, compare it with the file hash on the [release page for that version](https://github.com/Eynnzerr/TelemetryCleaner/releases). The file hash changes with each release.

</details>

> Carriers may legitimately need to collect data to connect devices to their networks, register them automatically, maintain the network, and troubleshoot problems. This project is for educational purposes only. It explores how Android manages system packages.

TelemetryCleaner detects carrier components bundled with Android firmware for mainland China. For each user space, you can see which components are installed, review their permissions, and uninstall or restore them.

<p>
  <img src="docs/screenshots/home.png" alt="Home screen showing the Shizuku connection status and detected carrier components" width="235">
  <img src="docs/screenshots/permissions.png" alt="Permissions requested by SystemHelper and their grant status in the main space" width="235">
  <img src="docs/screenshots/catalogue.png" alt="Component directory listing package names by manufacturer" width="235">
</p>

Pull requests are welcome. Here are a few ways to contribute.

1. If you find a component missing from the list, add the manufacturer, carrier, and package name to `README.md`.
2. Add a test report or an analysis of a component to `docs/`. AI-generated reports are welcome as long as you verify the findings.
3. ~~Help add support for uninstalling more components without root, including China Telecom and China Mobile components on some vivo devices.~~
4. Share feedback, test results, or suggestions in [Discussions](https://github.com/Eynnzerr/TelemetryCleaner/discussions) or [Issues](https://github.com/Eynnzerr/TelemetryCleaner/issues).

## Background

Some Chinese manufacturers bundle carrier device management components such as `SystemHelper` and `RegService` with their Android firmware for mainland China. These components periodically collect data in the background without notifying you. They have no launcher icon, and standard Android settings don't let you revoke their permissions or uninstall them.

A [WiSec 2023 study](https://www.scss.tcd.ie/Doug.Leith/pubs/wisecfp034-liu.pdf#page=7) measured network traffic on devices sold in mainland China. The researchers observed carrier components transmitting data on some of the devices they tested. On the Xiaomi and ColorOS devices in the study, China Mobile components sent lists of installed apps.

On my own OPPO phone, I observed `SystemHelper` reading location data, device and SIM identifiers, and the list of installed apps. It also measured network usage by app and then uploaded data to a cloud server. See the [AI-generated analysis of SystemHelper's code and permissions](docs/reports/oppo-telemetry-components.md) (in Chinese).

## How it works

TelemetryCleaner requires **Android 9 (API level 28) or later**. It uses Shizuku by default. On a rooted device, you can select **Use Root** on the home screen. You can also switch methods under **Settings → Access method**. After a scan, you can select user spaces, review component permissions, and manage multiple components at once.

### Access methods

- **Shizuku** ([Repository](https://github.com/RikkaApps/Shizuku) · [Download](https://github.com/RikkaApps/Shizuku/releases/latest)) — Follow the [Shizuku setup guide](https://shizuku.rikka.app/guide/setup/) to start the service via ADB, then return to TelemetryCleaner and grant access. On Android 11 and later, you can also start Shizuku using wireless debugging.
- **Dhizuku enhancement** ([Repository](https://github.com/iamr0s/Dhizuku) · [Download](https://github.com/iamr0s/Dhizuku/releases/latest)) — This optional feature works alongside Shizuku. Install Dhizuku, activate it as the device owner, and grant TelemetryCleaner access. Then enable **Dhizuku enhancement** under **Settings → Access method**. If the firmware blocks Shizuku (UID 2000), TelemetryCleaner can automatically retry through Dhizuku using `PackageInstaller` or `DevicePolicyManager`. This works only in the main space (user 0). See the [Dhizuku bridge implementation](app/src/main/java/com/eynnzerr/telemetrycleaner/data/packagemanager/DhizukuBridge.kt).
- **Root** — Grant Telemetry Cleaner root access in your root manager, then select **Connect to Root** on the home screen. Scans, uninstalls, restores, and automatic cleanup all run through the root session. You don't need to install Shizuku.
- **ADB (Wireless debugging)** — No Shizuku and no extra computer: choose **ADB** under **Settings → Access method**, turn on this phone's Wireless debugging, and pair once with the 6-digit code. The app generates its own key, discovers ports over mDNS, and keeps/re-establishes the connection. Wireless debugging can be turned off after pairing (the app adopts an existing fixed port, or picks a free port in 40000–49999; a port can also be set in the pairing sheet). [ADB backend implementation](app/src/main/java/com/eynnzerr/telemetrycleaner/data/packagemanager/adb/)

### How TelemetryCleaner uninstalls components

When started via ADB, Shizuku forwards Binder calls as the Android shell user. TelemetryCleaner talks directly to Android's package manager service, avoiding restrictions that some firmware versions apply to the `pm` command-line tool. The service still checks permissions and package state on the device. See the [Binder implementation](app/src/main/java/com/eynnzerr/telemetrycleaner/data/packagemanager/PackageBinder.kt).

Some firmware versions reject commands to uninstall system apps with errors such as `Failure [only root can delete system app for a particular user]`. In Shizuku mode, TelemetryCleaner can [retry once via `app_process`](app/src/main/java/com/eynnzerr/telemetrycleaner/data/packagemanager/PackageFallback.kt) by calling `IPackageManager.deletePackageAsUser`.

If the firmware still blocks the shell user and **Dhizuku enhancement** is on, TelemetryCleaner retries through the device owner. The request reaches Android's PackageManagerService (PMS) as UID 1000 with the `DELETE_SYSTEM_APP` flag. TelemetryCleaner checks the package state again to confirm the outcome. If the operation fails, the results screen shows the original system error.

The ADB backend shares the same scan, permission, restore, and automatic-cleanup flow. Freezing keeps the existing `disable-user` behavior; when command-layer uninstall is refused it starts the same `app_process` helper through the ADB shell; failure diagnostics use the same bounded log query. These fallbacks are enabled only for the ADB backend and leave Shizuku, Root, and Dhizuku capabilities unchanged.

When no access method has been chosen yet, the app selects one on launch in this order: paired local ADB, installed Shizuku, usable Root, then local ADB as the default. A manual choice is saved. Settings lists Local ADB, Shizuku, and Root in that order.

### Limitations on protected components

**Shizuku alone (UID 2000) cannot uninstall or disable protected components** such as `com.vivo.devicereg` on vivo's OriginOS and `com.oplus.olc` on ColorOS. To uninstall them without root, you must activate Dhizuku as the device owner and turn on **Settings → Access method → Dhizuku enhancement**. This option only works in the main space (user 0) and does not support disabling components. You can also use root.

On unrooted devices, testers successfully used Dhizuku to uninstall `com.oplus.olc` on ColorOS 16 and 17, as well as `com.vivo.devicereg` on vivo and iQOO phones. See the [analysis of OLC uninstall protection](docs/reports/oplus-olc-protection.md) and [device test reports and user feedback](docs/user-feedback.md) (both in Chinese).

### Restoring components and automatic cleanup

Uninstalling a component **clears its data in each selected space**. To restore the component, TelemetryCleaner uses the APK retained by the system.

Automatic cleanup is off by default. Once enabled, it checks the selected spaces at the interval you set. If a system component you manually uninstalled with TelemetryCleaner returns to the same space, the app uninstalls it again.

In Root mode, automatic cleanup pauses if the device restarts or the app process exits. Select **Connect to Root** on the home screen to resume it.

## Built-in carrier components

The table includes results from my own tests and community reports. For entries marked “Unverified,” I haven't been able to test removal on a device from that manufacturer.

| Manufacturer | Carrier | Package name | Uninstall status |
| --- | --- | --- | --- |
| Multiple manufacturers | China Unicom | `com.mobiletools.systemhelper` | Verified |
| OPPO / OnePlus / realme | China Telecom | `com.oppo.ctautoregist` | Verified |
| OPPO / OnePlus / realme | China Mobile | `com.coloros.regservice` | Verified |
| Xiaomi / Redmi / POCO | China Telecom | `com.xiaomi.registration` | Verified |
| Xiaomi / Redmi / POCO | China Mobile | `com.miui.dmregservice` | Verified |
| vivo | China Mobile / China Telecom | `com.vivo.devicereg` | Verified (requires Dhizuku enhancement or root) |
| Huawei / older Honor devices | China Telecom / China Unicom (data) | `com.huawei.android.UEInfoCheck` | Verified |
| Huawei / older Honor devices | China Telecom (SMS) | `com.huawei.android.AutoRegSms` | Verified |
| Huawei | China Mobile | `com.huawei.regservice` | Verified |
| Honor | China Telecom / China Unicom (data) | `com.hihonor.android.UEInfoCheck` | Verified |
| Honor | China Telecom (SMS) | `com.hihonor.android.AutoRegSms` | Verified |
| Honor | China Mobile | `com.hihonor.regservice` | Verified |
| Meizu / Flyme | China Mobile | `com.meizu.regservice` | Verified |
| Motorola / Lenovo | China Mobile / China Telecom | `com.motorola.regservice` | Unverified (package identified by APK analysis) |
| Original REDMAGIC | China Telecom | `cn.nubia.register` | Unverified |

I've personally verified removal only for SystemHelper and the OPPO components. Community members have reported successful uninstalls on Xiaomi, Huawei, Honor, vivo, iQOO, Samsung, and other devices. Uninstall components at your own risk.

See [device test reports and user feedback](docs/user-feedback.md) (in Chinese) for results and known issues by model. Share your own results, ask questions, or discuss features in [Discussions](https://github.com/Eynnzerr/TelemetryCleaner/discussions). To report a bug or suggest a missing package, open an [issue](https://github.com/Eynnzerr/TelemetryCleaner/issues). Please include your device model, OS version, package name, and what happened.

## Work in progress

- [ ] Collect package names for carrier telemetry components on Nubia and Meizu devices and on Samsung models sold in mainland China.
- [ ] Add optional detection for more components, including manufacturers' own services that collect sensitive data.
- [x] Add optional Dhizuku support to uninstall protected components without root using device owner privileges.

## Acknowledgments

TelemetryCleaner relies on these open source projects to work without root. Thanks to their authors and maintainers.

- **[Shizuku](https://github.com/RikkaApps/Shizuku)** ([Download](https://github.com/RikkaApps/Shizuku/releases/latest) · [Shizuku-API](https://github.com/RikkaApps/Shizuku-API) · [Setup guide](https://shizuku.rikka.app/guide/setup/)) — Proxies Binder calls without root using ADB or wireless debugging.
- **[Dhizuku](https://github.com/iamr0s/Dhizuku)** ([Download](https://github.com/iamr0s/Dhizuku/releases/latest) · [Dhizuku-API](https://github.com/iamr0s/Dhizuku-API)) — Shares device owner privileges so TelemetryCleaner can uninstall protected components in the main space.

<a href="https://www.star-history.com/?repos=Eynnzerr%2FTelemetryCleaner&amp;type=date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=eynnzerr%2Ftelemetrycleaner&amp;type=date&amp;theme=dark">
    <img src="https://api.star-history.com/chart?repos=eynnzerr%2Ftelemetrycleaner&amp;type=date" alt="TelemetryCleaner's GitHub star history">
  </picture>
</a>
