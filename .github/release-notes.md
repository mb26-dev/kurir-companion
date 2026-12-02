## Kurir Companion v0.3.1 – battery friendly

For tablets you also use every day.

### Changes
- **Normal sleep on battery** – the Wi-Fi low-latency and CPU locks are only held while charging (setting *Keep Wi-Fi and CPU awake while charging*). On battery the tablet sleeps normally; every sync keeps the CPU awake only for its own run.
- **Waits while you use the tablet** – a scheduled sync starts only when the screen is off. If the tablet stays in use for 45 minutes the sync is skipped and reported with `skipped: true`. Add `force: true` to the command to sync right away; the Shopee/Lazada buttons in the app always do.
- **Screen off after a sync** – when a sync had to switch the screen on, it switches it off again afterwards.
- A shop that is already waiting for a sync is not queued twice.

### Install
Download `kurir-companion.apk` below and install it over the old version – settings and permissions stay.
