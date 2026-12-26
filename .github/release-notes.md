## Kurir Companion v0.6.5 – one pass through the list

### ✨ New
- **Orders are only opened when something changed** – the order card already shows the latest event. When its text is the same as last time, the app uses what it has read before. The full page is read again after 20 hours at the latest, and at every sync while a Shopee parcel is with the driver (live map).
- **One pass from top to bottom** – each order is handled where it is seen first. No more scrolling back and forth, and no restart of the shop app in between.

### 🐛 Fixed
- **Scrolling into the recommendations** – the app now stops where "You May Also Like" begins.
- **Lazada list opened again after each order** – the app did not recognise the list and went back too far.
- **Shopee "To Ship" and "To Receive"** – the app switches the tab instead of starting Shopee twice.
- Tracking pages are no longer scrolled when the whole timeline is already on screen.

### ℹ️ Good to know
- The first sync after the update opens every order once. The syncs after that are short.
- Needs Kurir v1.0.0b15 or newer in Home Assistant.

### 📥 Update
Open the app → **Check for update** → **Install**. If Google Play Protect warns about the app, choose **More details → Install anyway**.
