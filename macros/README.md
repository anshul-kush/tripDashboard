# MacroDroid Macros (`macros/`)

Import any `.macro` file into **MacroDroid** on Android (`Export/Import` or tap the `.macro` file in a file manager):

- **`CarTripLogger.macro`** — Starts GPSLogger (`immediatestart=true`) on `Device Boot` / `Power Connected`. On `Power Disconnected`, waits up to **2m 15s (`135s`)** for `Power Connected` (so turning off at a <=2-minute traffic light does not split the trip) and only sends `immediatestop=true` if power is still disconnected after the timeout.
- **`BootSplitScreen.macro`** — On `Device Boot`, sets `Sensor Landscape` and opens **YouTube** (Left) + **Google Maps** (Right) in split screen (configured for Lenovo TB-X605FC Android 10 Recents coordinates).
- **`YouTubeAutoSkip.macro`** — Automatically clicks YouTube's `Skip` ad button (`com.google.android.youtube:id/skip_ad_button*`) and shows an `"Ad skipped"` floating overlay message.
