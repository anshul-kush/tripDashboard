# MacroDroid Macros (`macros/`)

Import any `.macro` file into **MacroDroid** on Android (`Export/Import` or tap the `.macro` file in a file manager). See [FLOWCHARTS.md](./FLOWCHARTS.md) for full branching diagrams of every macro.

- **`Breeza.macro`** (`Auto & Vehicles`) — Unified car mode macro triggered by Widget Button, `Maruti Suzuki` Bluetooth connect, or `Maruti Suzuki` Bluetooth disconnect: sets Wi-Fi, connects `Maruti Suzuki` BT, sets volume/brightness, enables `Keep Device Awake` (constrained to `External Power Connected`), and disables `Keep Awake` on BT disconnect.
- **`PowerOffActionV2.macro`** (`Device Configuration`) — Unified power & screen manager (`Power off action v2`) combining `Power Connected` (`Screen On`, `30m` timeout, `Keep Awake`), `Power Disconnected` (`10s` screen-off notice + `20m` silent shutdown), and `Screen On` on battery (`30s` timeout + `5m` inactivity loop).
- **`CarTripLogger.macro`** (`Auto & Vehicles`, legacy/optional) — Older GPSLogger `START`/`STOP` macro (no longer needed when using `TripDashboard` v1.6's built-in `TripLoggerService`).
- **`BootSplitScreen.macro`** (`Maps & Navigation`) — Triggered by a **MacroDroid Widget Button** (`Widget Button (Green)`, `YT + Maps`) on the home screen; opens **YouTube** (Left) + **Google Maps** (Right) in split screen using non-alarm UI pauses.
- **`YouTubeAutoSkip.macro`** (`Video`) — Automatically clicks YouTube's `Skip` ad button (`com.google.android.youtube:id/skip_ad_button*`) with an **exact-match** `"Skip"` fallback (avoids mis-tapping titles/comments containing `"Skip"`), uses a non-alarm 1s debounce pause, and shows an `"Ad skipped"` floating overlay message.
- **`ScreenOnCharging.macro`** (`Device Configuration`) — On `Power Connected`, turns screen on, sets 30m timeout, enables permanent Keep Awake, and cancels any running `Power off action v2` countdown (matched by name and GUID).
- **`Standby.macro`** (`Device Configuration`) — Widget-triggered standby helper: opens Power Menu, waits 8s, sets brightness to 22% (auto-brightness OFF), and turns screen off (which triggers `Power off action v2`'s 30m inactivity timer).
- **`BT_Disconnected.macro`** (`Auto & Vehicles`) — On `Maruti Suzuki` Bluetooth disconnect, disables Keep Awake.
