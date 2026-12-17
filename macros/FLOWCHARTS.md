# Tablet MacroDroid Automation — Complete Flow Diagrams

This document maps the current live state of all MacroDroid macros on the tablet, including triggers, `If / Else` branches, timeouts, fallbacks, and disabled legacy macros.

---

## 1. System-Wide Trigger & Interaction Map

```mermaid
flowchart LR
    subgraph Hardware["Hardware & OS Events"]
        BOOT["Device Boot"]
        PWR_ON["Power Connected"]
        PWR_OFF["Power Disconnected"]
        SCR_OFF["Screen Off (any reason)"]
        BT["Bluetooth: Maruti Suzuki Connected"]
        YT_APP["YouTube App Open / Close / Skip Ad"]
    end

    subgraph Widgets["Home Screen Widgets & Manual"]
        W_BLUE["Widget Button (Blue)"]
        W_YELLOW["Widget Button (Yellow)"]
        W_GRAY["Widget Button (Standby)"]
        MANUAL["Manual Run"]
    end

    BOOT --> CTL["Car Trip Logger (135s grace)"]
    BOOT -.->|"Disabled"| BSS["Boot Split Screen YouTube Maps"]

    PWR_ON --> CTL
    PWR_ON --> SOC["ScreenOnCharging"]
    SOC -->|"Cancel Macro Actions"| POAV2["Power off action v2"]

    PWR_OFF --> CTL
    PWR_OFF --> POAV2
    W_YELLOW --> POAV2
    SCR_OFF --> POAV2

    PWR_OFF -.->|"Disabled"| POA["Power off action (v1)"]
    W_YELLOW -.->|"Disabled"| POA

    BT --> BV2["Breeza v2"]
    W_BLUE --> BV2
    BT -.->|"Disabled"| BTC["BT Connected"]
    BTC -.->|"Disabled"| B_OLD["Breeza (v1)"]

    W_GRAY --> STB["Standby"]
    MANUAL --> SSM["Split Screen Maps"]

    YT_APP --> YAS["YouTube Auto Skip"]
    YT_APP -.->|"Disabled"| YV6["Youtube Skip Ads v6.1"]
```

---

## 2. `Breeza v2` (Active — Car Mode & Connectivity)

Replaces the disabled **`Breeza`** and **`BT Connected`** macros.

```mermaid
flowchart TD
    T1(["Trigger: Widget Button (Blue)"]) --> START["Show Edge Light (5s, Red/Green)"]
    T2(["Trigger: BT Connected (Maruti Suzuki)"]) --> START

    START --> SCR["Screen On"]
    SCR --> WIFI_ON["Enable Wi-Fi (safe no-op if already ON)"]
    WIFI_ON --> BT_CHK{"Bluetooth: Maruti Suzuki\nNot Connected?"}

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
    TRY_ANC --> W15["Wait 15 seconds"]
    W15 --> NET_CHK2{"Wi-Fi: Still\nNot Connected?"}

    NET_CHK2 -- "No (ancientank Connected)" --> FINAL_CHK
    NET_CHK2 -- "Yes" --> TRY_GAL["Connect to Wi-Fi:\nGalaxy A56 5G 9C07"]
    TRY_GAL --> W10["Wait 10 seconds"]
    W10 --> FINAL_CHK

    FINAL_CHK{"Wi-Fi: Any Network\nConnected?"}
    FINAL_CHK -- "Yes" --> ANIM["Animation Overlay: Car"]
    ANIM --> TOAST_OK["Toast: 'Connected'"]
    FINAL_CHK -- "No" --> TOAST_NO["Toast: 'No network'"]
```

---

## 3. `Power off action v2` (Active — 30m Inactivity Shutdown)

Replaces the disabled **`Power off action`** (v1). Handles leaving the car, Yellow Widget, `Standby`, power button, and screen timeout on battery.

```mermaid
flowchart TD
    T_OFF(["Trigger: Power Disconnected"]) --> B1{"Invoked by\nPower Disconnected?"}
    T_WIG(["Trigger: Widget Button (Yellow)"]) --> B2{"Invoked by\nYellow Widget?"}
    T_SCR(["Trigger: Screen Off\n(All inactivity cases)"]) --> B3{"Invoked by\nScreen Off?"}

    B1 -- "Yes" --> TOAST_10["Toast: 'Screen off in 10s'"]
    TOAST_10 --> W10["Wait Until Trigger: Power Connected\n(Timeout: 10 seconds)"]
    W10 --> PWR1{"External Power\nConnected (AC/USB)?"}
    PWR1 -- "Yes" --> C1["Toast: 'Power off cancelled'"]
    C1 --> END1(["Terminate"])
    PWR1 -- "No" --> KA1["Keep Device Awake: OFF"]
    KA1 --> SOFF1["Screen Off\n(Triggers Screen Off branch)"]
    SOFF1 --> END2(["Terminate"])

    B2 -- "Yes" --> KA2["Keep Device Awake: OFF"]
    KA2 --> SOFF2["Screen Off\n(Triggers Screen Off branch)"]
    SOFF2 --> END3(["Terminate"])

    B3 -- "Yes" --> W30M["Wait Until Trigger: Screen On\n(Timeout: 30 minutes / 1800s)"]
    W30M --> SCR_CHK{"Is Screen\nStill Off?"}
    SCR_CHK -- "No (Screen Woke Up)" --> C2["Toast: 'Power off cancelled'"]
    C2 --> END4(["Done"])

    SCR_CHK -- "Yes (30m Inactive)" --> WARN["Animation Overlay: Warning"]
    WARN --> SCR_ON["Screen On"]
    SCR_ON --> W600["Wait 600 ms"]
    W600 --> PWR_MENU["Android Shortcut: Power Menu"]
    PWR_MENU --> W400A["Wait 400 ms"]
    W400A --> CLICK_PO["UI Click: 'Power off' (1823, 328)"]
    CLICK_PO --> W400B["Wait 400 ms"]
    W400B --> CLICK_OK["UI Click: 'OK'"]
```

---

## 4. `Car Trip Logger` (Active — 135s Traffic-Light Grace Period)

```mermaid
flowchart TD
    T_BOOT(["Trigger: Device Boot"]) --> IF_START
    T_ON(["Trigger: Power Connected"]) --> IF_START
    T_OFF(["Trigger: Power Disconnected"]) --> IF_START

    IF_START{"Invoked by\nBoot OR Power Connected?"}
    IF_START -- "Yes" --> W5["Wait 5 seconds"]
    W5 --> INTENT_START["Broadcast Intent to GPSLogger:\nimmediatestart = true"]
    IF_START -- "No" --> IF_STOP

    INTENT_START --> IF_STOP{"Invoked by\nPower Disconnected?"}
    IF_STOP -- "No" --> DONE(["Done"])

    IF_STOP -- "Yes" --> WAIT_135["Wait up to 2m 15s (135s)\nfor Power Connected"]
    WAIT_135 --> STILL_OFF{"Power still\nDisconnected?"}
    STILL_OFF -- "Yes" --> INTENT_STOP["Broadcast Intent to GPSLogger:\nimmediatestop = true"]
    STILL_OFF -- "No (Power Returned)" --> DONE
```

---

## 5. `YouTube Auto Skip` (Active — Ad Skipper)

Replaces the disabled **`Youtube Skip Ads v6.1 (all languages)`** macro.

```mermaid
flowchart TD
    T_OPEN(["Trigger: YouTube Launched"]) --> RATE_FAST["Set MacroDroid Screen Update Rate = 0.25s"]
    T_CLOSE(["Trigger: YouTube Closed"]) --> RATE_SLOW["Set MacroDroid Screen Update Rate = 2.0s"]

    T_SKIP(["Trigger: Screen Content in YouTube\nMatches Regex ^Skip(\\s+ads?)?$"]) --> CLK_ID["UI Click View ID:\ncom.google.android.youtube:id/skip_ad_button*"]
    CLK_ID --> CLK_TXT["Fallback UI Click Text:\n'Skip'"]
    CLK_TXT --> TOAST_SKIP["Toast: 'Ad skipped'"]
    TOAST_SKIP --> W1["Wait 1 second"]
```

---

## 6. `ScreenOnCharging` & `Standby` (Active — Screen & Power Helpers)

```mermaid
flowchart LR
    subgraph ScreenOnCharging["ScreenOnCharging (Active)"]
        S_T(["Trigger: Power Connected"]) --> S_ON["Screen On"]
        S_ON --> S_TO["Set Screen Timeout: 30 Minutes"]
        S_TO --> S_KA["Keep Device Awake (Permanent)"]
        S_KA --> S_CAN["Cancel Macro Actions:\nPower off action v2"]
    end

    subgraph Standby["Standby (Active)"]
        ST_T(["Trigger: Widget Button"]) --> ST_PM["Android Shortcut: Power Menu"]
        ST_PM --> ST_W8["Wait 8 seconds"]
        ST_W8 --> ST_BR["Set Brightness: 22% (Auto)"]
        ST_BR --> ST_OFF["Screen Off\n(Triggers 30m Power off action v2)"]
    end
```

---

## 7. `Split Screen  Maps` & `Boot Split Screen YouTube Maps`

- **`Split Screen  Maps`** is **Enabled** with **0 triggers** (manual run only).
- **`Boot Split Screen YouTube Maps`** is **Disabled** on the tablet.

```mermaid
flowchart TD
    T_BOOT(["BootTrigger\n(Only in Disabled Boot Split Screen)"]) --> W10["Wait 10s -> Screen On -> Force Rotation (7)"]
    T_MAN(["Manual Run\n(Split Screen Maps)"]) --> SCR["Screen On"]
    W10 --> YT
    SCR --> YT["Launch YouTube\n(Shell$HomeActivity)"]

    YT --> W3["Wait 3 seconds"]
    W3 --> REC["Android Shortcut: Recents"]
    REC --> W2["Wait 2 seconds"]
    W2 --> LC["UI Long-Click (1400, 300) for 800ms"]
    LC --> W1A["Wait 1 second"]
    W1A --> TAP["UI Click (1400, 412)"]
    TAP --> W1B["Wait 1 second"]
    W1B --> MAPS["Launch Google Maps\n(MapsActivity)"]
```
