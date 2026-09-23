# Offline six-language voice and translation

iTantra's base APK supports these six offline voice languages:

- English
- Hindi
- Tamil
- Telugu
- Kannada
- Malayalam

The APK bundles Whisper Small INT8 as the phone-optimized interactive English recognizer and as a safe Indic fallback. Additional verified model data can be installed beside the app:

- English: Whisper Small INT8 through sherpa-onnx for normal phone use. The Large-v3-Turbo Q5_0 file is retained only for controlled benchmarks because it was too slow and memory-heavy on the RMX3998.
- Hindi, Tamil, Telugu, Kannada and Malayalam: one shared AI4Bharat IndicConformer 600M INT8 encoder and CTC head through ONNX Runtime.

Only the selected recognizer is resident in RAM. Known profile/contact names are corrected locally when the decoded spelling or phonetics are close. Speech playback uses the bundled eSpeak fallback, with neural voice packs when present.

## Install premium speech recognition

Install the current APK first, enable USB debugging, and connect one phone. Then run:

```powershell
powershell -ExecutionPolicy Bypass -File .\tools\install-premium-offline-asr.ps1
```

Use `-DeviceSerial DEVICE_SERIAL` when multiple phones are attached. The first run downloads pinned open-source files to `.asr-model-packs`, verifies SHA-256, copies them to the selected phone, verifies the copy again, and stops the app. Reopen iTantra afterward. Python 3 is needed on the development PC on the first run: the script creates an ignored project-local environment with pinned ONNX 1.22.0 and performs the reviewed Android graph conversion described below. The phone never downloads a model. For an offline demonstration machine, prefill and verify the cache with `-CacheOnly`; installing from that cache does not require internet on either the PC or phone.

The published INT8 encoder contains 77 `ConvInteger` blocks, an operator Android's ARM ONNX Runtime does not implement. `tools/patch-ai4bharat-android-onnx.py` reproducibly replaces only those blocks with dequantize-plus-float-convolution blocks while leaving 217 attention `MatMulInteger` operations quantized. The installer accepts only the reviewed 652,629,376-byte output with SHA-256 `048997874bbad466336f622eeff7822ba7e1d110c3d32536a967a2f81e46e71b`. This converted model passed full preprocessor → encoder → CTC inference on a physical RMX3998; it is not an unverified runtime fallback.

The optional ASR pack is about 1.29 GB on disk. Keep roughly 2 GB free on each phone for the pack plus temporary verified copies. Interactive English does not load Large-v3-Turbo; Large-v3-Turbo and IndicConformer are never loaded together.

## Hey iTantra and OEM Wi-Fi Direct recovery

“Hey iTantra” is opt-in on the Link screen and runs a small local keyword spotter in a foreground microphone service. After the wake phrase, the selected premium recognizer captures one allow-listed command. If an APK update or Android force-stop ends the service, reopening iTantra restores it only when the user had enabled it previously and microphone permission still exists. Android may block opening an activity from the background; in that case the high-priority local notification remains the supported entry point.

Normal `WifiP2pManager` discovery remains the primary connection mechanism. The optional accessibility helper exists only for Samsung/Realme/Oppo firmware that does not make peers visible until its Wi-Fi Direct settings page is opened. The user must explicitly enable this service in Android Accessibility settings. Android delivers accessibility events to it only from the Settings package. It navigates Settings to Wi-Fi Direct, waits for the radio to advertise, returns to iTantra and retries the existing connection flow. It does not accept system pairing dialogs, select arbitrary peers, read personal content, or bypass Android security.

## Translation model

The suitable phone-side translation model is AI4Bharat IndicTrans2 distilled 200M, exported to dynamic INT8 ONNX. iTantra uses two direction packs:

- `hari31416/indictrans2-en-indic-dist-200M-ONNX-int8`
- `hari31416/indictrans2-indic-en-dist-200M-ONNX-int8`

English-to-Indic and Indic-to-English translations use one pass. Translation between two Indic languages uses English as the local pivot. Only one direction model stays loaded at a time to control RAM use on phones such as the Samsung M31.

The two packs total roughly 600 MB, so they are not committed to GitHub or duplicated inside the already large base APK. Once installed, they never require internet and remain in the app-specific external-files directory.

## Install on a connected test phone

Install the current iTantra APK first, enable USB debugging, and connect one phone. From the repository root run:

```powershell
powershell -ExecutionPolicy Bypass -File .\tools\install-indictrans2-six-language-packs.ps1
```

For a specific connected phone:

```powershell
powershell -ExecutionPolicy Bypass -File .\tools\install-indictrans2-six-language-packs.ps1 -Serial DEVICE_SERIAL
```

The script caches downloads in `.model-packs`, pushes both packs to the app's expected directory, and stops the app so the next launch sees a consistent pack. The emergency semantic templates and compact phrase translation remain available even when these optional neural packs are absent.

## Complete mentor-demo APK

When `.model-packs` and `.voice-model-packs` have both been populated, build the single-file demo edition with:

```powershell
.\gradlew.bat :app:packageNamedComplete
```

The result is written to `artifacts/iTantra-v0.25.0-complete-offline-demo.apk`. The complete build embeds the translation and neural voice files in the APK. Premium ASR remains a separate verified install because adding another ~1.29 GB to the existing complete APK would make deployment unreliable on Android package installers. On first launch the complete APK copies its embedded packs into Android's app-specific files directory and atomically activates each file. Keep the app open while the preparation screen is visible, then run the premium ASR installer once.

The earlier v0.24.18 complete APK was 1,324,801,172 bytes (about 1.32 GB). Re-measure v0.25.0 after building rather than reusing that number. Keep at least 4 GB free for the APK, extracted translation/voice assets, premium ASR data and atomic-copy headroom. Runtime memory is lower than installed size because inference loads only the active recognizer, required translation direction and selected voice engine.
