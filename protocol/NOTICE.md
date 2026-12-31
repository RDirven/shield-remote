# Herkomst van protocolbestanden

- `src/main/proto/polo.proto` en `remotemessage.proto` komen uit
  [tronikos/androidtvremote2](https://github.com/tronikos/androidtvremote2) (Apache-2.0),
  commit `387de891bd7d0cacf44ede7841470db153c53009`.
  - `polo.proto` is oorspronkelijk van Google (google-tv-pairing-protocol).
  - `remotemessage.proto` komt oorspronkelijk uit
    [louis49/androidtv-remote](https://github.com/louis49/androidtv-remote) (MIT).
  - Wijziging hier: `java_package` en `java_outer_classname` toegevoegd aan `remotemessage.proto`.
- De Kotlin-code is een eigen implementatie op basis van het gedrag van androidtvremote2.
