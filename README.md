# EchoLink (إيكو لينك)

**Offline Live System Audio Sharing for Android**  
Developed by **Mohamed Tarek (محمد طارق)**

---

## Overview
EchoLink lets two Android phones share live system audio **100% offline** — so each person can wear their own Bluetooth earbuds/AirPods connected to their own phone and listen together to **any app** (YouTube, TikTok, Reels, Telegram, browser, local music players, etc.) without needing Dual Audio support, mobile data, or manual hotspot setup.

## Key Features
- **Universal App Audio Capture:** Uses Android `AudioPlaybackCapture` + `MediaProjection` (`foregroundServiceType="mediaProjection"`) to capture live audio from any app running on the Host device.
- **Zero-Internet P2P Transport:** Powered by **Google Nearby Connections API (`Strategy.P2P_STAR`)** for automatic Bluetooth discovery and high-speed **Wi-Fi Direct** streaming without hotspot passwords or mobile data.
- **Anti-Drift Low-Latency Audio Engine:** Custom `AudioTrack` (`PERFORMANCE_MODE_LOW_LATENCY`) receiver with PCM frame alignment, automatic buffer-drift protection, instant resync button, and software volume boost (50%–200%).
- **AMOLED Arabic RTL UI:** Pure Black `#000000` Material 3 interface with Material You Dynamic Color, clean modal settings sheets, and Unicode Bidi isolation for numbers and English labels.
- **Adaptive & Monochrome Icon:** Full PNG mipmap set (`mdpi` to `xxxhdpi`) + Adaptive Icon XML with Monochrome layer for Samsung Theme Park and Material You themed icons.

## Tech Stack
- **Language:** Kotlin 2.0.21
- **UI:** Jetpack Compose + Material 3
- **SDK:** `minSdk = 30` (Android 11+), `compileSdk = 35`, `targetSdk = 35`
- **Build:** AGP 8.7.2, Gradle 8.9, JDK 17
- **CI/CD:** GitHub Actions automatic Keystore generation, signed Release APK build, and GitHub Releases publishing.

---
*Crafted by Mohamed Tarek (محمد طارق)*
