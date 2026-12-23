# DaPxNeuTTS

**NeuTTS Mini 1 sul tuo computer, solo CPU.** App Linux (AppImage) in stile DaProd per far parlare il modello vocale di Neuphonic: italiano prima, altre 8 lingue subito dopo, niente GPU, niente cloud dopo il download.

![lingue](https://img.shields.io/badge/lingue-9-magenta) ![cpu](https://img.shields.io/badge/GPU-non%20serve-cyan) ![modello](https://img.shields.io/badge/modello-~80%20MB-green)

## Cosa fa

- **Parla**: testo → voce in streaming (parla subito, mentre genera il resto) o tutto insieme
- **9 lingue, 22 voci**: italiano Giulia/Marco, inglese, francese, tedesco, spagnolo, portoghese, coreano, cinese, giapponese
- **Numeri, date, prezzi** letti come si deve in ogni lingua ("23 dicembre 2026", "5 euro")
- **Tempi parola**: ogni parola con inizio/fine in secondi, salvati anche in `.parole.json` accanto al WAV (sottotitoli, highlight)
- **Clona voce**: 5–8 secondi di registrazione pulita + trascrizione esatta → voce tua salvata in locale (`.mtv`), riusabile offline. Solo con il permesso di chi parla
- **Salva WAV** 24 kHz, impostazioni persistenti, telemetria disattivata

## Come si usa (portatile CachyOS)

```bash
chmod +x DaPxNeuTTS-x86_64.AppImage
./DaPxNeuTTS-x86_64.AppImage
```

Primo avvio, una volta sola — il modello è **gated** su Hugging Face:

1. Account su [huggingface.co](https://huggingface.co)
2. Accetta i termini su [neuphonic/neutts-mini-1](https://huggingface.co/neuphonic/neutts-mini-1)
3. Token di lettura (Settings → Access Tokens) → incollalo in **Impostazioni** nell'app
4. Premi **Parla**: scarica ~80 MB, poi funziona offline

Il token resta solo sul tuo computer (`~/.config/dapx-neutts/`), mai nel repo né nell'AppImage. I pesi non sono inclusi: li scarichi tu con il tuo account, come chiede la licenza.

Requisiti: CPU x86-64 con **AVX2** (i5-6200U: sì), ~300 MB RAM liberi, audio via PipeWire/Pulse/ALSA.

## Sviluppo

```bash
python3 -m venv .venv && .venv/bin/pip install neutts
.venv/bin/python dapx_neutts.py        # avvio da sorgente
./build-appimage.sh                    # AppImage x86_64 (PyInstaller + appimagetool)
```

Perché PyInstaller e non python-appimage: `neutts` porta una libreria nativa (motore C++ di Mini 1); PyInstaller la raccoglie in modo affidabile e l'AppImage resta autonomo (~53 MB senza pesi).

## Licenze

Codice DaPxNeuTTS: MIT. Modello NeuTTS Mini 1: **NeuTTS Open License 1.1** (uso commerciale sotto 1M$ di ricavi, termini da accettare su Hugging Face). Libreria `neutts`: vedi repo [neuphonic/neutts](https://github.com/neuphonic/neutts).

DaProd Produzioni · Babbasone
