# wesmal

Kamera-Scanner für Nährwerte: Foto machen, Gemini schätzt Kalorien, Eiweiß, Kohlenhydrate und Fett, Werte kopieren und in Yazio eintragen.

## Update veröffentlichen

```
git tag -a v1.2.0 -m "Was ist neu"
git push origin v1.2.0
```

GitHub Actions baut die signierte APK und hängt sie an ein Release. Die App findet es beim Start (höchstens alle 6 Stunden) oder über Einstellungen → „Nach Updates suchen“.

Benötigte Repository-Secrets: `KEYSTORE_B64` (Signierschlüssel als Base64) und `KS_PASS`.
