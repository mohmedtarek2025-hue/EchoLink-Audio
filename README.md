# EchoLink (إيكو لينك) v1.1.0

**Offline Live System Audio Sharing for Android**  
Developed by **Mohamed Tarek (محمد طارق)**

---

## Overview
EchoLink lets two Android phones share live system audio **100% offline** — each person keeps their own AirPods/Bluetooth earbuds connected to their own phone and listens together to **any app** (YouTube, TikTok, Reels, Telegram, browser, local players) without Dual Audio, mobile data, or manual hotspot setup.

## v1.1.0 Engineering Upgrades
- **Framed IMA-ADPCM 4:1 Codec:** Compresses 44.1 kHz Stereo from 1,411 kbps down to ~355 kbps with >41 dB SNR and zero native dependencies — preventing stutters even during the initial Bluetooth phase before Wi-Fi Direct upgrades.
- **Non-blocking Host Capture:** Per-client bounded `DROP_OLDEST` channel guarantees `AudioRecord` never stalls or lags the Host device.
- **True Two-Coroutine Listener Pipeline:** Continuous pipe reader + bounded RAM ring queue ensures Anti-Drift protection and instant Resync work reliably on all Android devices.
- **Self-Describing Stream Header:** Eliminates Host/Listener sample-rate race conditions.
- **Android 14/15 Full-Screen Capture Default:** Uses `MediaProjectionConfig.createConfigForDefaultDisplay()`.

---
*Crafted by Mohamed Tarek (محمد طارق)*
