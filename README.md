# iTantra EDGE — Offline Multilingual Emergency Care & First-Responder Communication System

**Proof of Concept (PoC)** for the **CoERS & RBG Labs, IIT Madras — Road Safety Innovation Challenge & Hackathon 2027** ([coers.iitm.ac.in/road-safety-hackathon-2027](https://coers.iitm.ac.in/road-safety-hackathon-2027/)).

---

## 1. Theme and Problem

### Theme
**Emergency Care that Saves Crash Victims** *(Theme 3 — Crash Alerts, First-Responder Tools & Trauma-Care Readiness Infrastructure)*.

### Problem Definition
On Indian rural roads, ghat sections, and highway corridors, road crash fatalities are heavily driven by delays during the **"Golden Hour"**. When a crash occurs in a cellular dead zone or congested corridor, victims, bystanders, and first responders face three critical bottlenecks:
1. **Dead-Zone Communication Failure:** Standard calling, SMS, and emergency apps fail when cellular towers are absent, damaged, or unreachable along rural highways and ghats.
2. **Multilingual Triage & Distress Barriers:** Crash victims, interstate drivers, bystanders, and ambulance/highway-patrol responders frequently speak different regional languages (Tamil, Hindi, Telugu, Kannada, Malayalam, English). Typing under trauma or injury is slow and error-prone.
3. **Lack of Structured Crash Context:** First responders need immediate, actionable triage data—exact GPS coordinates, injury/fire/trapped category, crash-site photos, and voice updates—delivered reliably even over intermittent or low-bandwidth links.

---

## 2. Solution Overview

**iTantra EDGE** is an offline-first emergency care and first-responder communication suite combining an **Android Victim/Bystander & Responder App**, a **portable/vehicle-mounted Arduino UNO Q Edge Hub (`10.42.0.1:8082`)**, and **peer-to-peer / LoRa backup transports**:

- **Crash Victims & Bystanders (Survivor / `VICTIM` Role):** Connect automatically to a nearby patrol-vehicle, ambulance, or roadside **Arduino UNO Q** offline Wi-Fi hotspot (`itantra-offline` / `iTantra-EDGE`), speak or tap **SOS** in their own language, and transmit **Medical / Fire / Trapped SOS alerts**, **real GPS coordinates**, **crash-site photos**, **voice messages**, and **text**—with zero internet required and local SQLite outbox persistence if the link drops.
- **Ambulances, Highway Patrol & Trauma-Care Responders (`RESCUER` / Command Dashboard):** View isolated per-victim incident threads, active SOS alerts, GPS locations, and crash photos on the UNO Q web dashboard (`http://10.42.0.1:8080/`) or Rescuer Android client, and reply directly to guide bystanders or coordinate trauma-care dispatch.
- **Independent Receiver-Side Multilingual Output:** A victim or bystander can speak/type in **My Preferred Language** while the responder reads and hears incoming SOS alerts, location descriptions, and voice/text updates in **My Listening Language** using fully offline on-device ASR, IndicTrans2 translation, and neural TTS.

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
