## Kurir Companion v0.6.12 – Less scrolling, no missed syncs

### ✨ Improved
- **Lazada orders are read straight from the list** – the app now takes order number, status and latest event of all loaded orders from the list itself. It only scrolls to and opens an order whose delivery page has news. New, cancelled and seller-delivered orders are no longer opened at all.

### 🐛 Fixed
- **Skipped syncs are made up for** – a sync that was skipped because of low battery now runs as soon as the tablet is charging or has enough battery again, between 7:00 and 19:00.
- **Packed Lazada orders** – an order that the seller has just packed is recognised again, and the app no longer searches the whole list for it.
- **Orders opened again without news** – a changed delivery estimate alone no longer reopens a Lazada order.

### 🔧 Diagnostics
- The log shows the status text that made the app open a Lazada order.

### ℹ️ Good to know
- Works best with Kurir v1.0.0b16 or newer in Home Assistant.

### 📥 Update
Open the app → **Check for update** → **Install**. If Google Play Protect warns about the app, choose **More details → Install anyway**.
