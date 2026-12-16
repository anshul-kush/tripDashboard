# MacroDroid Macros (`macros/`)

Import any `.macro` file into **MacroDroid** on Android (`Export/Import` or tap the `.macro` file in a file manager):

- **`CarTripLogger.macro`** — Starts GPSLogger (`immediatestart=true`) on `Device Boot` / `Power Connected`. On `Power Disconnected`, waits up to **2m 15s (`135s`)** for `Power Connected` (so turning off at a <=2-minute traffic light does not split the trip) and only sends `immediatestop=true` if power is still disconnected after the timeout.
- **`BootSplitScreen.macro`** — Triggered by a **MacroDroid Widget Button** (`Widget Button (Green)`) on the home screen; opens **YouTube** (Left) + **Google Maps** (Right) in split screen (configured for Lenovo TB-X605FC Android 10 Recents coordinates, with system rotation already locked to `ROTATION_270`).
- **`BootReverseLandscape.macro`** — On `Device Boot`, waits `5s` and applies `Force Screen Rotation` (`Force Landscape 180` / Reverse Landscape) so all apps start in 180° landscape.
- **`YouTubeAutoSkip.macro`** — Automatically clicks YouTube's `Skip` ad button (`com.google.android.youtube:id/skip_ad_button*`) and shows an `"Ad skipped"` floating overlay message.
