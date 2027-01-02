# Coretastic – Projektstand und Regeln

Eigene Firmware und Android-App, die MeshCore und Meshtastic mit einem Funkchip (SX1262) im schnellen Wechsel nutzt.
Antworten und Oberfläche auf Deutsch, Abkürzungen in Klammern auflösen, keine Fachsprache. Nutzung sparen: kleine Pakete, nach jedem Paket stoppen und testen lassen.

## Aufbau
- `firmware/src/scan.h` Netzwechsel per CAD, `duty.h` 10 % Sendezeit, `frame.h` Bluetooth-Häppchen, `text.h` öffentliche Nachrichten entschlüsseln und umbrechen, `battery.h` Ladestand (alle ohne Arduino, getestet in `firmware/test`)
- `firmware/src/main.cpp` Ablauf; `plat.h`, `plat_esp.cpp` (V3, V4), `plat_nrf.cpp` (T114) Geräteunterschiede
- `app/src/de/coretastic/app/`: `Proto` Pakete und Verschlüsselung, `Link` Bluetooth, `Esp`/`Usb`/`Uf2`/`Flasher` Aufspielen und Sichern, `MainActivity` Oberfläche (reines Java, keine Bibliotheken, minSdk 24)
- `flasher/` Web-Flasher, online unter https://spikezoid.github.io/coretastic-/ ; auch `datenschutz.html` (bei neuen Datenflüssen anpassen), `store/` Play-Store-Texte

## Bauen
Im Chat-Arbeitsbereich sind die Werkzeuge für ESP32 und Android gesperrt, deshalb baut GitHub Actions (`gh run list`, `gh run view`):
- `build.yml`: drei Firmwares und Web-Flasher (Veröffentlichung nur von `main`)
- `app.yml`: Tests, unsignierte APK und AAB im Branch `app-build`
- `app-start.yml`: Start im Emulator, Bilder und `crash.txt` im Branch `app-bilder`
Artefakte lassen sich nicht herunterladen, daher die Branches. Größere Umbauten auf einem eigenen Branch bauen (in `branches:` eintragen), dann nach `main`.
Lokal testbar: `g++ firmware/test/test_scan.cpp` und `test_text.cpp`, `app/test/flash_test.py`, `app/test/web_test.py` mit und ohne `neu` (Chrome + playwright), `vectors.py | T.java`, `send_check.py`.
Signieren: `zipalign`, dann `apksigner` (APK), `jarsigner` (AAB) mit dem Upload-Schlüssel, den der Nutzer als ZIP anhängt. Schlüssel und Passwort NIE ins Repository. Bei jedem Update `versionCode` erhöhen (zuletzt 6). `zipalign` und `apksigner` gibt es per `apt-get install`.

## Bluetooth-Protokoll (Stand Firmware und App 0.4.0, Protokollnummer 1)
Dienst `c07e7a57-1c00-4b1e-9e5d-c0de0000000x`, Kopplung mit PIN vom Display. Rahmen: `[Nr][Teil<<4|Anzahl][Daten]`.
Gerät → App: `P` Paket (Netz 0=MC/1=MT, RSSI, SNR*4, Alter ms, bootId, id, Rohdaten), `S` Status als JSON, `R` Sendeergebnis (rid, Code 0–5), `O` Gerät schaltet sich aus.
App → Gerät: `T`, Netz, rid, Rohpaket; sonst Text: `hist`, `status`, `reset`, `mode both|mc|mt`, `peak`, `net`, `defaults`, `off`, `app <Protokollnummer>` (nach dem Verbinden).
Status neu in 0.4: `proto`, `bat` (Millivolt), `pct` (-1 = kein Akku), `usb` (-1 = nicht messbar).
Protokollnummer: `PROTO` in `main.cpp` und `Proto.java`, 0.3 = 0, 0.4 = 1. Bei jeder Änderung am Protokoll um 1 erhöhen. App und Firmware müssen immer mit der Nummer davor und danach zusammenarbeiten: neue Felder und Befehle nur ergänzen, Unbekanntes ignorieren, neue Funktionen erst ab passender Nummer anbieten. `Proto.versions` warnt bei größerem Abstand.
Die App baut und entschlüsselt alle Pakete. Die Firmware kennt nur die beiden öffentlichen Schlüssel, um Nachrichten ohne Handy auf dem Display zu zeigen.

## Seit 0.4
- Taste kurz: Pop-up schließen, sonst Betriebsart; 2 s halten und loslassen: aus; Taste weckt (Neustart).
- Aufspielen behält 0x9000–0xE000 (PIN, Kopplung, Einstellungen), wenn die Speicheraufteilung gleich ist und dort „coretastic“ steht (`Esp.keeps`, `keeps` in `flow.js`). App 0.3.1 löscht den Bereich noch. Aufteilung und gespeicherte Formate (`net2`, `mode2`, `pin`) deshalb nicht ohne Übergang ändern.
- U8g2 kommt direkt von GitHub, weil der Paketdienst 2.36.5 nicht mehr fand.
- Nur gebaut und simuliert, noch nicht auf Hardware getestet: Ausschalten, Stromverbrauch im Aus, Wecken, Akkuwerte, Pop-up, Update mit Behalten.

## Auf echter Hardware gesehen (V3, 28.12.2026)
Web-Flasher, Display, Kopplung, Senden ohne Funkfehler, MeshCore-Empfang funktionieren. Takt 47 ms. In 87 min: MC 8 Pakete / 2060 Fehlalarme, MT 0 Pakete / 3410 Fehlalarme (rund 2–3 % der Prüfungen, etwa 9 % der Zeit taub).
Offen: warum Meshtastic 0 Pakete (niemand da, andere Voreinstellung oder Erkennung zu schwach). V4, T114, Aufspielen vom Handy, Sicherung zurückspielen: ungetestet.
Android merkt sich Dienste und Kopplung früherer Firmware (gleiche Adresse): `Link.stale()` behandelt das.

## Fahrplan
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
