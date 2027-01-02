# Coretastic 0.4.0 (Test)

Ein Heltec V3, V4 oder T114 hört MeshCore und Meshtastic im schnellen Wechsel. Die Android-App zeigt beide Netze und schreibt in deren öffentliche Kanäle.

- `firmware/` PlatformIO, `pio run -d firmware`
- `flasher/` Web-Flasher (Chrome/Edge) mit Sicherung und Zurückspielen
- `app/` Android-App, `gradle :app:bundleRelease`

Die PIN zum Koppeln steht auf dem Display. Taste kurz: Nachricht schließen oder Betriebsart wechseln. Taste 2 Sekunden halten und loslassen: ausschalten. Taste drücken: wieder einschalten.
Neue öffentliche Nachrichten erscheinen kurz auf dem Display, auch ohne Handy. Updates behalten PIN, Kopplung und Einstellungen.
USB-Befehle (115200 Baud): `mode both|mc|mt`, `peak mc|mt 15..40`, `net mc|mt <kHz> <Bandbreite in 0,1 kHz> <SF>`, `reset`, `defaults`, `status`, `off`

Auf echter Hardware gesehen (Heltec V3, Firmware 0.3.0): Aufspielen, Display, Kopplung, Senden, MeshCore-Empfang. Alles Neue in 0.4 sowie V4 und T114 sind nur gegen Nachbauten (`firmware/test`, `app/test`) geprüft.

Unabhängiges Projekt, nicht mit Meshtastic oder MeshCore verbunden. Fremde Bestandteile: esptool-js und das darin enthaltene ESP32-S3-Hilfsprogramm von Espressif, SparkMD5, T114-Gerätedefinition aus MeshCore (MIT).
