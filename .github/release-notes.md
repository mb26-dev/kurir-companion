## Kurir Companion v0.3.8 – only what is still open

### Improvements
- **Stops reading the list once every open order is found** – the app knows which orders Home Assistant still waits for (`open_items`). As soon as each of them has appeared in the list (still on its way or already delivered), the rest of the list is skipped instead of scrolling through every page.
- **Opens only those orders** – the cards found while reading the list are remembered with their page. The app opens exactly these cards, starting with the page that is still on screen, and goes back to the list after each order instead of reopening it and scrolling down again. No final pass through the whole list any more.
- **Log shows what is missing** – open orders that never appear in the list are logged (`Not in the list: …`), so stale entries in Home Assistant are easy to spot.

All changes of 0.3.7 (shop app is closed after each sync) are included.

### Install
The app offers the update itself (notification and *App update → Install*). Or download `kurir-companion.apk` below and install it over the old version.
