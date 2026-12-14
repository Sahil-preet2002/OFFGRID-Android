# OFFGRID

OFFGRID is an Android-first experiment in offline, store-carry-forward messaging.

## Current prototype milestone

- Modern dark messaging interface with a persistent local message queue.
- Stable local node ID per installation.
- Mesh packet envelope with message ID, origin, destination, expiry, and hop limit.
- SQLite persistence and duplicate-packet suppression.
- Radio-independent router interface: incoming packets can be delivered locally or queued for forwarding to another peer.
- A transport interface is defined so BLE / Wi-Fi Aware adapters can be added without rewriting routing.

## Important: what is not working yet

This commit does NOT include a live radio transport. Phones do not discover one another or forward packets over the air yet. Messages entered in the app are saved on that phone only. The SOS button also only queues a local message; it does not contact emergency services and must not be relied on for emergencies.

End-to-end encryption, peer discovery, BLE GATT / Wi-Fi Aware transport, acknowledgements, and real A→B→C testing remain future milestones. Do not describe this build as a working global mesh network.

## Build

Open the project in Android Studio and build the app debug variant. The GitHub Actions workflow also builds a debug APK artifact when triggered successfully.

## Roadmap

1. Add and test a radio adapter on two supported Android devices.
2. Connect the adapter to the mesh router and verify A→B delivery.
3. Add a third device and verify A→B→C forwarding, duplicate suppression, expiry, and hop limits.
4. Add authenticated end-to-end encryption and delivery acknowledgements.
5. Test background execution, battery use, Android permission behavior, and device compatibility.

## Platform

- Kotlin / Android
- Minimum Android API 26
- SQLite local queue
