## Kurir Companion v0.4.3 – cancelled Lazada orders are reported

### New
- **Cancelled orders are recognised** – when an order that Home Assistant still lists as open shows *Cancelled* or *Refund completed* in the Lazada order list, the app opens it, reads the order number and reports it in `closed_items` (`open_item`, `order_number`, `state`). Home Assistant can then close exactly the entry with that order number – no name guessing, so a reorder of the same product is never touched.

All changes of 0.4.2 (one pass through the Lazada list) are included.

### Install
The app offers the update itself (notification and *App update → Install*). Or download `kurir-companion.apk` below and install it over the old version.
