## Kurir Companion v0.6.0 – new Shopee orders

### ✨ New
- **"To Ship" list (Shopee)** – a full sync (no `open_items` sent) now reads Shopee's *To Ship* list as well as *To Receive*. New orders wait there until the seller hands them over, and Shopee sends no mail for most of them, so this is how Kurir finds them.
  - Each order from that list carries `list_tab: "To Ship"`.
  - Syncs with `open_items` stay as short as before and only read *To Receive*.

### 🔗 Kurir 1.0.0b9
Kurir asks for a full sync five times a day and after a shop push about an order it does not know yet.

### 📥 Update
Open the app → **Check for update** → **Install**. If Google Play Protect warns about the app, choose **More details → Install anyway**.
