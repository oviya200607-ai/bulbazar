# iTantra EDGE — Offline Multilingual Emergency Communication System

**Proof of Concept (PoC)** for **Smart India Hackathon (SIH) / ISRO Problem Statement 26173–26174**: resilient, infrastructure-independent multilingual voice, SOS, location, and media communication when cellular towers and internet backhaul fail.

---

## 1. Theme and Problem

### Theme
Disaster Management & Resilient Offline Tactical Communication.

### Problem Definition
During cyclones, floods, earthquakes, landslides, and remote emergencies, 4G/5G cellular networks, power grids, and internet backhauls frequently collapse. Survivors and first responders face three compounding barriers:
1. **Zero-Connectivity Dead Zones:** Standard messaging and emergency apps fail completely without cellular data or cloud servers.
2. **Language Barriers Under Distress:** Survivors and rescue teams often speak different regional languages (e.g., Tamil, Hindi, Telugu, Kannada, Malayalam, English). Typing under panic or low literacy is slow and error-prone.
3. **Bandwidth & Device Constraints:** Raw voice audio (64 kbps PCM) cannot traverse narrow-band emergency links (such as IN865 LoRa), and heavy cloud AI models cannot run offline on entry-level Android phones.

---

## 2. Solution Overview

**iTantra EDGE** is an offline-first emergency communication suite combining an **Android Survivor/Rescuer App**, an **Arduino UNO Q Edge Hub (`10.42.0.1:8082`)**, and **peer-to-peer / LoRa backup transports**:

- **Survivors (Victim Role):** Connect automatically to the UNO Q offline Wi-Fi hotspot (`itantra-offline` / `iTantra-EDGE`), speak or type in their preferred language, and send **SOS alerts**, **real GPS coordinates**, **text**, **voice**, **images**, and **files** to the Rescue Team—even if the hub is temporarily unreachable (via persistent local SQLite outbox).
- **Field Rescuers & Command Operators:** View isolated per-victim conversations, active SOS alerts, GPS locations, and attachments on the UNO Q dashboard (`http://10.42.0.1:8080/`) or Rescuer Android client, and reply directly to individual survivors.
- **Independent Receiver-Side Multilingual Output:** Senders speak/type in **My Preferred Language** while receivers independently read and hear incoming messages (text, SOS, location descriptions, notifications) in **My Listening Language** using fully offline on-device ASR, IndicTrans2 translation, and neural TTS.

---

## 3. How It Works

### System Architecture

```text
+-------------------------------------------------------------------+
|  SURVIVOR ANDROID APP (org.itantra.app · Role: VICTIM)            |
|  - Offline ASR: Vosk (en) / Whisper / AI4Bharat IndicConformer    |
|  - Offline Translation: IndicTrans2 INT8 + Safety-Intent Engine   |
|  - Offline TTS: Piper (en/hi) + AI4Bharat Rasa (ta/te/kn/ml)      |
|  - Persistent SQLite Outbox + EC P-256 + AES-256-GCM Sealing      |
+---------------------------------+---------------------------------+
                                  |
        +-------------------------+-------------------------+
        | Primary: Offline Wi-Fi                            | Backup P2P / Radio
        | SSID: itantra-offline / iTantra-EDGE              | - Wi-Fi Direct TCP
        | HTTP REST + SSE (http://10.42.0.1:8082)           | - Bluetooth Classic RFCOMM
        v                                                   | - USB-C CDC -> XIAO ESP32-S3
+---------------------------------+                         |   (Wio-SX1262 · 865.2 MHz LoRa)
|  ARDUINO UNO Q EDGE HUB         |                         v
|  - hub_sqlite_api.py (:8082)    |               +-----------------------+
|  - SQLite WAL Store-and-Forward |               | Relay / Peer Phones   |
|  - Dashboard Widget (:8080)     |               | & LoRa Nodes          |
|  - Port 80 SOS Fallback         |               | (1DAD4F7C / 488FEE68) |
+---------------------------------+               +-----------------------+
```

### Key Repository Components
- **Android Application (`app/`):** Jetpack Compose UI, `ITantraViewModel`, `EdgeWifiMonitor`, `HubWifiTransport`, `UnoHttpHubClient`, `ChatStore` (SQLite), `NodeCrypto` (EC P-256 / ECDH + AES-256-GCM), `OfflineSpeechRecognizer`, `IndicTransInt8Engine`, `OfflineSpeechPlayer`, `WifiDirectTransport`, `BluetoothTransport`, `LoraTransport`, `UsbCdcDriver`.
- **S-NeTRA Core (`snetra-core/`):** Compact binary semantic packet codec (`SnetraPacketCodec`) and emergency intent/entity extraction (`SemanticEngine`).
- **Blind Relay APK (`relay/`):** Lightweight Wi-Fi Direct relay node (`relay-debug.apk`) with no message UI or plaintext access.
- **UNO Q Hub Backend (`uno-q-hub/`):**
  - `hub_sqlite_api.py` — Independent Python HTTP REST + SSE store-and-forward router on port `8082` with SQLite WAL persistence.
  - `dashboard_live_widget.js` — Live UI widget feeding the existing port `8080` dashboard.
  - `ANDROID_HUB_API_CONTRACT.md` & `UNO_Q_DEPLOYMENT.md` — API spec and `systemd` deployment guide.
- **LoRa Bridge Firmware (`firmware/xiao_sx1262_snetra_bridge/`):** Arduino sketch (`xiao_sx1262_snetra_bridge.ino`) for Seeed Studio XIAO ESP32-S3 + Wio-SX1262 (IN865 `865.20 MHz`, `125 kHz` BW).

---

## 4. Setup and Run

### Prerequisites
- **Android Build:** JDK 17, Android SDK 35, NDK `29.0.14206865`, CMake `3.22.1`.
- **UNO Q Hub:** Python 3.10+ on Arduino UNO Q Linux (`10.42.0.1`).
- **LoRa Dongle (Optional):** Arduino IDE + `esp32` board package (`XIAO_ESP32S3`) + `RadioLib`.

### A. Build & Install the Android App
```powershell
git submodule update --init --recursive
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```
For the self-contained offline voice + translation build (`complete` variant):
```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleComplete
adb install -r app\build\outputs\apk\complete\app-complete.apk
```
To run UNO Q Hub backend unit tests locally:
```powershell
python -m unittest uno-q-hub\test_hub_sqlite_api.py
```

### B. Deploy the UNO Q Hub Backend (`10.42.0.1:8082`)
Follow [uno-q-hub/UNO_Q_DEPLOYMENT.md](uno-q-hub/UNO_Q_DEPLOYMENT.md):
1. Copy `uno-q-hub/hub_sqlite_api.py` and `uno-q-hub/dashboard_live_widget.js` to `/home/arduino/itantra-edge/`.
2. Create and enable `/etc/systemd/system/itantra-hub-api.service` on port `8082`.
3. Verify health: `curl -s http://10.42.0.1:8082/api/status`.

### C. Flash the XIAO ESP32-S3 + SX1262 LoRa Bridge (Optional)
Follow [firmware/xiao_sx1262_snetra_bridge/README.md](firmware/xiao_sx1262_snetra_bridge/README.md) with `USB CDC On Boot: Enabled` in Arduino IDE.

---

## 5. Data, Models, and Components

### Offline AI Models & Language Packs
- **Speech Recognition (ASR):** Vosk `model-en` (English), Whisper Small INT8 (`sherpa-onnx`), AI4Bharat `indicconformer-600m-int8` (Hindi, Tamil, Telugu, Kannada, Malayalam).
- **Translation:** AI4Bharat `indictrans2-en-indic-int8` & `indictrans2-indic-en-int8` + deterministic offline safety-intent reconstruction.
- **Neural Voice Synthesis (TTS):** Piper Lessac (`en`, 22,050 Hz), Piper Priyamvada (`hi`, 22,050 Hz), AI4Bharat Rasa (`ta`, `te`, `kn`, `ml`, 24,000 Hz), plus bundled eSpeak NG 1.52.0 fallback.

*(Large `.onnx` / `.bin` / `.aar` / `.so` model weights are excluded from Git via `.gitignore` and packaged via `tools/install-offline-neural-voices.ps1` and the `complete` APK build.)*

### Hardware Components (PoC Reference List)
| Component | Role in PoC | Approx. Unit Cost (INR) |
|---|---|---|
| Arduino UNO Q (Linux SBC + Hotspot) | Central offline hub (`10.42.0.1:8082` & `:8080`) | ~₹4,500 – ₹6,500 |
| 2× Android Smartphones (Survivor & Rescuer) | Offline AI speech, translation, SOS & chat clients | Existing / ~₹5,000+ each |
| 2× Seeed Studio XIAO ESP32-S3 + Wio-SX1262 | Long-range IN865 (865.2 MHz) LoRa USB-CDC bridge | ~₹1,600 – ₹2,200 each |
| USB-C OTG Cable & Antennas (868/915 MHz tuned) | Smartphone-to-XIAO connection & RF link | ~₹300 – ₹500 |

---

## 6. Results & Honest Limitations

### Verified Results
- **Android Unit Tests & Build:**
  - `.\gradlew.bat :app:testDebugUnitTest :app:assembleComplete` → `BUILD SUCCESSFUL` (`app-complete.apk` = `2,109,820,711` bytes).
  - `.\gradlew.bat :app:testDebugUnitTest --tests "org.itantra.app.transport.HubWifiTransportTest"` → `BUILD SUCCESSFUL`.
- **On-Device Offline ASR & Neural TTS (Tested live on OPPO `CPH2729`, `arm64-v8a`):**
  - `iTantraASR: model_ready language=en loadMs=1156`.
  - All 6 neural voices synthesized and played via `AudioTrack` with zero errors (`en` 370 ms / 41,284 B, `hi` 990 ms / 53,248 B, `kn` 1,584 ms / 52,736 B, `ml` 570 ms / 43,008 B, `ta` 487 ms / 37,376 B, `te` 741 ms / 56,320 B).
- **Live UNO Q Hub Integration (Tested on `CPH2729` connected to `iTantra-EDGE`, `10.42.0.207` → `10.42.0.1:8082`):**
  - `GET /api/status` → `HTTP/1.1 200 OK` (`hub_api_version: 2`, `sos_enabled: true`).
  - Demo text message (`221 B` payload / `493 B` wire TX) → progressed to **`delivered`**.
  - Live `SOS` (`Medical Emergency`, real GPS `12.92178, 80.24084 ±100 m`, battery `24%`, `372 B` payload / `727 B` wire TX) → progressed to **`delivered`**.

### Where It Fails / Current Limitations
1. **Direct Android-to-LoRa Protocol Mismatch:** `LoraTransport.kt` currently sends `SnetraPacketCodec` Base64 frames rather than the `STATUS` / `MSG <text>` / `SOS <text>` (1–80 ASCII) line protocol used by the latest ESP32 serial firmware, and has not been hardware-tested against physical LoRa nodes (`1DAD4F7C` / `488FEE68`).
2. **BLE LoRa Bridge:** USB-C CDC serial is implemented (`UsbCdcDriver.kt`); BLE-to-LoRa bridging is not implemented.
3. **Rescuer Reply Loop on `itantra-offline`:** `itantra-offline` SSID matching was added and unit-tested, while live physical testing was observed on `iTantra-EDGE` (outbound text & SOS `delivered`); receiving a fresh live rescuer reply requires an active Rescuer client on `10.42.0.1:8082`.
4. **Offline ASR Coverage:** 6 languages (`en`, `hi`, `ta`, `te`, `kn`, `ml`) have local ASR; `gu`, `mr`, `or`, `bn` use typed input + safety-intent / eSpeak fallback.

---

## 7. Demo and Pitch Links

- **Demo Video:** `[Add Demo Video URL here]`
- **Pitch Deck:** `[Add Pitch Deck URL here]`

---

## 8. Team

| Member | Role & Contributions |
|---|---|
| `[Member 1]` | Android App, Offline AI Speech/Translation & UI |
| `[Member 2]` | Arduino UNO Q Hub Backend (`8082`), SQLite Routing & Dashboard |
| `[Member 3]` | XIAO ESP32-S3 + SX1262 LoRa Firmware & Hardware Integration |
| `[Member 4]` | Testing, Field Evaluation & Documentation |
