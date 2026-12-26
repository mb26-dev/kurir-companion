## Kurir Companion v0.6.7 – delivered Shopee orders

### 🐛 Fixed
- **Delivered Shopee orders stayed "out for delivery"** – Shopee keeps a delivered order in *To Receive* and only changes its label to "Delivered". The app skipped exactly these cards. It now reads them once, with the delivery time and the last scans.
- **Orders missed in landscape** – the list moved too far per scroll and some cards were never completely on screen. The scroll distance now fits the cards.

### ✨ New
- When an order has left *To Receive* because **Order Received** was pressed, the app looks it up in *Completed* and reports it as delivered.

### ℹ️ Good to know
- Works best with Kurir v1.0.0b16 or newer in Home Assistant.

### 📥 Update
Open the app → **Check for update** → **Install**. If Google Play Protect warns about the app, choose **More details → Install anyway**.
