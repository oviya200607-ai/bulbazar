/*
 * ============================================================================
 * iTantra / S-NeTRA
 * XIAO ESP32-S3 + Wio-SX1262
 * USB-C <-> LoRa Bidirectional Bridge
 * ============================================================================
 *
 * HARDWARE
 *   - Seeed Studio XIAO ESP32S3
 *   - Seeed Studio Wio-SX1262
 *
 * SAME FIRMWARE:
 *   Flash this exact firmware to BOTH dongles.
 *
 * DATA FLOW
 *   Android Phone <-> USB-C <-> ESP32-S3 <-> SPI <-> SX1262 <-> LoRa RF
 *
 * USB COMMANDS
 *   ~sn1:<payload>   - Transmit S-NeTRA packet over LoRa
 *   PING             - Health check (returns PONG)
 *   STATUS           - Returns radio status and telemetry
 *   ID               - Returns unique dongle ID
 *   RADIO            - Returns RF parameters
 *
 * USB RESPONSES
 *   +TX:SUCCESS,LEN=...,TIME=...
 *   +TX:FAILED,CODE=...
 *   +RX:~sn1:...
 *   +TELEM:RSSI=...,SNR=...,LEN=...
 *   +STATUS:...
 * ============================================================================
 */

#include <SPI.h>
#include <RadioLib.h>

// ============================================================================
// WORKING Wio-SX1262 + XIAO ESP32-S3 PIN MAPPING
// ============================================================================

#define LORA_NSS    41
#define LORA_DIO1   39
#define LORA_RST    42
#define LORA_BUSY   40

// ESP32-S3 hardware SPI
#define LORA_SCK     7
#define LORA_MISO    8
#define LORA_MOSI    9

// ============================================================================
// RADIO CONFIGURATION (IN865 Band)
// ============================================================================

#define RF_FREQUENCY       865.2
#define RF_BANDWIDTH      125.0
#define RF_SPREADING        9
#define RF_CODING_RATE      5        // 4/5
#define RF_SYNC_WORD       0x12
#define RF_OUTPUT_POWER     20       // +20 dBm
#define RF_PREAMBLE_LEN      8
#define RF_TCXO_VOLTAGE    1.8
#define RF_USE_LDO        false

// ============================================================================
// APPLICATION SETTINGS
// ============================================================================

#define MAX_USB_LINE        512
#define MAX_LORA_PACKET     255
#define STATUS_INTERVAL_MS  5000

// ============================================================================
// RADIO OBJECT
// ============================================================================

SX1262 radio = new Module(
  LORA_NSS,
  LORA_DIO1,
  LORA_RST,
  LORA_BUSY
);

// ============================================================================
// STATE
// ============================================================================

// USB receive buffer
String usbBuffer = "";

// Status timer
unsigned long lastStatusTime = 0;

// Statistics
uint32_t txCount = 0;
uint32_t rxCount = 0;
uint32_t txFailCount = 0;
uint32_t crcErrorCount = 0;

// Unique node ID derived from ESP32 eFuse MAC
String dongleID;

// Interrupt flag for LoRa reception
volatile bool loraPacketReceived = false;

// ISR for DIO1
#if defined(ESP8266) || defined(ESP32)
  ICACHE_RAM_ATTR
#endif
void onLoraDio1() {
  loraPacketReceived = true;
}

// ============================================================================
// HELPER: GENERATE DONGLE ID
// ============================================================================

String makeDongleID() {
  uint64_t chipId = ESP.getEfuseMac();
  uint32_t lower = (uint32_t)(chipId & 0xFFFFFFFF);
  char id[32];
  snprintf(id, sizeof(id), "ITN-%08lX", (unsigned long)lower);
  return String(id);
}

// ============================================================================
// HELPER: PRINT STATUS
// ============================================================================

void printStatus() {
  Serial.print(F("+STATUS:READY"));
  Serial.print(F(",ID="));
  Serial.print(dongleID);
  Serial.print(F(",BAND=IN865"));
  Serial.print(F(",FREQ="));
  Serial.print(RF_FREQUENCY, 1);
  Serial.print(F(",BW="));
  Serial.print(RF_BANDWIDTH, 1);
  Serial.print(F(",SF="));
  Serial.print(RF_SPREADING);
  Serial.print(F(",CR=4/5"));
  Serial.print(F(",PWR="));
  Serial.print(RF_OUTPUT_POWER);
  Serial.print(F(",TX="));
  Serial.print(txCount);
  Serial.print(F(",RX="));
  Serial.print(rxCount);
  Serial.print(F(",TXFAIL="));
  Serial.print(txFailCount);
  Serial.print(F(",CRCERR="));
  Serial.println(crcErrorCount);
}

// ============================================================================
// HELPER: PUT RADIO INTO RECEIVE MODE
// ============================================================================

bool restartReceive() {
  int state = radio.startReceive();
  if (state != RADIOLIB_ERR_NONE) {
    Serial.print(F("+RXMODE:FAILED,CODE="));
    Serial.println(state);
    return false;
  }
  return true;
}

// ============================================================================
// TRANSMIT DATA RECEIVED FROM PHONE
// ============================================================================

void transmitPhonePacket(const String &packet) {
  if (packet.length() == 0) {
    return;
  }

  if (packet.length() > MAX_LORA_PACKET) {
    Serial.println(F("+TX:FAILED,CODE=PAYLOAD_TOO_LARGE"));
    return;
  }

  if (!packet.startsWith("~sn1:")) {
    Serial.println(F("+TX:FAILED,CODE=INVALID_PACKET_PREFIX"));
    return;
  }

  Serial.print(F("+TX:START,LEN="));
  Serial.println(packet.length());

  // Stop continuous RX before TX
  radio.standby();

  unsigned long txStart = millis();
  int state = radio.transmit(packet.c_str());
  unsigned long txTime = millis() - txStart;

  if (state == RADIOLIB_ERR_NONE) {
    txCount++;
    Serial.print(F("+TX:SUCCESS"));
    Serial.print(F(",LEN="));
    Serial.print(packet.length());
    Serial.print(F(",TIME="));
    Serial.println(txTime);
  } else {
    txFailCount++;
    Serial.print(F("+TX:FAILED,CODE="));
    Serial.print(state);
    Serial.print(F(",TIME="));
    Serial.println(txTime);
  }

  // Clear any spurious RX flag triggered during TX
  loraPacketReceived = false;

  delay(10);
  restartReceive();
}

// ============================================================================
// PROCESS USB COMMAND
// ============================================================================

void processUsbCommand(String command) {
  command.trim();

  if (command.length() == 0) {
    return;
  }

  if (command == "PING") {
    Serial.println(F("PONG"));
    return;
  }

  if (command == "STATUS") {
    printStatus();
    return;
  }

  if (command == "ID") {
    Serial.print(F("+DONGLE:"));
    Serial.println(dongleID);
    return;
  }

  if (command == "RADIO") {
    Serial.println(F("+RADIO:FREQ=865.2,BW=125,SF=9,CR=4/5,SYNC=0x12"));
    return;
  }

  if (command.startsWith("~sn1:")) {
    transmitPhonePacket(command);
    return;
  }

  Serial.print(F("+ERROR:UNKNOWN_COMMAND="));
  Serial.println(command);
}

// ============================================================================
// PROCESS USB SERIAL INPUT
// ============================================================================

void processUsbSerial() {
  while (Serial.available()) {
    char c = (char)Serial.read();

    if (c == '\n' || c == '\r') {
      if (usbBuffer.length() > 0) {
        String command = usbBuffer;
        usbBuffer = "";
        processUsbCommand(command);
      }
      continue;
    }

    if (usbBuffer.length() >= MAX_USB_LINE) {
      usbBuffer = "";
      Serial.println(F("+ERROR:USB_BUFFER_OVERFLOW"));
      continue;
    }

    usbBuffer += c;
  }
}

// ============================================================================
// RECEIVE FROM LORA
// ============================================================================

void processLoRaReceive() {
  size_t length = radio.getPacketLength();

  if (length == 0) {
    restartReceive();
    return;
  }

  if (length > MAX_LORA_PACKET) {
    Serial.print(F("+RX:FAILED,CODE=PACKET_TOO_LARGE,LEN="));
    Serial.println(length);
    restartReceive();
    return;
  }

  uint8_t buffer[MAX_LORA_PACKET + 1];
  int state = radio.readData(buffer, length);
  buffer[length] = '\0';

  if (state == RADIOLIB_ERR_NONE) {
    rxCount++;
    float rssi = radio.getRSSI();
    float snr = radio.getSNR();

    Serial.print(F("+TELEM:RSSI="));
    Serial.print(rssi, 1);
    Serial.print(F(",SNR="));
    Serial.print(snr, 1);
    Serial.print(F(",LEN="));
    Serial.println(length);

    if (length >= 5 &&
        buffer[0] == '~' &&
        buffer[1] == 's' &&
        buffer[2] == 'n' &&
        buffer[3] == '1' &&
        buffer[4] == ':') {
      Serial.print(F("+RX:"));
      for (size_t i = 0; i < length; i++) {
        Serial.write(buffer[i]);
      }
      Serial.println();
    } else {
      Serial.print(F("+RX:IGNORED,NON_SN1,LEN="));
      Serial.println(length);
    }
  } else if (state == RADIOLIB_ERR_CRC_MISMATCH) {
    crcErrorCount++;
    Serial.println(F("+RX:CRC_ERROR"));
  } else {
    Serial.print(F("+RX:FAILED,CODE="));
    Serial.println(state);
  }

  restartReceive();
}

// ============================================================================
// SETUP
// ============================================================================

void setup() {
  Serial.begin(115200);
  delay(1500);

  dongleID = makeDongleID();

  Serial.println();
  Serial.println(F("=========================================="));
  Serial.println(F("        iTantra / S-NeTRA"));
  Serial.println(F("     LoRa USB Bridge Firmware"));
  Serial.println(F("=========================================="));
  Serial.print(F("Dongle ID: "));
  Serial.println(dongleID);

  SPI.begin(
    LORA_SCK,
    LORA_MISO,
    LORA_MOSI,
    LORA_NSS
  );
  Serial.println(F("SPI initialized."));

  Serial.println(F("Initializing SX1262..."));
  int state = radio.begin(
    RF_FREQUENCY,
    RF_BANDWIDTH,
    RF_SPREADING,
    RF_CODING_RATE,
    RF_SYNC_WORD,
    RF_OUTPUT_POWER,
    RF_PREAMBLE_LEN,
    RF_TCXO_VOLTAGE,
    RF_USE_LDO
  );

  if (state != RADIOLIB_ERR_NONE) {
    Serial.print(F("+ERROR:SX1262_INIT="));
    Serial.println(state);
    while (true) {
      delay(2000);
      Serial.print(F("+ERROR:SX1262_INIT="));
      Serial.println(state);
    }
  }

  // Enable SX1262 DIO2 RF switch
  state = radio.setDio2AsRfSwitch(true);
  if (state != RADIOLIB_ERR_NONE) {
    Serial.print(F("+ERROR:RF_SWITCH="));
    Serial.println(state);
    while (true) {
      delay(1000);
    }
  }

  // Attach DIO1 interrupt for packet reception
  radio.setDio1Action(onLoraDio1);

  // Start continuous receive
  state = radio.startReceive();
  if (state != RADIOLIB_ERR_NONE) {
    Serial.print(F("+ERROR:RX_START="));
    Serial.println(state);
    while (true) {
      delay(1000);
    }
  }

  Serial.println(F("+STATUS:READY"));
  Serial.print(F("+DONGLE:"));
  Serial.println(dongleID);
  Serial.println(F("+RADIO:FREQ=865.2,BW=125,SF=9,CR=4/5"));
  Serial.println(F("+BRIDGE:USB<->LORA"));
  Serial.println(F("+RX:LISTENING"));

  lastStatusTime = millis();
}

// ============================================================================
// MAIN LOOP
// ============================================================================

void loop() {
  // 1. USB -> LoRa
  processUsbSerial();

  // 2. LoRa -> USB (triggered by DIO1 interrupt or pin HIGH)
  if (loraPacketReceived || digitalRead(LORA_DIO1) == HIGH) {
    loraPacketReceived = false;
    processLoRaReceive();
  }

  // 3. Periodic status telemetry
  if (millis() - lastStatusTime >= STATUS_INTERVAL_MS) {
    lastStatusTime = millis();
    printStatus();
  }
}
