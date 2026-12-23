# Changelog

## 0.1.0 — 23 dicembre 2026
Prima versione, nata la sera stessa in cui NeuTTS Mini 1 è comparso nel Feed: Cammo voleva provarlo sul portatile CachyOS senza GPU, e il modello è piccolo abbastanza da girare tutto in CPU.
- GUI DaProd (nero/magenta/ciano) in italiano, tre tab: Parla, Clona voce, Impostazioni
- Streaming con tempi parola, salvataggio WAV + `.parole.json`
- 9 lingue e 22 voci stock, italiano di default (Giulia)
- Clone vocale da WAV+trascrizione, voci salvate in locale e ricaricate all'avvio
- Token Hugging Face e download pesi al primo avvio, con spiegazione del gated
- AppImage x86_64 (~53 MB) via PyInstaller + appimagetool, CI con release su tag
