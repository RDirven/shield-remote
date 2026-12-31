# Shield afstandsbediening

Android-app voor eigen gebruik om NVIDIA Shields te bedienen via het Android TV Remote-protocol v2:
meerdere Shields, aan/uit, D-pad, volume, afspelen, typen, een app-raster per Shield en updates via GitHub.

- `:protocol` – koppelen, TLS, berichten en verbinding. Puur Kotlin, zonder Android of interface.
- `:app` – Jetpack Compose-interface, versleutelde opslag en mDNS.

| Opdracht | Doel |
| --- | --- |
| `gradlew :protocol:test` | Tests van de protocollaag |
| `gradlew :app:assembleDebug` | APK bouwen (`app/build/outputs/apk/debug`) |
| `gradlew :protocol:runFakeShield` | Nagebouwde Shield; vanuit de emulator bereikbaar op 10.0.2.2 |

## Nieuwe versie uitbrengen

Commit de wijzigingen en draai `.\release.ps1 1.0.1 "Wat er nieuw is"`. Dat test, bouwt en publiceert een
GitHub-release. De app zoekt elke zes uur, of via Instellingen, naar een nieuwere release. Dat werkt zonder
inloggen, dus alleen als de repository openbaar is.

## Goed om te weten

- Google schakelde `market://launch` in 2026 grotendeels uit. Daarom probeert de app per app meerdere links
  (`AppCatalog.kt`) en onthoudt hij per Shield welke werkte.
- De Shield meldt niet of getypte tekst is aangekomen.

Geeft Gradle "Unable to establish loopback connection"? Zet dan eerst
`JAVA_TOOL_OPTIONS=-Djdk.net.unixdomain.tmpdir=C:/Users/<naam>/.gradle`.

Updates over een bestaande installatie heen werken alleen met dezelfde debug-sleutel
(`%USERPROFILE%\.android\debug.keystore`). Raakt die kwijt, dan moet de app er eerst af en koppel je opnieuw.

Herkomst en licenties van de proto-bestanden: zie `protocol/NOTICE.md`.
