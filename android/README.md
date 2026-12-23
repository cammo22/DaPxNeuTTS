# DaPxNeuTTS Android

App Android nativa (Kotlin) per NeuTTS Mini 1: CPU-only, italiano prima di tutto,
9 lingue, 22 voci stock, voice cloning, streaming, tempi parola, salvataggio WAV.

## Installazione sul telefono
1. Scarica `DaPxNeuTTS-android.apk` dalla release GitHub e installala
   (consenti "installa app sconosciute" per il browser/file manager).
2. Apri l'app → Impostazioni → incolla il token Hugging Face (lettura),
   dopo aver accettato i termini su https://huggingface.co/neuphonic/neutts-mini-1
3. "Scarica modello" (~81 MB). Per clonare voci anche l'encoder (~47 MB).
4. Tab Parla: testo, lingua, voce, ▶ Parla.

## Aggiornamenti dall'app
Impostazioni → "Controlla aggiornamenti": se c'è una release GitHub più nuova,
l'app scarica l'APK e avvia l'installazione. Tutte le release sono firmate con la
stessa chiave DaProd, quindi Android aggiorna sopra senza conflitti e senza
perdere token, modello e voci clonate. `versionCode` cresce a ogni release
(derivato dal tag: vX.Y.Z → X*10000+Y*100+Z).

## Firma (chiave DaProd)
La chiave privata NON sta nel repo. Vive in due posti:
- secret GitHub Actions del repo: `DAPX_KEYSTORE_BASE64`, `DAPX_KEYSTORE_PASSWORD`,
  `DAPX_KEY_ALIAS`, `DAPX_KEY_PASSWORD` (la CI firma la release con quella);
- copia sul PC di Cammo in `~/Projects/DaPxNeuTTS-signing/` — **da backuppare**:
  se si perde, gli aggiornamenti sopra l'app installata diventano impossibili
  (bisognerebbe disinstallare e reinstallare).

## Build locale
Serve JDK 17+, Android SDK platform 35, NDK r28+.
```sh
export ANDROID_HOME=... ANDROID_NDK=$ANDROID_HOME/ndk/<versione>
./build-neutts-aar.sh          # libreria nativa ufficiale -> app/libs/neutts.aar
./gradlew assembleRelease      # APK in app/build/outputs/apk/release/
```
Per firmare in locale: `DAPX_KEYSTORE=/path/daprod.keystore DAPX_KEYSTORE_PASSWORD=... ./gradlew assembleRelease`
