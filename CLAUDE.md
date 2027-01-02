# Coretastic – Projektstand und Regeln

Eigene Firmware und Android-App, die MeshCore und Meshtastic mit einem Funkchip (SX1262) im schnellen Wechsel nutzt.
Antworten und Oberfläche auf Deutsch, Abkürzungen in Klammern auflösen, keine Fachsprache. Nutzung sparen: kleine Pakete, nach jedem Paket stoppen und testen lassen.

## Aufbau
- `firmware/src/scan.h` Netzwechsel per CAD, `duty.h` 10 % Sendezeit, `frame.h` Bluetooth-Häppchen (alle ohne Arduino, getestet in `firmware/test`)
- `firmware/src/main.cpp` Ablauf; `plat.h`, `plat_esp.cpp` (V3, V4), `plat_nrf.cpp` (T114) Geräteunterschiede
- `app/src/de/coretastic/app/`: `Proto` Pakete und Verschlüsselung, `Link` Bluetooth, `Esp`/`Usb`/`Uf2`/`Flasher` Aufspielen und Sichern, `MainActivity` Oberfläche (reines Java, keine Bibliotheken, minSdk 24)
- `flasher/` Web-Flasher, online unter https://spikezoid.github.io/coretastic-/ ; auch `datenschutz.html` (bei neuen Datenflüssen anpassen), `store/` Play-Store-Texte

## Bauen
Im Chat-Arbeitsbereich sind die Werkzeuge für ESP32 und Android gesperrt, deshalb baut GitHub Actions (`gh run list`, `gh run view`):
- `build.yml`: drei Firmwares und Web-Flasher (Veröffentlichung nur von `main`)
- `app.yml`: Tests, unsignierte APK und AAB im Branch `app-build`
- `app-start.yml`: Start im Emulator, Bilder und `crash.txt` im Branch `app-bilder`
Artefakte lassen sich nicht herunterladen, daher die Branches. Größere Umbauten auf einem eigenen Branch bauen (in `branches:` eintragen), dann nach `main`.
Lokal testbar: `g++ firmware/test/test_scan.cpp`, `app/test/flash_test.py`, `app/test/web_test.py` (Chrome + playwright), `vectors.py | T.java`, `send_check.py`.
Signieren: `zipalign`, dann `apksigner` (APK), `jarsigner` (AAB) mit dem Upload-Schlüssel, den der Nutzer als ZIP anhängt. Schlüssel und Passwort NIE ins Repository. Bei jedem Update `versionCode` erhöhen (zuletzt 5).

## Bluetooth-Protokoll (Stand Firmware 0.3.0, App 0.3.1)
Dienst `c07e7a57-1c00-4b1e-9e5d-c0de0000000x`, Kopplung mit PIN vom Display. Rahmen: `[Nr][Teil<<4|Anzahl][Daten]`.
Gerät → App: `P` Paket (Netz 0=MC/1=MT, RSSI, SNR*4, Alter ms, bootId, id, Rohdaten), `S` Status als JSON, `R` Sendeergebnis (rid, Code 0–5).
App → Gerät: `T`, Netz, rid, Rohpaket; sonst Text: `hist`, `status`, `reset`, `mode both|mc|mt`, `peak`, `net`, `defaults`.
Die App baut und entschlüsselt alle Pakete, die Firmware kennt keine Schlüssel.

## Auf echter Hardware gesehen (V3, 28.12.2026)
Web-Flasher, Display, Kopplung, Senden ohne Funkfehler, MeshCore-Empfang funktionieren. Takt 47 ms. In 87 min: MC 8 Pakete / 2060 Fehlalarme, MT 0 Pakete / 3410 Fehlalarme (rund 2–3 % der Prüfungen, etwa 9 % der Zeit taub).
Offen: warum Meshtastic 0 (niemand da, andere Voreinstellung oder Erkennung zu schwach). V4, T114, Aufspielen vom Handy, Sicherung zurückspielen: ungetestet.
Android merkt sich Dienste und Kopplung früherer Firmware (gleiche Adresse): `Link.stale()` behandelt das.

## Fahrplan
**0.4** Ausschalten (App-Befehl und langer Tastendruck, Wecken per Taste; heute ist lang = Zähler auf null), Akkuanzeige (V3: GPIO1, Steuerpin 37, Polung je nach Revision prüfen; T114: Pin 4, Steuerpin 6, Faktor 4,9), Nachrichten-Pop-up auf dem Display (Text muss die App schicken oder die Firmware die öffentlichen Schlüssel kennen, damit es ohne Handy geht), Protokollnummer im Status: App und Firmware müssen ab 0.4 immer mit der Version davor und danach zusammenarbeiten. Aufspielen von Updates soll PIN, Kopplung und Einstellungen behalten (heute löscht das Gesamtabbild den Bereich 0x9000).
**0.5** Eigene Kanäle in beiden Netzen (Name + Schlüssel; MeshCore-Hashtag-Kanäle), unverschlüsselte Inhalte überall anzeigen, MeshCore-Pfad mit 1, 2 oder 3 Byte, Dauerempfang statt Wechsel, wenn nur ein Netz gewählt ist.
**0.6** Suchlauf über alle Meshtastic-Voreinstellungen, Auswahl zum Hören, Senden in einer oder mehreren. Im Dualbetrieb sind ShortFast (8 ms Vorlauf), ShortSlow (16 ms) und MediumFast (33 ms) kürzer als der Takt, das muss die App ehrlich sagen.
**Danach** Kontakte, private Nachrichten, MeshCore-Räume, Position und weitere Einstellungen, Repeater, weitere Geräte mit SX1262 (gruppenweise, als ungetestet markiert).
Play Store: zuerst interner Test; das Hochladen macht der Nutzer.

## Festlegungen
- Version gegenüber anderen Netzteilnehmern: aktuelle, geprüfte Meshtastic- bzw. MeshCore-Nummer mit Zusatz `-coretastic`, nie ohne Zusatz.
- Gesendet wird nur in 869,40–869,65 MHz, 10 % Sendezeit für beide Netze zusammen, ein Sendevorgang nur bei freiem Kanal.
- Eigene Meshtastic-Kennung, nicht die der früheren Firmware.
- Vor dem Überschreiben Sicherung anbieten; ohne Sicherung nur nach zweiter Bestätigung.
- Nicht behaupten, etwas sei auf Hardware getestet, wenn es nur simuliert ist.
