# ADB (Wireless debugging) access backend

TelemetryCleaner can use this phone's own Android 11+ Wireless debugging as a
third access method, without Shizuku, Root, a PC, or another device.

## Flow

1. Choose **Local ADB** under **Settings → Access method** and open **Pair phone ADB**.
2. Recommended: tap **Enter code from notification**. The app posts a high-importance
   notification, opens the system Wireless debugging page, discovers
   `_adb-tls-pairing._tcp` over mDNS, and adds a notification action with a
   `RemoteInput` pairing-code field. Turn on Wireless debugging, tap
   **Pair device with pairing code**, pull down the notification shade and use
   **Enter pairing code** in the single TelemetryCleaner pairing notification,
   then send the 6-digit code. The prompt is one plain notification with one
   `RemoteInput` action and an expanded `BigTextStyle` view (the larger card
   with the full explanation); tapping the action makes SystemUI insert its inline text field
   and send button in that same card. Android's public notification API has no
   persistent editable field: SystemUI owns the reply input and only reveals it
   after the reply action is tapped. Notification shades that keep actions on
   the collapsed card may require one expand gesture first (generic hint in the
   dialog steps). The phone can stay on the system pairing screen the whole
   time; TelemetryCleaner does not need to be floating or in split screen.
   A rejected or expired code keeps the notification's input action for another
   attempt; search timeouts and other failures offer a retry action. The success
   notification returns to the app.
3. Manual fallback: enter the 6-digit code in the pairing dialog. That path still
   needs the system pairing dialog kept visible (split screen or a floating window).
   In both paths the app performs SPAKE2 pairing over TLS 1.3 and stores its own
   per-install RSA key.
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
- The local ADB backend is Android 11+ only (Wireless debugging did not exist on
  Android 9/10). On lower versions it is hidden from Settings and the home card,
  refused by the session manager, and a saved ADB preference is ignored. Auto
  selection then falls back to Shizuku (or an already usable Root session), and
  a missing Shizuku leads to the existing Shizuku setup flow.
- Settings orders the available choices as Local ADB, Shizuku, Root (without
  Local ADB below Android 11). The home status card keeps the original
  one-primary + one-alternative button row instead of wrapping three backends
  into a second line: Shizuku and Root keep their upstream cross shortcuts, and
  a selected Local ADB offers a Shizuku shortcut. All available backends remain
  selectable in Settings. When local ADB needs pairing, its setup action
  replaces Retry.

## Known limits

- The fixed legacy port is not persistent across a reboot without root;
  after a reboot, turn on Wireless debugging once more. Pairing is not lost.
- Only one legacy fixed port can exist at a time on adbd. Automatic mode
  adopts an existing listener instead of restarting adbd, so other tools that
  already maintain a fixed port are not fought over. A manual port switches
  adbd and may conflict with such tools.
- Some ROMs block protected components even for the shell user; Dhizuku or
  Root may still be required for them.
- The pairing prompt is a single plain notification on a high-importance,
  high-priority channel with only one **Enter pairing code** action (no "stop"
  action and no conversation/grouped layout, which would look like two stacked
  notifications and add an extra expand step). Tapping that action is the
  platform handoff to SystemUI's inline `RemoteInputView`; apps cannot pre-open
  it or embed a live editable field in a notification. Android also has no
  public API to force a fresh notification to stay expanded in the shade:
  Do Not Disturb or a user-disabled heads-up setting suppresses the heads-up
  popup, and a collapsed card exposes its action after expanding. The dialog
  steps carry the generic "expand the notification if the button is not
  visible" hint; no vendor-specific instructions or custom layouts are used.
- The pairing dialog itself is scrollable and keeps its actions in one row (Close
  and manual Pair and connect); opening it while already connected no longer
  dismisses it immediately, so the status and fixed-port field stay reachable.
- The `app_process` helper runs from the installed TelemetryCleaner APK, so
  this fallback applies to the local ADB backend.

## Attribution

The Java ADB protocol sources under
`app/src/main/java/com/eynnzerr/telemetrycleaner/data/packagemanager/adb/`
(`Spake2.java`, `AdbClient.java`, `AdbPairClient.java`) are adapted from
[xswl369/android-wireless-debug](https://github.com/xswl369/android-wireless-debug)
and AOSP `packages/modules/adb`, both under Apache License 2.0. Their file
headers retain that attribution.
