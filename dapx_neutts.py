#!/usr/bin/env python3
"""DaPxNeuTTS — NeuTTS Mini 1 su CPU, interfaccia DaProd.

Perché tkinter: è nella stdlib, quindi l'AppImage resta piccola e non
dipende da toolkit grafici da installare su CachyOS.
Perché i pesi non stanno nell'AppImage: sono gated su Hugging Face e la
licenza NeuTTS Open 1.1 chiede l'accettazione dei termini con il proprio
account; si scaricano al primo avvio con il token dell'utente.
"""
import json, os, queue, subprocess, sys, threading, time, wave
from pathlib import Path
import tkinter as tk
from tkinter import filedialog, messagebox, ttk

APP = "DaPxNeuTTS"
CFG_DIR = Path(os.environ.get("XDG_CONFIG_HOME", Path.home() / ".config")) / "dapx-neutts"
DATA_DIR = Path(os.environ.get("XDG_DATA_HOME", Path.home() / ".local/share")) / "dapx-neutts"
VOICES_DIR = DATA_DIR / "voci-clonate"
CFG_FILE = CFG_DIR / "impostazioni.json"

# Voci stock NeuTTS Mini 1 per lingua (VOICES.md ufficiale).
LINGUE = {
    "Italiano": ("it", [("giulia", "Giulia ♀"), ("marco", "Marco ♂")]),
    "English": ("en", [("amelia", "Amelia ♀"), ("oscar", "Oscar ♂")]),
    "English (UK)": ("en-GB", [("amelia", "Amelia ♀"), ("oscar", "Oscar ♂")]),
    "Français": ("fr", [("camille", "Camille ♀"), ("chloe", "Chloé ♀"), ("louis", "Louis ♂")]),
    "Deutsch": ("de", [("jonas", "Jonas ♂"), ("lena", "Lena ♀"), ("felix", "Felix ♂")]),
    "Español": ("es", [("lucia", "Lucía ♀"), ("carmen", "Carmen ♀"), ("diego", "Diego ♂")]),
    "Português": ("pt", [("rafael", "Rafael ♂"), ("beatriz", "Beatriz ♀")]),
    "한국어": ("ko", [("minji", "Minji ♀"), ("junho", "Junho ♂")]),
    "中文": ("zh", [("wei", "Wei ♂"), ("mei", "Mei ♀"), ("hao", "Hao ♂")]),
    "日本語": ("ja", [("haruka", "Haruka ♀"), ("kenji", "Kenji ♂")]),
}
BG, PANEL, LINE = "#07080c", "#0d1017", "#262c3a"
TXT, DIM, MAG, CYA, GRN, AMB = "#eef1f6", "#9aa3b5", "#ff00ff", "#00e5ff", "#2fe08a", "#ffb020"
ESEMPI = {
    "it": "Ciao Cammo, sono Giulia. Oggi è il 23 dicembre 2026 e questa voce gira tutta sulla CPU del tuo portatile, senza GPU.",
    "en": "Hello, I am Amelia. This voice runs entirely on your laptop CPU, with no GPU at all.",
}


def carica_cfg():
    try:
        return json.loads(CFG_FILE.read_text())
    except Exception:
        return {}


def salva_cfg(cfg):
    CFG_DIR.mkdir(parents=True, exist_ok=True)
    CFG_FILE.write_text(json.dumps(cfg, ensure_ascii=False, indent=2))


class Motore:
    """Wrapper pigro su NeuTTSMini: il modello si apre una volta sola."""

    def __init__(self):
        self.tts = None
        self.lock = threading.Lock()

    def apri(self, token, threads, seed, log):
        if self.tts:
            return self.tts
        if token:
            os.environ["HF_TOKEN"] = token
        os.environ.setdefault("NEUTTS_TELEMETRY", "0")  # niente conteggi anonimi
        log("Carico NeuTTS Mini 1 (primo avvio: scarica ~80 MB da Hugging Face)…")
        from neutts import NeuTTSMini
        kw = {"language": "it", "neural_engine": "off"}  # CPU sempre
        if threads:
            kw["n_threads"] = threads
        if seed is not None:
            kw["seed"] = seed
        self.tts = NeuTTSMini(**kw)
        # Voci clonate salvate in precedenza: si ricaricano dai .mtv
        VOICES_DIR.mkdir(parents=True, exist_ok=True)
        for meta in sorted(VOICES_DIR.glob("*.json")):
            try:
                d = json.loads(meta.read_text())
                self.tts.add_voice(d["nome"], str(VOICES_DIR / f"{d['nome']}.mtv"),
                                   d["trascrizione"], language=d.get("lingua"))
                log(f"Voce clonata ricaricata: {d['nome']}")
            except Exception as e:
                log(f"Voce clonata non caricata ({meta.stem}): {e}")
        return self.tts


class Player:
    """Riproduzione via aplay/paplay/pw-play: niente dipendenze audio extra."""

    def __init__(self):
        self.proc = None

    def _cmd(self, rate):
        for c in (["pw-play", "--rate", str(rate), "--channels", "1", "--format", "f32", "-"],
                  ["paplay", "--raw", f"--rate={rate}", "--channels=1", "--format=float32le"],
                  ["aplay", "-q", "-t", "raw", "-f", "FLOAT_LE", "-r", str(rate), "-c", "1"]):
            if subprocess.run(["which", c[0]], capture_output=True).returncode == 0:
                return c
        return None

    def stream(self, chunks, rate, stop_flag, on_chunk=None):
        cmd = self._cmd(rate)
        audio = []
        if cmd:
            self.proc = subprocess.Popen(cmd, stdin=subprocess.PIPE)
        try:
            for ch in chunks:
                if stop_flag.is_set():
                    break
                audio.append(ch)
                if on_chunk:
                    on_chunk(ch)
                if self.proc and self.proc.stdin:
                    try:
                        self.proc.stdin.write(ch.astype("<f4").tobytes())
                    except BrokenPipeError:
                        break
        finally:
            if self.proc and self.proc.stdin:
                try:
                    self.proc.stdin.close()
                except Exception:
                    pass
            if self.proc:
                self.proc.wait()
            self.proc = None
        import numpy as np
        return np.concatenate(audio) if audio else None

    def stop(self):
        if self.proc:
            self.proc.kill()
            self.proc = None


class App(tk.Tk):
    def __init__(self):
        super().__init__()
        self.title(f"{APP} — NeuTTS Mini 1 su CPU")
        self.geometry("980x760")
        self.minsize(820, 640)
        self.configure(bg=BG)
        self.cfg = carica_cfg()
        self.motore, self.player = Motore(), Player()
        self.stop_flag = threading.Event()
        self.ultimo_audio, self.ultime_parole = None, []
        self.q = queue.Queue()
        self._stile()
        self._ui()
        self.after(100, self._poll)

    def _stile(self):
        s = ttk.Style(self)
        s.theme_use("clam")
        for w in ("TFrame", "TLabel", "TCheckbutton"):
            s.configure(w, background=BG, foreground=TXT, font=("DejaVu Sans", 11))
        s.configure("TButton", background=PANEL, foreground=TXT, bordercolor=LINE,
                    font=("DejaVu Sans", 11, "bold"), padding=8)
        s.map("TButton", background=[("active", "#1b2231")])
        s.configure("Accent.TButton", background=MAG, foreground="#0a0510")
        s.configure("TCombobox", fieldbackground=PANEL, background=PANEL, foreground=TXT)
        s.configure("TEntry", fieldbackground=PANEL, foreground=TXT, insertcolor=CYA)
        s.configure("TNotebook", background=BG, borderwidth=0)
        s.configure("TNotebook.Tab", background=PANEL, foreground=DIM, padding=(14, 7),
                    font=("DejaVu Sans", 11, "bold"))
        s.map("TNotebook.Tab", background=[("selected", "#1b2231")], foreground=[("selected", CYA)])

    def _ui(self):
        top = tk.Frame(self, bg=BG); top.pack(fill="x", padx=18, pady=(14, 4))
        tk.Label(top, text="DaPx", bg=BG, fg=MAG, font=("DejaVu Sans", 26, "bold")).pack(side="left")
        tk.Label(top, text="NeuTTS", bg=BG, fg=CYA, font=("DejaVu Sans", 26, "bold")).pack(side="left")
        tk.Label(top, text="  NeuTTS Mini 1 · 9 lingue · solo CPU · offline dopo il download",
                 bg=BG, fg=DIM, font=("DejaVu Sans", 11)).pack(side="left", pady=8)
        tk.Frame(self, height=4, bg=MAG).pack(fill="x", padx=18, pady=(2, 10))

        nb = ttk.Notebook(self); nb.pack(fill="both", expand=True, padx=18)
        self._tab_parla(nb); self._tab_clona(nb); self._tab_impostazioni(nb)

        self.stato = tk.Label(self, text="Pronto. Al primo Play scarica il modello (serve token HF nelle Impostazioni).",
                              bg=BG, fg=GRN, anchor="w", font=("DejaVu Sans", 10))
        self.stato.pack(fill="x", padx=18, pady=8)

    # ---------- tab Parla ----------
    def _tab_parla(self, nb):
        f = ttk.Frame(nb); nb.add(f, text="🗣  Parla")
        riga = ttk.Frame(f); riga.pack(fill="x", pady=10)
        ttk.Label(riga, text="Lingua").pack(side="left")
        self.lingua = ttk.Combobox(riga, values=list(LINGUE), state="readonly", width=16)
        self.lingua.set(self.cfg.get("lingua", "Italiano")); self.lingua.pack(side="left", padx=8)
        self.lingua.bind("<<ComboboxSelected>>", lambda e: self._voci())
        ttk.Label(riga, text="Voce").pack(side="left")
        self.voce = ttk.Combobox(riga, state="readonly", width=22); self.voce.pack(side="left", padx=8)
        self.streaming = tk.BooleanVar(value=self.cfg.get("streaming", True))
        ttk.Checkbutton(riga, text="Streaming (parla subito)", variable=self.streaming).pack(side="left", padx=10)
        self._voci()

        self.testo = tk.Text(f, height=9, bg=PANEL, fg=TXT, insertbackground=CYA,
                             font=("DejaVu Sans", 14), wrap="word", relief="flat",
                             highlightthickness=1, highlightbackground=LINE)
        self.testo.pack(fill="both", expand=True)
        self.testo.insert("1.0", self.cfg.get("testo", ESEMPI["it"]))
        self.testo.bind("<KeyRelease>", lambda e: self._conta())
        self.conta = ttk.Label(f, text="", foreground=DIM); self.conta.pack(anchor="w", pady=4)
        self._conta()

        btn = ttk.Frame(f); btn.pack(fill="x", pady=6)
        ttk.Button(btn, text="▶  Parla", style="Accent.TButton", command=self.parla).pack(side="left")
        ttk.Button(btn, text="■  Stop", command=self.stop).pack(side="left", padx=8)
        ttk.Button(btn, text="💾  Salva WAV", command=self.salva_wav).pack(side="left")
        ttk.Button(btn, text="Esempio", command=self.esempio).pack(side="left", padx=8)
        ttk.Button(btn, text="Pulisci", command=lambda: self.testo.delete("1.0", "end")).pack(side="left")

        ttk.Label(f, text="Parole con tempi (clicca una parola per vedere quando suona):").pack(anchor="w", pady=(10, 2))
        self.parole = tk.Text(f, height=4, bg=PANEL, fg=CYA, font=("DejaVu Sans", 12),
                              wrap="word", relief="flat", highlightthickness=1, highlightbackground=LINE)
        self.parole.pack(fill="x"); self.parole.configure(state="disabled")

    def _voci(self):
        _, voci = LINGUE[self.lingua.get()]
        nomi = [v[1] for v in voci] + [f"★ {p.stem} (clonata)" for p in sorted(VOICES_DIR.glob("*.mtv"))]
        self.voce["values"] = nomi
        self.voce.set(nomi[0] if nomi else "")

    def _speaker(self):
        v = self.voce.get()
        if v.startswith("★ "):
            return v[2:].split(" (")[0]
        for cod, nome in LINGUE[self.lingua.get()][1]:
            if nome == v:
                return cod
        return None

    def _conta(self):
        t = self.testo.get("1.0", "end").strip()
        sec = len(t) / 15  # stima grossolana: ~15 caratteri al secondo parlato
        avviso = "  ⚠ oltre ~30s: NeuTTS taglia, spezza in frasi" if sec > 28 else ""
        self.conta.config(text=f"{len(t)} caratteri · ~{sec:.0f}s di voce{avviso}")

    def esempio(self):
        cod = LINGUE[self.lingua.get()][0][:2]
        self.testo.delete("1.0", "end")
        self.testo.insert("1.0", ESEMPI.get(cod, ESEMPI["en"])); self._conta()

    # ---------- tab Clona ----------
    def _tab_clona(self, nb):
        f = ttk.Frame(nb); nb.add(f, text="🎙  Clona voce")
        ttk.Label(f, text="Registrazione pulita di 5–8 secondi (max 20), mono WAV 16–44 kHz, "
                          "e la trascrizione esatta di ogni parola. Solo con il permesso di chi parla. "
                          "Il primo clone scarica l'encoder vocale (~50 MB).",
                  wraplength=900, foreground=DIM).pack(anchor="w", pady=10)
        for label, attr in (("Nome voce", "clone_nome"), ("File WAV", "clone_file")):
            r = ttk.Frame(f); r.pack(fill="x", pady=4)
            ttk.Label(r, text=label, width=14).pack(side="left")
            e = ttk.Entry(r); e.pack(side="left", fill="x", expand=True); setattr(self, attr, e)
            if attr == "clone_file":
                ttk.Button(r, text="Sfoglia…", command=self._scegli_wav).pack(side="left", padx=8)
        ttk.Label(f, text="Trascrizione esatta della registrazione").pack(anchor="w", pady=(10, 2))
        self.clone_testo = tk.Text(f, height=4, bg=PANEL, fg=TXT, insertbackground=CYA,
                                   font=("DejaVu Sans", 13), wrap="word", relief="flat",
                                   highlightthickness=1, highlightbackground=LINE)
        self.clone_testo.pack(fill="x")
        r = ttk.Frame(f); r.pack(fill="x", pady=12)
        ttk.Button(r, text="Crea voce clonata", style="Accent.TButton", command=self.clona).pack(side="left")
        ttk.Button(r, text="Elimina voce selezionata", command=self.elimina_clonata).pack(side="left", padx=8)
        self.clone_lista = ttk.Label(f, text="", foreground=CYA); self.clone_lista.pack(anchor="w")
        self._lista_clonate()

    def _scegli_wav(self):
        p = filedialog.askopenfilename(filetypes=[("Audio WAV", "*.wav"), ("Tutti", "*.*")])
        if p:
            self.clone_file.delete(0, "end"); self.clone_file.insert(0, p)

    def _lista_clonate(self):
        nomi = [p.stem for p in sorted(VOICES_DIR.glob("*.mtv"))]
        self.clone_lista.config(text="Voci clonate salvate: " + (", ".join(nomi) if nomi else "nessuna"))

    # ---------- tab Impostazioni ----------
    def _tab_impostazioni(self, nb):
        f = ttk.Frame(nb); nb.add(f, text="⚙  Impostazioni")
        ttk.Label(f, text="Primo avvio — modello gated su Hugging Face:\n"
                          "1) crea/usa il tuo account su huggingface.co\n"
                          "2) accetta i termini su huggingface.co/neuphonic/neutts-mini-1\n"
                          "3) crea un token di lettura (Settings → Access Tokens) e incollalo qui sotto.\n"
                          "Il token resta solo sul tuo computer (~/.config/dapx-neutts), mai nel repo.",
                  wraplength=900, foreground=DIM, justify="left").pack(anchor="w", pady=10)
        r = ttk.Frame(f); r.pack(fill="x", pady=4)
        ttk.Label(r, text="Token HF", width=14).pack(side="left")
        self.token = ttk.Entry(r, show="•"); self.token.pack(side="left", fill="x", expand=True)
        self.token.insert(0, self.cfg.get("token", os.environ.get("HF_TOKEN", "")))
        r = ttk.Frame(f); r.pack(fill="x", pady=4)
        ttk.Label(r, text="Thread CPU", width=14).pack(side="left")
        self.threads = ttk.Spinbox(r, from_=0, to=32, width=6)
        self.threads.set(self.cfg.get("threads", 0)); self.threads.pack(side="left")
        ttk.Label(r, text="0 = automatico (consigliato sul portatile)", foreground=DIM).pack(side="left", padx=8)
        r = ttk.Frame(f); r.pack(fill="x", pady=4)
        ttk.Label(r, text="Seed", width=14).pack(side="left")
        self.seed = ttk.Entry(r, width=10); self.seed.pack(side="left")
        self.seed.insert(0, str(self.cfg.get("seed", "")))
        ttk.Label(r, text="vuoto = casuale; stesso seed+testo+voce = stesso audio", foreground=DIM).pack(side="left", padx=8)
        ttk.Button(f, text="Salva impostazioni", style="Accent.TButton",
                   command=lambda: (self._salva(), self.log("Impostazioni salvate."))).pack(anchor="w", pady=14)
        ttk.Label(f, text="NeuTTS Mini 1 · ~37M parametri · Q8 GGUF ~80 MB · 24 kHz · RTF ~0.1 su CPU moderne.\n"
                          "Richiede AVX2 (i5-6200U: sì). Licenza modello: NeuTTS Open 1.1. Telemetria disattivata.",
                  foreground=DIM, justify="left").pack(anchor="w")

    def _salva(self):
        self.cfg.update({
            "lingua": self.lingua.get(), "streaming": self.streaming.get(),
            "testo": self.testo.get("1.0", "end").strip(),
            "token": self.token.get().strip(),
            "threads": int(self.threads.get() or 0),
            "seed": self.seed.get().strip(),
        })
        salva_cfg(self.cfg)

    # ---------- azioni ----------
    def log(self, msg, colore=GRN):
        self.q.put((msg, colore))

    def _poll(self):
        try:
            while True:
                msg, colore = self.q.get_nowait()
                self.stato.config(text=msg, fg=colore)
        except queue.Empty:
            pass
        self.after(100, self._poll)

    def _motore(self):
        seed = self.seed.get().strip()
        return self.motore.apri(self.token.get().strip(), int(self.threads.get() or 0),
                                int(seed) if seed else None, lambda m: self.log(m, CYA))

    def parla(self):
        testo = self.testo.get("1.0", "end").strip()
        if not testo:
            messagebox.showinfo(APP, "Scrivi prima un testo."); return
        self._salva(); self.stop_flag.clear()
        lingua, speaker = LINGUE[self.lingua.get()][0], self._speaker()
        threading.Thread(target=self._parla_bg, args=(testo, lingua, speaker), daemon=True).start()

    def _parla_bg(self, testo, lingua, speaker):
        try:
            with self.motore.lock:
                tts = self._motore()
                t0 = time.time(); parole = []
                if self.streaming.get():
                    def gen():
                        for chunk, words in tts.infer_stream_with_words(testo, speaker=speaker, language=lingua):
                            parole.extend(words); yield chunk
                    audio = self.player.stream(gen(), tts.sample_rate, self.stop_flag)
                else:
                    audio, parole = tts.infer_with_words(testo, speaker=speaker, language=lingua)
                    self.player.stream([audio], tts.sample_rate, self.stop_flag)
                self.ultimo_audio, self.ultime_parole = audio, parole
                dur = len(audio) / tts.sample_rate if audio is not None else 0
                self.log(f"Fatto: {dur:.1f}s di voce in {time.time()-t0:.1f}s "
                         f"(RTF {(time.time()-t0)/max(dur,0.01):.2f}) · voce {speaker} · {lingua}")
                self.after(0, self._mostra_parole)
        except Exception as e:
            self.log(f"Errore: {e}", AMB)
            self.after(0, lambda: messagebox.showerror(APP, self._spiega(e)))

    def _spiega(self, e):
        s = str(e)
        if any(k in s for k in ("401", "403", "gated", "token", "Unauthorized")):
            return ("Hugging Face ha rifiutato il download: il modello è gated.\n\n"
                    "Accetta i termini su huggingface.co/neuphonic/neutts-mini-1 con il tuo account, "
                    "poi incolla un token di lettura in Impostazioni e riprova.")
        return s

    def _mostra_parole(self):
        self.parole.configure(state="normal"); self.parole.delete("1.0", "end")
        for i, w in enumerate(self.ultime_parole):
            tag = f"w{i}"
            self.parole.insert("end", w.text + " ", tag)
            self.parole.tag_bind(tag, "<Button-1>",
                                 lambda e, w=w: self.log(f"«{w.text}»  {w.start:.2f}s → {w.end:.2f}s", CYA))
        self.parole.configure(state="disabled")

    def stop(self):
        self.stop_flag.set(); self.player.stop(); self.log("Stop.", AMB)

    def salva_wav(self):
        if self.ultimo_audio is None:
            messagebox.showinfo(APP, "Prima genera una voce con Parla."); return
        p = filedialog.asksaveasfilename(defaultextension=".wav", filetypes=[("WAV", "*.wav")])
        if not p:
            return
        import soundfile as sf
        sf.write(p, self.ultimo_audio, 24000)
        # Accanto al WAV, i tempi parola in JSON: servono per sottotitoli/highlight.
        if self.ultime_parole:
            Path(p).with_suffix(".parole.json").write_text(json.dumps(
                [{"testo": w.text, "inizio": w.start, "fine": w.end} for w in self.ultime_parole],
                ensure_ascii=False, indent=2))
        self.log(f"Salvato: {p}")

    def clona(self):
        nome = self.clone_nome.get().strip().replace(" ", "-")
        wav, trascr = self.clone_file.get().strip(), self.clone_testo.get("1.0", "end").strip()
        if not (nome and wav and trascr):
            messagebox.showinfo(APP, "Servono nome, file WAV e trascrizione esatta."); return
        lingua = LINGUE[self.lingua.get()][0][:2]
        threading.Thread(target=self._clona_bg, args=(nome, wav, trascr, lingua), daemon=True).start()

    def _clona_bg(self, nome, wav, trascr, lingua):
        try:
            with self.motore.lock:
                tts = self._motore()
                VOICES_DIR.mkdir(parents=True, exist_ok=True)
                tts.add_voice(nome, wav, trascr, language=lingua,
                              save_as=str(VOICES_DIR / f"{nome}.mtv"))
                (VOICES_DIR / f"{nome}.json").write_text(json.dumps(
                    {"nome": nome, "trascrizione": trascr, "lingua": lingua}, ensure_ascii=False))
                self.log(f"Voce clonata pronta: {nome} (la trovi nel menu Voce con ★)")
                self.after(0, lambda: (self._voci(), self._lista_clonate()))
        except Exception as e:
            self.log(f"Errore clone: {e}", AMB)
            self.after(0, lambda: messagebox.showerror(APP, self._spiega(e)))

    def elimina_clonata(self):
        v = self.voce.get()
        if not v.startswith("★ "):
            messagebox.showinfo(APP, "Seleziona prima una voce clonata (★) nel tab Parla."); return
        nome = v[2:].split(" (")[0]
        for ext in (".mtv", ".json"):
            (VOICES_DIR / f"{nome}{ext}").unlink(missing_ok=True)
        if self.motore.tts:
            try: self.motore.tts.remove_voice(nome)
            except Exception: pass
        self._voci(); self._lista_clonate(); self.log(f"Voce clonata eliminata: {nome}", AMB)


if __name__ == "__main__":
    if "--version" in sys.argv:
        print(f"{APP} 0.1.0"); sys.exit(0)
    App().mainloop()
