# OFFGRID Android

An early Android prototype for offline-first messaging.

## Current milestone: Bluetooth direct-chat prototype

This milestone is designed for two Android phones to exchange text over Bluetooth Classic RFCOMM without mobile data or Wi-Fi internet. For this first test, pair the phones in Android Settings > Bluetooth first. On one phone tap **Start receiving**; on the other select the paired phone and tap **Connect**.

This is a direct one-to-one test only. It does not yet include multi-hop relaying, background delivery, message history, end-to-end encryption, or guaranteed emergency delivery. Do not rely on it for emergencies; use local emergency services.

## Build

A GitHub Actions workflow builds a debug APK on pushes to `main` and manual runs. In the repository, open **Actions**, choose **Android APK**, then download the `OFFGRID-debug-apk` artifact from a successful run.

## Roadmap

1. Build and install the direct Bluetooth prototype.
2. Test two-phone sending and receiving on different Android versions.
3. Add persistent message storage, IDs, deduplication, acknowledgements, and encryption.
4. Add opt-in store-and-forward relay with hop limits and expiry.
5. Test battery use, range, privacy, and reliability in real conditions.

Bluetooth range varies by device and environment. A chain of phones does not create guaranteed or instant nationwide coverage; delivery depends on relay phones being available and encountering one another.
