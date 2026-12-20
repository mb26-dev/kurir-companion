## Kurir Companion v0.4.2 – one pass through the Lazada list

### Fixes
- **No more repeated passes through the order list** – delivered cards whose product name matched no open order were opened one by one to compare tracking numbers. With Lazada's new web list every such card meant reopening the list and scrolling down again, so a sync went through the list three times or more. Delivered cards are no longer opened for this; only orders still on the way are checked by tracking number (the delivered state still arrives from the shop's order list and delivery email).
- **Cancelled and refunded Lazada orders count as found** – they have no event row, so an open entry for a cancelled order used to keep the app searching the whole list. Their product rows are now matched too and logged as "Closed in the shop".

All changes of 0.4.1 (Lazada 8.13 web order list) are included.

### Install
The app offers the update itself (notification and *App update → Install*). Or download `kurir-companion.apk` below and install it over the old version.
