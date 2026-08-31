# iTantra two-phone connection guide

Both phones must have the same current iTantra APK installed and open. The phones do not need internet access. Android radio pairing is only the first stage; wait until iTantra shows **Encrypted iTantra handshake — VERIFIED** before sending.

## Wi-Fi Direct

1. Turn on Wi-Fi and Location on both physical Android phones. The phones do not need to join a Wi-Fi network.
2. Open iTantra on both phones and allow **Nearby devices** when requested.
3. On each phone, open **Link** and select **Wi-Fi Direct**.
4. Tap **Start connection** on both phones.
5. When a phone appears, tap it on only one of the phones.
6. Accept Android's Wi-Fi Direct invitation if Android displays one. Previously trusted phones may connect without another popup.
7. Wait for both checks: **Android Wi-Fi Direct — PAIRED** and **iTantra app handshake — VERIFIED**.
8. Tap **Test connection**. A round-trip time confirms the data path.
9. Tap **Open contacts & message**, choose the connected person, then type or hold push-to-talk.

If normal negotiation repeatedly fails between different Android brands, expand **Request not appearing?**. On the newer phone tap **Make this phone the host**; on the older phone tap **Start connection** and select the newer phone.

The app automatically retries Android `BUSY` and `ERROR` responses three times, clearing stale P2P groups between attempts. If all recovery attempts fail, turn Wi-Fi off and back on on both phones, confirm Location is enabled, disable any hotspot/VPN, then use compatibility host mode.

## Bluetooth Classic

1. Turn on Bluetooth on both physical Android phones.
2. Open iTantra on both phones and allow **Nearby devices**. On Android 12 or newer this covers scan, connect and visibility.
3. Open **Link** and select **Bluetooth** on both phones.
4. Choose Phone B as the receiver. On Phone B tap **Wait for Phone A**, then allow Android to make it visible for five minutes. Keep iTantra open.
5. On Phone A tap **Scan for Phone B**.
6. Select Phone B under **Phones found**.
7. For a first connection, confirm the matching Android Bluetooth pairing prompt on both phones. Reconnection to a paired phone normally skips this step.
8. Wait for **Bluetooth radio socket — CONNECTED** and **Encrypted iTantra handshake — VERIFIED**.
9. Tap **Test connection**, then **Open contacts & message**. Text, voice-to-text, translation, receiver speech, history and delivery/read indicators use the same chat screen as Wi-Fi Direct.

## Quick troubleshooting

- Android Emulator cannot provide a real Wi-Fi Direct or Bluetooth Classic peer. Use two physical phones for radio testing.
- Bluetooth scan only finds a new phone while Phone B is discoverable. If five minutes elapsed, tap **Wait for Phone A** again.
- If Phone B is already paired, it is listed immediately even when it is not currently visible. Phone B must still have iTantra waiting for the RFCOMM service before Phone A connects.
- If Android shows a device but iTantra never becomes **VERIFIED**, the other phone either is not running iTantra, has a different build, or is not in the correct wait/host role.
- Discovery reduces Bluetooth bandwidth. iTantra cancels scanning before it opens the message socket.
- Bluetooth Classic is a one-to-one fallback bearer in this build. Wi-Fi Direct remains the multi-client relay bearer.
