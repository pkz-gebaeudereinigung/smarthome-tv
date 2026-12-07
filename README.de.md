# SmartHome TV

Unabhängige Open-Source-Community-App für Home Assistant auf Android TV. Keine offizielle Home-Assistant-App. Kostenlos, werbefrei, ohne Telemetrie oder Google Play Services.

**Entwicklungsstand:** Noch keine freigegebene APK. Fire OS 7 und 8, Android TV und Google TV sind Zielplattformen. Eine Installation im Android-TV-Emulator (API 28) ist belegt; vollständige TV-Bedienung sowie sichtbare Live-Wiedergabe und die Nutzung auf echter Fire-TV-Hardware sind noch nicht bestätigt. Vega OS ist nicht kompatibel.

## Aktueller Funktionsumfang

- Manuelle Serveradresse im lokalen Netz und Home-Assistant-Anmeldung mit OAuth S256 über einen Browser auf dem Fernseher. Ziel: Home Assistant Core ab 2026.10. HTTPS verwendet die normale Zertifikatsprüfung. Lokales HTTP muss ausdrücklich bestätigt werden und ist unverschlüsselt.
- Lovelace-Übersicht, Favoriten und persönliche Startansicht. Die App rendert unterstützte Karten nativ und zeigt für unbekannte Karten eine verständliche Meldung. Noch keine Gerätesteuerung oder Unterstützung beliebiger Custom Cards.
- Kameravorschau und nativer HLS-Player. Live startet erst bei Auswahl. Andere Streamingprotokolle, automatische Host-Suche und QR-Anmeldung sind nicht enthalten. Tailscale-Adressen im CGNAT-Bereich sind noch nicht unterstützt.

## Entwickeln und testen

Python ab 3.11, JDK 17 sowie Android SDK 35 mit Build Tools 34.0.0 installieren. ANDROID_HOME und JAVA_HOME setzen. Dann:

```sh
python -m venv .venv
. .venv/bin/activate
pip install -r mock/requirements.txt
scripts/check
```

Der Check nutzt synthetische Daten auf dem Entwicklungsrechner und erstellt eine unsignierte APK. Für weitere Gerätetests siehe [TV-Prüfung](DEVICE-QA.md) und [Testergebnisse](QA.md). [English README](README.md) · [Apache License 2.0](LICENSE).
