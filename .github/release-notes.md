## Kurir Companion v0.6.13 – Shopee orders with several products

### 🐛 Fixed
- **Shopee orders with several products** – Shopee shows the order number below all products, so it was not on the first screen of a longer order. The app now scrolls down to it. Before, Home Assistant could not assign such an order, and it stayed without parcel, scans and delivery.
- **Same order opened in every sync** – these orders were read again each time because their number was missing.

### 🔧 Diagnostics
- The log shows where the order number was found, or the end of the page when there is none.

### ℹ️ Good to know
- Works best with Kurir v1.0.0b18 or newer in Home Assistant.

### 📥 Update
Open the app → **Check for update** → **Install**. If Google Play Protect warns about the app, choose **More details → Install anyway**.
