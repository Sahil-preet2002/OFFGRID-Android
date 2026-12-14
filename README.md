# OFFGRID Android

An early Android prototype for an offline-first messaging project.

## Current build

Version 0.1.0 is a UI/build-validation milestone. It lets you add and clear test messages locally on one device.

**Important:** this version does not yet transmit messages between phones. Bluetooth/Wi-Fi Direct discovery, encrypted peer transport, persistent storage, multi-hop relaying, and delivery acknowledgements are future milestones. Do not rely on this prototype for emergencies.

## Build

GitHub Actions builds a debug APK on every push to `main`. Open the repository's **Actions** tab, select the latest successful Android debug build, and download the `offgrid-debug-apk` artifact.

## Roadmap

1. Verify installation and basic UI on Android.
2. Implement nearby peer discovery and direct offline text transfer.
3. Add durable message storage, message IDs, deduplication, TTL, and acknowledgements.
4. Add opt-in store-and-forward relaying and encryption.
5. Test across different Android devices and radio conditions.

Nearby range and delivery are not guaranteed; relay delivery depends on phones encountering one another.
