## Kurir Companion v0.4.0 – orders found by tracking number

### New
- **Orders are matched by tracking number when the shop uses another product name** – Lazada and Shopee sometimes name a product very differently from your own order list (for example a translated listing title). Add the tracking number you already know to an `open_items` entry (`"Cable Sleeving #TN:TH65019FGMGW6H0"`). When no card matches that order by name, the app opens the remaining cards of the list, reads the tracking number on their delivery page and keeps the order whose number matches. The order is reported with `matched_by_tracking` and `open_item`, so Home Assistant knows exactly which entry it belongs to – no guessing.
- **Delivered counts too** – a delivered card is also checked by tracking number, so the shop's delivered state reaches Home Assistant even when the names differ.
- At most 8 extra cards are opened per sync, and only while an order with a known tracking number is still missing.

All changes of 0.3.9 are included. `open_items` without `#TN:` work exactly as before.

### Install
The app offers the update itself (notification and *App update → Install*). Or download `kurir-companion.apk` below and install it over the old version.
