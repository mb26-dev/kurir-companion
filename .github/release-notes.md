## Kurir Companion v0.3.4 – Lazada orders are opened again

### Fixes
- **Lazada: the right product name** – the app took the event message of a card ("Flash Express will attempt to deliver your package today") as the product name. With `open_items` set, no order matched, so the app never opened a delivery page and sent no tracking numbers. It now reads the product rows below the event row, also for orders with several products.
- **Sync log for Home Assistant** – every sync result (`kurir_companion_sync`) now carries `log`, the last 40 lines of the app log, so it is visible in Home Assistant why an order was opened or skipped.

### Install
The app offers the update itself (notification and *App update → Install*). Or download `kurir-companion.apk` below and install it over the old version.
