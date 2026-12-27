# Coretastic (Test 0.1.0)

Ein Heltec WiFi LoRa 32 V3 hört MeshCore und Meshtastic im schnellen Wechsel. Diese Testversion **empfängt nur** und zählt Pakete.

- `firmware/` Testfirmware (PlatformIO). Bauen: `pio run -d firmware`
- `flasher/` Web-Flasher (Chrome/Edge)
- `app/` Android-App. Bauen: `gradle :app:bundleRelease`
- `.github/workflows/build.yml` baut die Firmware und veröffentlicht den Web-Flasher auf GitHub Pages

## Geprüft
- Wechsellogik gegen einen simulierten Funkchip (`firmware/test/test_scan.cpp`)
- Lesen und Entschlüsseln mit Prüfpaketen (`python3 app/test/vectors.py | java T`)
- Firmware nur auf Schreib- und Typfehler geprüft, **noch nicht für den Heltec kompiliert oder darauf getestet**
- App gebaut, **noch nicht auf einem Handy getestet**

## Bedienung
Taste PRG kurz: beide Netze / nur MeshCore / nur Meshtastic. Taste PRG lang: Zähler auf null.
Befehle per USB (115200 Baud): `mode both|mc|mt`, `peak mc|mt 15..40`, `net mc|mt <MHz> <kHz> <SF>`, `reset`, `defaults`, `status`

Unabhängiges Projekt, nicht mit Meshtastic oder MeshCore verbunden. Enthält esptool-js (Apache-2.0).
