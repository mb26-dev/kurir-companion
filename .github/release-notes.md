## Kurir Companion v0.6.15 – reliable connection, safer order reading

### 🐛 Fixed – connection
- Checks the connection to Home Assistant shortly before every hourly sync, and connects again at once when it died while the tablet slept.
- A sync result can no longer get lost while it is being written.

### 🐛 Fixed – orders
- Shopee: ordering the same product again no longer mixes up the old and the new order, and two equal orders are both read.
- Shopee: refunded orders are reported as closed.
- The order number of the order page always wins over a number in the courier's text.

### ✨ Improved – tablet
- A new command replaces the one that is still waiting for the tablet, so the sync always knows the latest orders.
- After a long wait, battery and time of day are checked again: no sync after 19:00 or below 30 % without a charger.
- The buttons in the app start a sync at once, even when another one is waiting.
- Long Shopee syncs are no longer cut off by the screen timeout.

### 🔒 Safety
- Every tap is checked against buttons that confirm, pay, cancel or return something, also when such a button lies on top.

### ℹ️ Good to know
- Works best with Kurir v1.0.0b20 or newer in Home Assistant.

### 📥 Update
Open the app → **Check for update** → **Install**. If Google Play Protect warns about the app, choose **More details → Install anyway**.
