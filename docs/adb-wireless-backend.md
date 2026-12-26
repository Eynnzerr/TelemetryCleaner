# ADB (Wireless debugging) access backend

TelemetryCleaner can use this phone's own Android 11+ Wireless debugging as a
third access method, without Shizuku, Root, a PC, or another device.

## Flow

1. Choose **ADB** under **Settings → Access method** and open **Pair phone ADB**.
2. Turn on Wireless debugging and use **Pair device with pairing code**.
3. Enter the 6-digit code. The app discovers the pairing service over mDNS,
   performs SPAKE2 pairing over TLS 1.3, and stores its own per-install RSA key.
4. Pairing persists in adbd. Later connections use a legacy fixed TCP port
   when one is already active, or switch adbd to a free port in 40000–49999.
   The port can be set manually; blank means automatic.
5. On Android 17+ the app requests `ACCESS_LOCAL_NETWORK` for mDNS and local
   socket access.

## Feature parity and fallbacks (ADB backend only)

- Scans, user spaces, permission pages, restore and automatic cleanup reuse the
  existing package command layer.
- Freeze uses the existing `cmd package disable-user`; no `pm suspend` fallback
  is used.
- Uninstall retries through the existing `app_process` helper
  (`PackageUninstaller`), launched by the ADB shell with the installed APK's
  classpath. This bypasses command-line checks only; system-service permission
  checks still apply.
- Failure diagnostics run the same bounded `logcat` query through the shell.
- Shizuku, Root and Dhizuku operations keep their existing behavior.

## Access selection

- Without a saved user choice, launch probes paired local ADB, installed
  Shizuku, usable Root, then falls back to local ADB for pairing.
- Root probing is limited to a foreground process so a boot-time service does
  not trigger a root-manager prompt. A manually selected backend is persisted.
- Settings orders the choices as Local ADB, Shizuku, Root. Before a backend is
  ready, the home card exposes the other backends in the same order; when local
  ADB needs pairing, its setup action replaces Retry.

## Known limits

- The fixed legacy port is not persistent across a reboot without root;
  after a reboot, turn on Wireless debugging once more. Pairing is not lost.
- Only one legacy fixed port can exist at a time on adbd. Automatic mode
  adopts an existing listener instead of restarting adbd, so other tools that
  already maintain a fixed port are not fought over. A manual port switches
  adbd and may conflict with such tools.
- Some ROMs block protected components even for the shell user; Dhizuku or
  Root may still be required for them.
- The `app_process` helper runs from the installed TelemetryCleaner APK, so
  this fallback applies to the local ADB backend.

## Attribution

The Java ADB protocol sources under
`app/src/main/java/com/eynnzerr/telemetrycleaner/data/packagemanager/adb/`
(`Spake2.java`, `AdbClient.java`, `AdbPairClient.java`) are adapted from
[xswl369/android-wireless-debug](https://github.com/xswl369/android-wireless-debug)
and AOSP `packages/modules/adb`, both under Apache License 2.0. Their file
headers retain that attribution.
