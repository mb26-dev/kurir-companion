## Kurir Companion v0.6.14 – Shopee orders with several products

### 🐛 Fixed
- **Shopee orders with several products** – v0.6.13 looked for the order number on the wrong page and did not find it. The app now takes it from the order page as soon as it opens, without scrolling, also when it is far below the products. Before, Home Assistant could not assign such an order, and it stayed without parcel and scans.
- **Same order opened in every sync** – these orders were read again each time because their number was missing.

### ℹ️ Good to know
- Works best with Kurir v1.0.0b18 or newer in Home Assistant.

### 📥 Update
Open the app → **Check for update** → **Install**. If Google Play Protect warns about the app, choose **More details → Install anyway**.
