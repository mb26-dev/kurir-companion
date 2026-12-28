<p align="center">
  <img src="https://raw.githubusercontent.com/mb26-dev/kurir-companion/main/images/logo.png" alt="Kurir Companion" width="160">
</p>

<h1 align="center">Kurir Companion</h1>

<p align="center"><b>Android companion app for <a href="https://github.com/mb26-dev/ha-kurir">Kurir</a> – brings your Shopee and Lazada order and courier details into Home Assistant</b></p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 8.0+">
  <a href="https://github.com/mb26-dev/ha-kurir"><img src="https://img.shields.io/badge/works%20with-Kurir-03a9f4" alt="Works with Kurir"></a>
  <a href="https://github.com/mb26-dev/kurir-companion/releases"><img src="https://raw.githubusercontent.com/mb26-dev/kurir-companion/main/.github/badge-release.svg" alt="Release v0.6.11"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-green" alt="License MIT"></a>
  <a href="https://ko-fi.com/mb26dev"><img src="https://img.shields.io/badge/Ko--fi-support-FF5E5B?logo=ko-fi&logoColor=white" alt="Ko-fi"></a>
</p>

Shopee and Lazada show the courier, the tracking number and every scan only **inside their apps** – the order mails don't, and many pushes don't either. [Kurir](https://github.com/mb26-dev/ha-kurir) can follow a parcel once it knows the tracking number. **Kurir Companion** closes that gap: it runs on a spare Android tablet or phone that has the Shopee and Lazada apps installed, reads the order and tracking screens and hands everything to Home Assistant – tracking numbers, couriers, the latest scan, and for Shopee even the **live courier map**.

## 📸 Screenshots

<table>
  <tr>
    <td align="center" valign="top" width="33%">
      <img src="https://raw.githubusercontent.com/mb26-dev/kurir-companion/main/images/app-status.png" alt="Kurir Companion status and permissions" width="100%"><br>
      <sub><b>Status</b> – connection to Home Assistant, last Shopee and Lazada sync, permissions at a glance.</sub>
    </td>
    <td align="center" valign="top" width="33%">
      <img src="https://raw.githubusercontent.com/mb26-dev/kurir-companion/main/images/app-settings.png" alt="Kurir Companion settings" width="100%"><br>
      <sub><b>Settings</b> – Home Assistant URL and token, device name and how much the app reads.</sub>
    </td>
    <td align="center" valign="top" width="33%">
      <img src="https://raw.githubusercontent.com/mb26-dev/kurir-companion/main/images/ha-shopee-orders.png" alt="Shopee orders in Home Assistant" width="100%"><br>
      <sub><b>In Home Assistant</b> – Shopee orders with courier status and scan history, fed by the app and Kurir.</sub>
    </td>
  </tr>
</table>

## ✨ Features

- **Order sync** – opens Shopee (*Me → To Receive*; a full sync without `open_items` also reads *To Ship*, where new orders wait) or Lazada (*My Orders*), reads every page (an order that has left *To Receive* is looked up once more in *Completed*), then opens each undelivered order and its tracking page: courier, tracking number, full scan timeline. Pass the products you still wait for (`open_items`) and only those orders are opened. Shops often name a product differently from your own list – add the tracking number you already know (`"Cable Sleeving #TN:TH65019FGMGW6H0"`) and an order that matches no name is found by its tracking number instead (reported with `matched_by_tracking` and `open_item`). Open orders that Lazada shows as cancelled or refunded are reported in `closed_items` with their order number.
- **Shop push notifications** – every Shopee and Lazada notification is forwarded to Home Assistant with its full text.
- **Live courier map (Shopee)** – when the tracking page shows the courier on a map, the app takes a picture of the map and uploads it to Home Assistant, so you can show it on your dashboard.
- **Screens you open yourself** – order and tracking screens you browse by hand are sent too (optional).
- **Runs permanently** – foreground service, starts on boot and after updates, queues events while Home Assistant is offline and delivers them later.
- **Battery friendly** – below 30 % battery (not charging) scheduled syncs are skipped; on battery the tablet sleeps normally; Wi-Fi low-latency and CPU locks are only held on the charger (optional) and during a sync.
- **Doesn't get in your way** – a scheduled sync waits while you are using the tablet (screen on) and switches the screen off again when it is done.
- **Controlled from Home Assistant** – start a sync from an automation, get a status sensor back.
- **Safe by design** – it only opens lists, orders and tracking pages. Buttons that confirm, pay, cancel, return, refund, rate, chat or copy are never pressed (English and Thai labels).
- **Updates itself** – checks the GitHub releases every 6 hours, shows a notification and installs a new version with one tap.
- Looks and feels like the Home Assistant Companion app.

## 🔗 How it works with Kurir

```
Shopee / Lazada app ──► Kurir Companion (Android) ──► Home Assistant events
                                                        │
                                                        ├─ delivery page texts ──► Kurir reads status and timeline
                                                        └─ shop pushes ──► Kurir updates the order and asks for a sync
```

With Kurir 1.0 or newer nothing has to be built around the app: Kurir asks the app for a sync every hour (07:00–22:00) when it still waits for orders of that shop, and once after a shop push. Five times a day, and after a push about an order it does not know yet, it asks for a full sync without open orders, so new orders are found too. It sends its open orders along (`name #ON:<order number> #TN:<tracking number>`), reads the delivery pages the app returns and keeps tracking the parcels with the courier – also when the tablet is busy or switched off.

## 📋 Requirements

- An **Android device** (8.0+, Android 11+ for the courier map) with the shop apps – a spare tablet or phone is perfect, but a tablet you use every day works too.
- The **Shopee** (`com.shopee.th`) and/or **Lazada** (`com.lazada.android`) app, logged in, app language **English**. Tested with the Thai shops.
- Home Assistant with [Kurir](https://github.com/mb26-dev/ha-kurir) installed and a **long-lived access token** (Profile → Security).
- No screen lock PIN on the device (the app wakes the screen to read the shop apps).

## 📦 Installation

1. Download `kurir-companion.apk` from the [latest release](https://github.com/mb26-dev/kurir-companion/releases/latest) on the device and install it.
2. Open **Settings → Apps → Kurir Companion → ⋮ → Allow restricted settings** (Android 13+ blocks accessibility for installed APKs until you do this).
3. Open the app, enter your **Home Assistant URL** and the **token**, tap **Save & connect**.
4. Under **Permissions** turn on **Accessibility** and **Notification access**, set the battery to **unrestricted** and allow **Display over other apps**.

<details>
<summary>Prefer ADB? Grant everything from a computer or from Home Assistant's ADB integration</summary>

```sh
adb install -r kurir-companion.apk
P=dev.mb26.kurir.companion
adb shell appops set $P ACCESS_RESTRICTED_SETTINGS allow
adb shell appops set $P SYSTEM_ALERT_WINDOW allow
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
adb shell dumpsys deviceidle whitelist +$P
adb shell cmd notification allow_listener $P/$P.ShopNotificationListener
adb shell settings put secure enabled_accessibility_services $P/$P.ShopAccessibilityService
adb shell settings put secure accessibility_enabled 1
```
(`enabled_accessibility_services` replaces the list – append with `:` if other accessibility services are active.)
</details>

**Updates:** when a new release is out, the app shows a notification and an **Install** button under *App update*. The first time Android asks you to allow Kurir Companion to install apps. Settings and permissions stay.

## 🏠 Home Assistant

### Status sensor

`sensor.kurir_companion_<device>` – `online`, `syncing` or `needs accessibility`, with attributes for the connection, permissions, battery, queue and the last Shopee and Lazada sync. `screen_on` lists the last 12 times the screen turned on, whether a Kurir sync caused it and which app came to the front.

### Start a sync

Fire the event `kurir_companion_command`:

```yaml
action: event.fire
data:
  event_type: kurir_companion_command
  event_data:
    command: sync_shopee      # sync_shopee | sync_lazada | sync_all | ping | dump_screen | log
    device: pad_6             # optional: only this device
    force: false              # optional: true = run even while the tablet is in use
    open_items:               # optional: only open orders whose product matches one of these names
      - Misol GW3000 Ethernet Wi-Fi Gateway
      - "Cable Sleeving #TN:TH65019FGMGW6H0"   # optional " #TN:" + tracking number you already know
      - "Fuse 5x20 #ON:1143394774896610 #TN:TH65019G0QHE2H0"   # optional " #ON:" + order number (sent by Kurir 1.0)
```

Without Kurir 1.0 you can schedule syncs yourself, for example Shopee every hour at :05 and Lazada at :35, during the day:

```yaml
alias: Kurir Companion schedule
triggers:
  - trigger: time_pattern
    minutes: "5"
    id: shopee
  - trigger: time_pattern
    minutes: "35"
    id: lazada
conditions:
  - condition: time
    after: "07:00:00"
    before: "22:00:00"
actions:
  - event: kurir_companion_command
    event_data:
      command: "sync_{{ trigger.id }}"
mode: parallel
```

### Events the app sends

The sensor also carries `latest_version` and `update_available`, e.g. for a notification in Home Assistant.

| Event | When | Main fields |
|---|---|---|
| `kurir_companion_sync` | after every sync (also when a sync was skipped because the tablet stayed in use for 45 min: `skipped: true`) | `shop`, `ok`, `list_text`, `orders[]` (`list_entry`, `detail_text`, `tracking_text`, `tracking_numbers`, `couriers`, `map_url`), `tracking_numbers`, `couriers` |
| `kurir_companion_notification` | every shop push | `shop`, `title`, `text`, `big_text`, `tracking_numbers`, `couriers` |
| `kurir_companion_screen` | a shop screen you opened by hand | `shop`, `text`, `tracking_numbers` |
| `kurir_companion_dump` | answer to `dump_screen` | node tree of the current screen (for troubleshooting) |

All events carry `device` and `app_version`.

### Hand the parcels to Kurir

The simplest connection – every tracking number the app finds is tracked by Kurir:

```yaml
alias: Kurir Companion to Kurir
triggers:
  - trigger: event
    event_type: kurir_companion_sync
    event_data:
      ok: true
actions:
  - repeat:
      for_each: "{{ trigger.event.data.orders | default([]) }}"
      sequence:
        - action: kurir.add_from_text
          data:
            text: "{{ repeat.item.tracking_text | default(repeat.item.detail_text, true) }}"
            name: "{{ trigger.event.data.shop | capitalize }} order"
mode: queued
```

Want more – order status, latest scan and the courier map on your own order list? Pass `list_text` and the `orders` to an **AI Task** (`ai_task.generate_data`) together with your open orders and let it return status, latest event and tracking number per order. The courier map is available as `map_url` (served by Home Assistant's image API, e.g. for a `<img>` in a button-card). The app keeps the maps of the last two Shopee syncs and deletes older ones.

## 🔒 Privacy

Everything stays between the device and **your** Home Assistant – no cloud, no analytics. Note that order and tracking pages contain your name, phone number and address; they arrive in the event data and are stored by the recorder like any other event. Exclude the event types from the recorder if you don't want that:

```yaml
recorder:
  exclude:
    event_types:
      - kurir_companion_sync
      - kurir_companion_screen
```

## ⚠️ Good to know

- The app reads the shop apps through Android's accessibility service. A shop app update can change its layout; open an issue with a `dump_screen` result if a sync stops working.
- A sync takes 1–3 minutes. While you use the tablet, scheduled syncs wait (up to 45 minutes) and start as soon as the screen is off. The Shopee/Lazada buttons in the app always sync right away.
- Kurir Companion is a personal project and not affiliated with Shopee, Lazada or any courier.

## 🛠️ Building from source

GitHub Actions builds the APK on every push. Releases are signed with the secrets `KC_KEYSTORE_B64` (base64 of the keystore) and `KC_KEYSTORE_PASSWORD`; without them the build produces an unsigned APK. A new release is published automatically when `appVersion` in `gradle.properties` changes.

## ☕ Support

If Kurir Companion caught a parcel your shop mails never told you about, a coffee keeps the project moving.

<a href="https://ko-fi.com/mb26dev"><img src="https://ko-fi.com/img/githubbutton_sm.svg" alt="Support me on Ko-fi"></a>

Issues and ideas: [GitHub issues](https://github.com/mb26-dev/kurir-companion/issues).

## License

MIT
