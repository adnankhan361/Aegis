# Aegis — Offline BLE Mesh Messaging

Aegis is a university final-year project for offline text communication between Android phones using Bluetooth Low Energy (BLE). The initial implementation is based on the academic ChatFlow project (https://github.com/AbdulRahmanAzam/Chat-Flow), with attribution retained. It is being adapted and verified for Aegis; features described here are targets until tested on physical devices.

## Scope
- Offline text messages only; no internet, SIM, image, video, audio or file transfer.
- Automatic BLE service discovery and connection attempts.
- Two-way chat and local message history.
- Multi-hop packet forwarding with duplicate suppression and hop limits.
- Network measurements collected for later adaptive-routing research.
- Machine learning is intentionally postponed until the basic network is measured and reliable.

## Current development status
This repository is an engineering baseline, not a verified release. Android builds and real-device tests are required. In particular, multi-hop delivery must be demonstrated with three physical phones (A → B → C).

## Build
Open this repository folder in Android Studio (JDK 17; Android SDK 35). Allow Gradle sync, then run the app configuration on an Android phone. BLE advertising requires a physical phone; emulators are not suitable for the mesh test.

## Initial test plan
1. Install on two Android phones and grant nearby-device/Bluetooth permissions.
2. Confirm both phones discover each other and establish BLE connections.
3. Send text in both directions.
4. Confirm local history and delivery status.
5. Add a third phone and test A → B → C with A and C outside direct range.
6. Record connection changes, RSSI, packet delivery time, retries and disconnects.

## Attribution
The initial code structure and BLE mesh-chat implementation are adapted from AbdulRahmanAzam/Chat-Flow. Its README states academic-use release terms and requests repository credit. This project preserves that attribution. See the original repository for upstream source and project notes.
