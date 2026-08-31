# iTantra firmware relay reference

This directory demonstrates how an OEM or authorized Android platform integrator can include
the small `org.itantra.relay` service in a signed system image. It is not an OTA package and
cannot modify unprovisioned public phones.

## Runtime behaviour

- No launcher activity is advertised, so there is no app-drawer icon.
- `LOCKED_BOOT_COMPLETED`, `BOOT_COMPLETED`, and package replacement start the relay.
- Android still exposes the package in Settings/ADB for accountability.
- A low-importance foreground notification makes active radio use visible.
- Message frames are forwarded from memory; the service stores only its random relay identity.
- Packet ID, age, hop limit, maximum frame size, and duplicate limits bound forwarding.

## AOSP integration

1. Build `:relay:assembleRelease` with the OEM/platform signing configuration.
2. Place the resulting APK at `vendor/itantra/ITantraRelay.apk` and the files in this directory
   under `vendor/itantra` in the Android source tree.
3. In the product makefile, inherit `vendor/itantra/product/itantra_relay_product.mk`.
4. Replace `presigned: true` with the product certificate configuration for production.
5. Review the default-permission grants against the target Android version and OEM policy.
6. Build, sign, and distribute the complete firmware using the OEM update mechanism.

For the locked Sony demonstration, install the debug compatibility APK, grant its runtime
permissions with ADB, and start the service once. The package has no launcher icon and its boot
receiver requests automatic restart. This proves the application logic but is not represented
as an OEM-signed firmware installation.
