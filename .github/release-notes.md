## Kurir Companion v0.6.11 – Lazada list only once

### 🐛 Fixed
- **Lazada list was read twice** – when an old cancelled order had the same product as a new open one, the app went through the whole list again on every sync to check it. A cancelled order is now read where it stands in the list, and only once.
- **New Lazada orders** – an order without a delivery page yet is now read from its order page.

### ℹ️ Good to know
- Works best with Kurir v1.0.0b16 or newer in Home Assistant.

### 📥 Update
Open the app → **Check for update** → **Install**. If Google Play Protect warns about the app, choose **More details → Install anyway**.
