# XIAO ESP32S3 + Wio SX1262 LoRa Bridge Firmware
### For iTantra & S-NeTRA Low-Bitrate Tactical Radio

This firmware turns the **Seeed Studio XIAO ESP32S3 + Wio SX1262** kit into a plug-and-play USB-C LoRa dongle for Android phones running iTantra.

---

## 1. Hardware Pinout
The sketch uses the hardware pinout for the Seeed Studio XIAO ESP32S3 with Wio SX1262:

| SX1262 Pin | XIAO ESP32S3 Pin | GPIO | Description |
| :--- | :--- | :--- | :--- |
| **NSS (CS)** | `D1` | GPIO 2 | SPI Chip Select |
| **RST** | `D0` | GPIO 1 | Hardware Reset |
| **BUSY** | `D2` | GPIO 3 | Busy Indicator |
| **DIO1** | `D3` | GPIO 4 | Interrupt / Packet Ready |
| **SCK** | `D8` | GPIO 7 | SPI Clock |
| **MISO** | `D9` | GPIO 8 | SPI Master In / Slave Out |
| **MOSI** | `D10` | GPIO 9 | SPI Master Out / Slave In |

---

## 2. RF Parameters (India IN865 Band)

- **Frequency:** `865.20 MHz` (within the legal 865.0 - 867.0 MHz band in India)
- **Bandwidth:** `125 kHz`
- **Spreading Factor:** `SF9` (5 to 10 km range in disaster terrain)
- **Coding Rate:** `4/5`
- **Output Power:** `+22 dBm` (Maximum supported by SX1262)
- **Sync Word:** `0x1424` (Private network sync word for iTantra)

---

## 3. How to Flash with Arduino IDE (Quickest)

1. **Install Arduino IDE:** [arduino.cc/en/software](https://www.arduino.cc/en/software)
2. **Add ESP32 Board URL:**
   - Go to `File -> Preferences`.
   - In "Additional Boards Manager URLs", add:
     `https://raw.githubusercontent.com/espressif/arduino-esp32/gh-pages/package_esp32_index.json`
3. **Install Board Package:**
   - Go to `Tools -> Board -> Boards Manager`.
   - Search for **esp32** by Espressif Systems and click **Install**.
   - Select Board: `Tools -> Board -> esp32 -> XIAO_ESP32S3`.
4. **Install RadioLib:**
   - Go to `Sketch -> Include Library -> Manage Libraries...`
   - Search for **RadioLib** (by Jan Gromes) and click **Install**.
5. **Set Board Options:**
   - `USB CDC On Boot`: **Enabled** *(Important for Android USB-C communication)*
   - `Upload Mode`: **USB-OTG (TinyUSB) or Hardware CDC**
6. **Connect & Upload:**
   - Plug the XIAO ESP32S3 into your PC via USB-C.
   - Select the COM port under `Tools -> Port`.
   - Click **Upload**.
7. Repeat for your 2nd XIAO board.

---

## 4. How it Operates with Android

1. Plug the XIAO ESP32S3 into your phone's USB-C port using an OTG adapter or USB-C to USB-C cable.
2. iTantra detects the dongle, posts a notification: *"iTantra LoRa Dongle Connected"*, and switches to LoRa mode.
3. Voice messages spoken in push-to-talk are compressed to ~60 bytes by S-NeTRA and beamed over LoRa to the other phone up to 10 km away!
