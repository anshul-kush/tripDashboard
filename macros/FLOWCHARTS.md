# Tablet MacroDroid Automation — Complete Flow Diagrams

This document maps the updated state of all active MacroDroid macros backed up in `macros/`, including triggers, `If / Else` branches, timeouts, fallbacks, and cross-macro interactions.

---

## 1. System-Wide Trigger & Interaction Map

```mermaid
flowchart LR
    subgraph Hardware["Hardware & OS Events"]
        BOOT["Device Boot"]
        PWR_ON["Power Connected"]
        PWR_OFF["Power Disconnected"]
        SCR_OFF["Screen Off (any reason)"]
        BT_ON["BT: Maruti Suzuki Connected"]
        BT_OFF["BT: Maruti Suzuki Disconnected"]
        YT_APP["YouTube App Open / Close / Skip Ad"]
    end

    subgraph Widgets["Home Screen Widgets"]
        W_BLUE["Widget Button (Blue: Breeza)"]
        W_YELLOW["Widget Button (Yellow)"]
        W_GRAY["Widget Button (Standby)"]
        W_GREEN["Widget Button (Green: YT + Maps)"]
    end

    BOOT --> CTL["Car Trip Logger (15s boot / 135s grace)"]
    PWR_ON --> CTL
    PWR_ON --> SOC["ScreenOnCharging"]
    SOC -->|"Cancel Macro (by name & GUID)"| POAV2["Power off action v2"]

    PWR_OFF --> CTL
    PWR_OFF --> POAV2
    W_YELLOW --> POAV2
    SCR_OFF --> POAV2

    BT_ON --> BV2["Breeza v2"]
    W_BLUE --> BV2
    BT_OFF --> BTD["BT Disconnected (Keep Awake OFF)"]

    W_GRAY --> STB["Standby"]
    W_GREEN --> BSS["Boot Split Screen YouTube Maps"]

    YT_APP --> YAS["YouTube Auto Skip"]
```

---

## 2. `Breeza v2` (`Auto & Vehicles`)

```mermaid
flowchart TD
    T1(["Trigger: Widget Button (Blue: Breeza)"]) --> START["Show Edge Light (5s, Red/Green)"]
    T2(["Trigger: BT Connected (Maruti Suzuki)"]) --> START

    START --> SCR["Screen On"]
    SCR --> WIFI_ON["Enable Wi-Fi"]
    WIFI_ON --> W2["Pause 2s (non-alarm, radio init)"]
    W2 --> BT_CHK{"Bluetooth: Maruti Suzuki\nNot Connected?"}

    BT_CHK -- "Yes" --> BT_CONN["Connect Audio Device\n(Maruti Suzuki)"]
    BT_CHK -- "No (Already Connected)" --> VOL
    BT_CONN --> VOL["Set Volume:\nMedia = 100%, Stream 6 = 100%"]

    VOL --> TIME_CHK{"Time of Day:\n18:00 - 06:00?"}
    TIME_CHK -- "Yes (Night)" --> BRI_25["Set Brightness: 25%\n(Auto-Brightness OFF)"]
    TIME_CHK -- "No (Day)" --> BRI_100["Set Brightness: 100%\n(Auto-Brightness OFF)"]

    BRI_25 --> NET_CHK1{"Wi-Fi: Any Network\nNot Connected?"}
    BRI_100 --> NET_CHK1

    NET_CHK1 -- "No (Already Connected)" --> FINAL_CHK
    NET_CHK1 -- "Yes" --> TRY_ANC["Connect to Wi-Fi:\nancientank"]
    TRY_ANC --> W15["Wait Until Wi-Fi Connected\n(Any Network, Timeout: 15s)"]
    W15 --> NET_CHK2{"Wi-Fi: Still\nNot Connected?"}

    NET_CHK2 -- "No (Connected)" --> FINAL_CHK
    NET_CHK2 -- "Yes" --> TRY_GAL["Connect to Wi-Fi:\nGalaxy A56 5G 9C07"]
    TRY_GAL --> W10["Wait Until Wi-Fi Connected\n(Any Network, Timeout: 10s)"]
    W10 --> FINAL_CHK

    FINAL_CHK{"Wi-Fi: Any Network\nConnected?"}
    FINAL_CHK -- "Yes" --> TOAST_OK["Toast: 'Connected'"]
    FINAL_CHK -- "No" --> TOAST_NO["Toast: 'No network'"]
```

---

## 3. `Power off action v2` (`Device Configuration`)

```mermaid
flowchart TD
    T_OFF(["Trigger: Power Disconnected"]) --> B1{"Invoked by\nPower Disconnected?"}
    T_WIG(["Trigger: Widget Button (Yellow)"]) --> B2{"Invoked by\nYellow Widget?"}
    T_SCR(["Trigger: Screen Off\n(All inactivity cases)"]) --> B3{"Invoked by\nScreen Off?"}

    B1 -- "Yes" --> TOAST_10["Toast: 'Screen off in 10s'"]
    TOAST_10 --> W10["Wait Until Trigger: Power Connected\n(Timeout: 10 seconds)"]
    W10 --> PWR1{"External Power\nConnected (AC/USB/Wireless)?"}
    PWR1 -- "Yes" --> C1["Toast: 'Power off cancelled'"]
    C1 --> END1(["Terminate"])
    PWR1 -- "No" --> KA1["Keep Device Awake: OFF"]
    KA1 --> SOFF1["Screen Off\n(Triggers Screen Off branch)"]
    SOFF1 --> END2(["Terminate"])

    B2 -- "Yes" --> KA2["Keep Device Awake: OFF"]
    KA2 --> SOFF2["Screen Off\n(Triggers Screen Off branch)"]
    SOFF2 --> END3(["Terminate"])

    B3 -- "Yes" --> W30M["Wait Until: Screen On OR Power Connected\n(Timeout: 30 minutes / 1800s)"]
    W30M --> SCR_CHK{"Screen Still Off\nAND Power Disconnected?"}
    SCR_CHK -- "No (Woke Up or Plugged In)" --> C2["Toast: 'Power off cancelled'"]
    C2 --> END4(["Done"])

    SCR_CHK -- "Yes (30m Inactive on Battery)" --> SCR_ON["Screen On"]
    SCR_ON --> W1200["Pause 1200 ms (non-alarm)"]
    W1200 --> PWR_MENU["Android Shortcut: Power Menu"]
    PWR_MENU --> W800A["Pause 800 ms (non-alarm)"]
    W800A --> CLICK_PO["UI Click: 'Power off' (1823, 328)"]
    CLICK_PO --> W800B["Pause 800 ms (non-alarm)"]
    W800B --> CLICK_OK["UI Click: 'OK'"]
```

---

## 4. `Car Trip Logger` (`Auto & Vehicles`)

```mermaid
flowchart TD
    T_BOOT(["Trigger: Device Boot"]) --> IF_BOOT{"Invoked by\nDevice Boot?"}
    T_ON(["Trigger: Power Connected"]) --> IF_ON{"Invoked by\nPower Connected?"}
    T_OFF(["Trigger: Power Disconnected"]) --> IF_STOP{"Invoked by\nPower Disconnected?"}

    IF_BOOT -- "Yes" --> W15["Pause 15s (boot settle)"]
    W15 --> INTENT_START1["Broadcast Intent to GPSLogger:\nimmediatestart = true"]
    INTENT_START1 --> END1(["Terminate"])

    IF_ON -- "Yes" --> W5["Pause 5s (power settle)"]
    W5 --> INTENT_START2["Broadcast Intent to GPSLogger:\nimmediatestart = true"]
    INTENT_START2 --> END2(["Terminate"])

    IF_STOP -- "Yes" --> WAIT_135["Wait up to 2m 15s (135s)\nfor Power Connected"]
    WAIT_135 --> STILL_OFF{"Power still\nDisconnected?"}
    STILL_OFF -- "Yes" --> INTENT_STOP["Broadcast Intent to GPSLogger:\nimmediatestop = true"]
    STILL_OFF -- "No (Power Returned)" --> DONE(["Done"])
```

---

## 5. `YouTube Auto Skip` (`Video`)

```mermaid
flowchart TD
    T_OPEN(["Trigger: YouTube Launched"]) --> RATE_FAST["Set MacroDroid Screen Update Rate = 0.25s"]
    T_CLOSE(["Trigger: YouTube Closed"]) --> RATE_SLOW["Set MacroDroid Screen Update Rate = 2.0s"]

    T_SKIP(["Trigger: Screen Content in YouTube\nMatches Regex ^Skip(\\s+ads?)?$"]) --> CLK_ID["UI Click View ID:\ncom.google.android.youtube:id/skip_ad_button*"]
    CLK_ID --> CLK_TXT["Fallback Exact-Match UI Click:\nText = 'Skip'"]
    CLK_TXT --> TOAST_SKIP["Toast: 'Ad skipped'"]
    TOAST_SKIP --> W1["Pause 1s (non-alarm debounce)"]
```

---

## 6. `ScreenOnCharging`, `Standby` & `BT Disconnected`

```mermaid
flowchart LR
    subgraph ScreenOnCharging["ScreenOnCharging (Device Configuration)"]
        S_T(["Trigger: Power Connected"]) --> S_ON["Screen On"]
        S_ON --> S_TO["Set Screen Timeout: 30 Minutes"]
        S_TO --> S_KA["Keep Device Awake (Permanent)"]
        S_KA --> S_CAN["Cancel Macro Actions:\nPower off action v2 (by name & GUID)"]
    end

    subgraph Standby["Standby (Device Configuration)"]
        ST_T(["Trigger: Widget Button"]) --> ST_PM["Android Shortcut: Power Menu"]
        ST_PM --> ST_W8["Pause 8 seconds"]
        ST_W8 --> ST_BR["Set Brightness: 22% (Auto OFF)"]
        ST_BR --> ST_OFF["Screen Off\n(Triggers 30m Power off action v2)"]
    end

    subgraph BTDisconnected["BT Disconnected (Auto & Vehicles)"]
        BD_T(["Trigger: BT Disconnected (Maruti Suzuki)"]) --> BD_KA["Keep Device Awake: OFF"]
    end
```

---

## 7. `Boot Split Screen YouTube Maps` (`Maps & Navigation`)

```mermaid
flowchart TD
    T_WIG(["Trigger: Widget Button (Green: YT + Maps)"]) --> YT["Launch YouTube\n(Shell$HomeActivity)"]
    YT --> W3["Pause 3s (non-alarm)"]
    W3 --> REC["Android Shortcut: Recents"]
    REC --> W2["Pause 2s (non-alarm)"]
    W2 --> LC["UI Long-Click (1400, 300) for 800ms"]
    LC --> W1A["Pause 1s (non-alarm)"]
    W1A --> TAP["UI Click (1400, 412)"]
    TAP --> W1B["Pause 1s (non-alarm)"]
    W1B --> MAPS["Launch Google Maps\n(MapsActivity)"]
```
