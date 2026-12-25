## Kurir Companion v0.6.3 – Lazada orders are matched by order number

### 🐛 Fixed
- **Lazada orders stayed on "ordered"** – Lazada's delivery page shows no order number, so Home Assistant could not tell which order it belongs to and ignored the status. The app now opens **View Order** on that page and reads the order number there. This also covers orders the seller delivers with their own tracking.

### ℹ️ Good to know
- The order page is only opened while the parcel's tracking number is not known to Home Assistant yet. Only the order number is taken from it, no address and no phone number.

### 📥 Update
Open the app → **Check for update** → **Install**. If Google Play Protect warns about the app, choose **More details → Install anyway**.
