# MacroDroid Macros (`macros/`)

Import any `.macro` file into **MacroDroid** on Android (`Export/Import` or tap the `.macro` file in a file manager):

- **`CarTripLogger.macro`** — Starts GPSLogger (`immediatestart=true`) on `Device Boot` / `Power Connected`. On `Power Disconnected`, waits up to **2m 15s (`135s`)** for `Power Connected` (so turning off at a <=2-minute traffic light does not split the trip) and only sends `immediatestop=true` if power is still disconnected after the timeout.
- **`BootSplitScreen.macro`** — Triggered by a **MacroDroid Widget Button** (`Widget Button (Green)`) on the home screen; opens **YouTube** (Left) + **Google Maps** (Right) in split screen (configured for Lenovo TB-X605FC Android 10 Recents coordinates, with system rotation already locked to `ROTATION_270`).
- **`YouTubeAutoSkip.macro`** — Automatically clicks YouTube's `Skip` ad button (`com.google.android.youtube:id/skip_ad_button*`) and shows an `"Ad skipped"` floating overlay message.
- **`Breeza_v2.macro`** — Car mode macro (`Breeza v2`) triggered by Widget press or `Maruti Suzuki` Bluetooth connection: enables Wi-Fi, connects `Maruti Suzuki` BT if disconnected, sets Media volume to 100% and auto-brightness, connects `Ancientank` (with fallback to `OnePlus NordCE 5G`), and displays a Car animation + `"Connected"` (or `"No network"`) toast.
- **`Power_off_action_v2.macro`** — Auto-shutdown macro (`Power off action v2`) on `Power Disconnected` (or Yellow Widget): waits 10s (cancels if power returns), disables Keep Awake and turns screen off, then waits up to 30m for `Power Connected` (cancelling immediately and turning screen on if car restarts) before opening the Power Menu and clicking `Power off` → `OK`.
