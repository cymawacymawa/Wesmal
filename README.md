# wesmal

Kamera-Scanner für Nährwerte: Foto machen, Gemini schätzt Kalorien, Eiweiß, Kohlenhydrate und Fett, Werte kopieren und in Yazio eintragen.

## Update veröffentlichen

1. Neue Nummer in `VERSION` eintragen (z. B. `1.2.0`)
2. Neuerungen in `NOTES.md` schreiben
3. Auf `main` pushen

GitHub Actions baut die signierte APK und hängt sie an ein Release. Die App findet es beim Start (höchstens alle 6 Stunden) oder über Einstellungen → „Nach Updates suchen“.

Benötigte Repository-Secrets: `KEYSTORE_B64` (Signierschlüssel als Base64) und `KS_PASS`.
