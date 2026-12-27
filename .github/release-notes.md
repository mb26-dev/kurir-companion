## Kurir Companion v0.6.9 – the sync button reports deliveries

### 🐛 Fixed
- **Sync button in the app skipped delivered orders** – only syncs started by Home Assistant reported a delivery. The button now does the same.
- **Lazada orders below delivered ones** – the app stopped scrolling too early and missed an open order further down. It now keeps looking while an open order is missing.
- **Lazada orders that share a parcel** (0.6.8) – each order is recognised on its own.

### ℹ️ Good to know
- Works best with Kurir v1.0.0b16 or newer in Home Assistant.

### 📥 Update
Open the app → **Check for update** → **Install**. If Google Play Protect warns about the app, choose **More details → Install anyway**.
