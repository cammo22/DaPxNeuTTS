#!/usr/bin/env bash
# Perché PyInstaller+appimagetool: neutts porta una libreria nativa (motore
# C++ Mini 1) che python-appimage non impacchetta in modo affidabile;
# PyInstaller la raccoglie con --collect-all e l'AppImage resta autonomo.
set -euo pipefail
cd "$(dirname "$0")"
PY=${PY:-python3}
[ -d .venv ] || $PY -m venv .venv
.venv/bin/pip install -q --upgrade pip
.venv/bin/pip install -q neutts pyinstaller pillow
rm -rf build dist AppDir
.venv/bin/pyinstaller --noconfirm --windowed --name DaPxNeuTTS \
  --collect-all neutts --collect-all soundfile \
  --hidden-import tkinter dapx_neutts.py
mkdir -p AppDir/usr/bin
cp -r dist/DaPxNeuTTS/* AppDir/usr/bin/
cat > AppDir/AppRun <<'RUN'
#!/bin/sh
HERE="$(dirname "$(readlink -f "$0")")"
exec "$HERE/usr/bin/DaPxNeuTTS" "$@"
RUN
chmod +x AppDir/AppRun
cat > AppDir/DaPxNeuTTS.desktop <<'DESK'
[Desktop Entry]
Type=Application
Name=DaPxNeuTTS
Comment=NeuTTS Mini 1 su CPU — 9 lingue, italiano prima
Exec=DaPxNeuTTS
Icon=dapx-neutts
Categories=AudioVideo;Audio;
Terminal=false
DESK
# Icona: logo DaProd ufficiale se presente, altrimenti generata
if [ -f ../logo-daprod-ufficiale.png ]; then
  .venv/bin/python -c "from PIL import Image; im=Image.open('../logo-daprod-ufficiale.png').convert('RGBA'); im.thumbnail((256,256)); im.save('AppDir/dapx-neutts.png')"
else
  .venv/bin/python -c "from PIL import Image,ImageDraw; im=Image.new('RGBA',(256,256),(7,8,12,255)); d=ImageDraw.Draw(im); d.ellipse([28,28,228,228],outline=(255,0,255),width=14); d.ellipse([68,68,188,188],outline=(0,229,255),width=10); im.save('AppDir/dapx-neutts.png')"
fi
if [ ! -x appimagetool ]; then
  curl -L -o appimagetool https://github.com/AppImage/appimagetool/releases/download/continuous/appimagetool-x86_64.AppImage
  chmod +x appimagetool
fi
chmod -R a+rX AppDir
ARCH=x86_64 ./appimagetool --appimage-extract-and-run AppDir DaPxNeuTTS-x86_64.AppImage
ls -lh DaPxNeuTTS-x86_64.AppImage
