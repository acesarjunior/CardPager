# CardPager v1.8.1

Based on v1.7.2. Adds Android call-notification forwarding without changing the WhatsApp inbox/history/reply, UTF-8, battery indicator, screen sleep, BLE auto reconnect, contacts or New Message flows.

When Android posts a notification with category CALL / CallStyle, the Cardputer temporarily shows an INCOMING CALL overlay and wakes the display. When that notification is removed, the previous CardPager screen is restored automatically. Answer/decline remain on Android in this release.


## v1.8.1 missed calls
The Android companion detects missed-call notifications separately from active CallStyle notifications. The Cardputer shows a 10-second overlay and stores the missed call as a non-replyable inbox item. Detection covers common English, Portuguese, Czech and German wording plus a CATEGORY_CALL OEM fallback.
