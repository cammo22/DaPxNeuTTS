package it.daprod.dapxneutts

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import org.json.JSONObject
import java.io.*
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * DaPxNeuTTS Android: NeuTTS Mini 1 su CPU, italiano prima di tutto.
 * Pesi gated Hugging Face scaricati al primo avvio col token dell'utente (mai nell'app).
 * Aggiornamenti dall'interno: release GitHub cammo22/DaPxNeuTTS, stessa firma DaProd.
 */
class MainActivity : Activity() {
    private val bg = Color.parseColor("#07080C")
    private val panel = Color.parseColor("#0D1017")
    private val line = Color.parseColor("#262C3A")
    private val txt = Color.parseColor("#EEF1F6")
    private val dim = Color.parseColor("#9AA3B5")
    private val mag = Color.parseColor("#FF00FF")
    private val cya = Color.parseColor("#00E5FF")
    private val grn = Color.parseColor("#2FE08A")
    private val amb = Color.parseColor("#FFB020")

    private val langs = listOf(
        "it" to "Italiano", "en" to "English", "fr" to "Français", "de" to "Deutsch",
        "es" to "Español", "pt" to "Português", "ko" to "한국어", "zh" to "中文", "ja" to "日本語"
    )
    private data class Voice(val id: String, val lang: String, val transcript: String, val file: File, val cloned: Boolean)
    private var voices: List<Voice> = emptyList()
    private var modelOpen = false
    @Volatile private var stopPlay = false
    private var lastPcm: FloatArray? = null
    private var lastWords: MutableList<Triple<String, Double, Double>> = mutableListOf()
    private var recording = false
    private var recorded: FloatArray? = null

    private lateinit var status: TextView
    private lateinit var content: LinearLayout
    private val prefs by lazy { getSharedPreferences("dapx", MODE_PRIVATE) }
    private val modelDir by lazy { File(filesDir, "modello").apply { mkdirs() } }
    private val voicesDir by lazy { File(filesDir, "voci-clonate").apply { mkdirs() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        extractAssets()
        loadVoices()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg); setPadding(dp(16), dp(14), dp(16), dp(14)) }
        val bar = View(this).apply { background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(mag, Color.parseColor("#7A00FF"), cya)); layoutParams = LinearLayout.LayoutParams(-1, dp(5)) }
        root.addView(bar)
        root.addView(TextView(this).apply { text = "DaPxNeuTTS"; textSize = 30f; setTextColor(txt); typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(10), 0, 0) })
        root.addView(TextView(this).apply { text = "NeuTTS Mini 1 · CPU · italiano e 8 lingue · v${versionName()}"; textSize = 13f; setTextColor(dim) })
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12), 0, dp(8)) }
        listOf("Parla", "Clona voce", "Impostazioni").forEachIndexed { i, name ->
            tabs.addView(button(name) { showTab(i) }.apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) } })
        }
        root.addView(tabs)
        status = TextView(this).apply { textSize = 13f; setTextColor(cya); setPadding(0, 0, 0, dp(8)) }
        root.addView(status)
        val scroll = ScrollView(this)
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        showTab(0)
        setStatus(if (modelReady()) "Modello presente. Pronto a parlare." else "Modello da scaricare: Impostazioni → token HF → Scarica modello.")
        checkUpdate(silent = true)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun versionName(): String = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "?" } catch (e: Exception) { "?" }
    private fun setStatus(s: String) { runOnUiThread { status.text = s } }

    private fun button(label: String, accent: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 15f
        setTextColor(if (accent) Color.BLACK else txt)
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            if (accent) setColor(mag) else { setColor(panel); setStroke(dp(1), line) }
        }
        setOnClickListener { onClick() }
    }
    private fun label(s: String) = TextView(this).apply { text = s; textSize = 14f; setTextColor(dim); setPadding(0, dp(12), 0, dp(4)) }
    private fun input(hint: String, multi: Boolean = false) = EditText(this).apply {
        this.hint = hint; setHintTextColor(dim); setTextColor(txt); textSize = 16f
        background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(panel); setStroke(dp(1), line) }
        setPadding(dp(12), dp(10), dp(12), dp(10))
        if (multi) { minLines = 4; gravity = Gravity.TOP }
    }
    private fun spinner(items: List<String>) = Spinner(this).apply {
        adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
        setBackgroundColor(panel)
    }

    // ---------- asset e voci ----------
    private fun extractAssets() {
        // neutts-data (front-end testo) dall'AAR e voci stock: assets non sono file, si copiano una volta.
        copyAssetDir("neutts-data", File(modelDir, "neutts-data"))
        val vdir = File(filesDir, "voci-stock").apply { mkdirs() }
        assets.list("voices")?.forEach { name ->
            val out = File(vdir, name)
            if (!out.exists()) assets.open("voices/$name").use { i -> out.outputStream().use { i.copyTo(it) } }
        }
    }
    private fun copyAssetDir(asset: String, dest: File) {
        val children = assets.list(asset) ?: return
        if (children.isEmpty()) {
            dest.parentFile?.mkdirs()
            if (!dest.exists()) assets.open(asset).use { i -> dest.outputStream().use { i.copyTo(it) } }
        } else {
            dest.mkdirs(); children.forEach { copyAssetDir("$asset/$it", File(dest, it)) }
        }
    }
    private fun loadVoices() {
        val list = mutableListOf<Voice>()
        try {
            val json = JSONObject(File(filesDir, "voci-stock/voices.json").readText())
            json.keys().forEach { id ->
                val o = json.getJSONObject(id)
                list += Voice(id, o.getString("language"), o.getString("transcript"), File(filesDir, "voci-stock/$id.mtv"), false)
            }
        } catch (e: Exception) { /* voci stock mancanti: restano le clonate */ }
        voicesDir.listFiles { f -> f.extension == "json" }?.forEach { jf ->
            try {
                val o = JSONObject(jf.readText())
                val mtv = File(voicesDir, jf.nameWithoutExtension + ".mtv")
                if (mtv.exists()) list += Voice(jf.nameWithoutExtension, o.getString("language"), o.getString("transcript"), mtv, true)
            } catch (e: Exception) { }
        }
        voices = list.sortedWith(compareBy({ if (it.lang == "it") 0 else 1 }, { it.id }))
    }
    private fun modelReady() = File(modelDir, "neutts-backbone-q8_0.gguf").exists() && File(modelDir, "neutts-decoder-q8_0.gguf").exists()
    private fun encoderReady() = File(modelDir, "neutts-voice-encoder-q8_0.gguf").exists()

    private fun ensureModel(): Boolean {
        if (modelOpen) return true
        if (!modelReady()) { setStatus("Modello non scaricato: vai in Impostazioni."); return false }
        val threads = prefs.getInt("threads", 0)
        modelOpen = Native.open(modelDir.absolutePath, threads)
        if (!modelOpen) setStatus("Errore apertura modello: ${Native.lastError()}")
        return modelOpen
    }

    private fun showTab(i: Int) {
        content.removeAllViews()
        when (i) { 0 -> tabParla(); 1 -> tabClona(); else -> tabImpostazioni() }
    }

    // ---------- tab Parla ----------
    private fun tabParla() {
        val text = input("Scrivi qui. Numeri, date e prezzi li legge lui: prova «Costa 5 euro il 3 maggio».", multi = true)
        text.setText(prefs.getString("testo", "Ciao, sono Babbasone. Questa voce gira tutta sul telefono, senza GPU."))
        content.addView(label("Testo")); content.addView(text)
        val langSpin = spinner(langs.map { it.second })
        val voiceSpin = spinner(emptyList())
        fun refreshVoices() {
            val lang = langs[langSpin.selectedItemPosition].first
            val vs = voices.filter { it.lang == lang }.ifEmpty { voices }
            voiceSpin.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
                vs.map { it.id.replaceFirstChar { c -> c.uppercase() } + if (it.cloned) " (clonata)" else "" })
            voiceSpin.tag = vs
        }
        langSpin.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = refreshVoices()
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        content.addView(label("Lingua")); content.addView(langSpin)
        content.addView(label("Voce")); content.addView(voiceSpin)
        refreshVoices()
        val wordsView = TextView(this).apply { textSize = 14f; setTextColor(dim); setPadding(0, dp(10), 0, 0) }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(14), 0, 0) }
        row.addView(button("▶ Parla", accent = true) {
            val lang = langs[langSpin.selectedItemPosition].first
            @Suppress("UNCHECKED_CAST") val vs = voiceSpin.tag as List<Voice>
            val voice = vs.getOrNull(voiceSpin.selectedItemPosition) ?: return@button
            prefs.edit().putString("testo", text.text.toString()).apply()
            speak(text.text.toString(), lang, voice, wordsView)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) } })
        row.addView(button("■ Stop") { stopPlay = true }.apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) } })
        row.addView(button("Salva WAV") { saveWav() }.apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        content.addView(row)
        content.addView(wordsView)
        content.addView(label("Max ~30 secondi a frase: testi lunghi spezzali in frasi. Giapponese: serve il dizionario (Impostazioni)."))
    }

    private fun speak(text: String, lang: String, voice: Voice, wordsView: TextView) {
        if (text.isBlank()) { setStatus("Scrivi un testo prima."); return }
        stopPlay = false; lastWords.clear()
        setStatus("Genero…")
        thread {
            if (!ensureModel()) return@thread
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(24000).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(24000 * 4)
                .setTransferMode(AudioTrack.MODE_STREAM).build()
            track.play()
            val t0 = System.currentTimeMillis()
            var first = -1L
            val pcm = Native.synthesize(text, lang, voice.file.absolutePath, voice.transcript,
                prefs.getLong("seed", 0L), object : Native.StreamListener {
                    override fun onChunk(samples: FloatArray): Boolean {
                        if (first < 0L) first = System.currentTimeMillis() - t0
                        track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
                        return !stopPlay
                    }
                    override fun onWord(index: Int, w: String, startS: Double, endS: Double) {
                        lastWords += Triple(w, startS, endS)
                    }
                })
            track.stop(); track.release()
            if (pcm == null) { setStatus("Errore: ${Native.lastError()}"); return@thread }
            lastPcm = pcm
            val secs = pcm.size / 24000.0
            setStatus("Fatto: %.1f s di audio, prima voce in %d ms (CPU).".format(secs, first))
            runOnUiThread {
                wordsView.text = if (lastWords.isEmpty()) "" else
                    "Parole: " + lastWords.joinToString(" · ") { "${it.first} %.2fs".format(it.second) }
            }
        }
    }

    private fun saveWav() {
        val pcm = lastPcm ?: run { setStatus("Prima genera una voce con Parla."); return }
        val dir = File(getExternalFilesDir(null), "audio").apply { mkdirs() }
        val out = File(dir, "dapxneutts-${System.currentTimeMillis()}.wav")
        writeWav(out, pcm)
        if (lastWords.isNotEmpty()) {
            val arr = lastWords.joinToString(",") { "{\"parola\":${JSONObject.quote(it.first)},\"inizio\":${it.second},\"fine\":${it.third}}" }
            File(dir, out.nameWithoutExtension + ".parole.json").writeText("[$arr]")
        }
        setStatus("Salvato: ${out.absolutePath}")
        val uri = FileShareProvider.uriFor(this, out)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "audio/wav"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Condividi WAV"))
    }

    private fun writeWav(out: File, pcm: FloatArray) {
        val dataSize = pcm.size * 2
        DataOutputStream(BufferedOutputStream(FileOutputStream(out))).use { d ->
            fun le32(v: Int) { d.write(v and 0xff); d.write(v shr 8 and 0xff); d.write(v shr 16 and 0xff); d.write(v shr 24 and 0xff) }
            fun le16(v: Int) { d.write(v and 0xff); d.write(v shr 8 and 0xff) }
            d.writeBytes("RIFF"); le32(36 + dataSize); d.writeBytes("WAVEfmt "); le32(16); le16(1); le16(1)
            le32(24000); le32(48000); le16(2); le16(16); d.writeBytes("data"); le32(dataSize)
            pcm.forEach { val s = (it.coerceIn(-1f, 1f) * 32767).toInt(); d.write(s and 0xff); d.write(s shr 8 and 0xff) }
        }
    }

    // ---------- tab Clona ----------
    private fun tabClona() {
        content.addView(label("Registra 5–8 secondi di una voce (solo con il permesso di chi parla), scrivi esattamente cosa dice, crea la voce. Serve l'encoder (Impostazioni)."))
        val name = input("Nome voce, es. Cammo")
        val transcript = input("Trascrizione esatta della registrazione", multi = true)
        val langSpin = spinner(langs.map { it.second })
        val recBtn = button("● Registra") { toggleRecord() }
        content.addView(label("Nome")); content.addView(name)
        content.addView(label("Lingua")); content.addView(langSpin)
        content.addView(label("Trascrizione")); content.addView(transcript)
        content.addView(LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(14), 0, 0)
            addView(recBtn.apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) } })
            addView(button("Crea voce clonata", accent = true) {
                createClone(name.text.toString(), transcript.text.toString(), langs[langSpin.selectedItemPosition].first)
            }.apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        })
        val cloned = voices.filter { it.cloned }
        content.addView(label(if (cloned.isEmpty()) "Nessuna voce clonata ancora." else "Voci clonate: " + cloned.joinToString(", ") { it.id }))
    }

    private fun toggleRecord() {
        if (recording) { recording = false; return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); setStatus("Dai il permesso microfono e ripremi Registra."); return
        }
        recording = true; recorded = null; setStatus("Registro… ripremi Registra per fermare (max 20 s).")
        thread {
            val rate = 24000
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
            val rec = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_FLOAT, maxOf(min, rate * 4))
            val buf = mutableListOf<Float>(); val chunk = FloatArray(2400)
            rec.startRecording()
            while (recording && buf.size < rate * 20) {
                val n = rec.read(chunk, 0, chunk.size, AudioRecord.READ_BLOCKING)
                if (n > 0) for (i in 0 until n) buf.add(chunk[i])
            }
            rec.stop(); rec.release(); recording = false
            recorded = buf.toFloatArray()
            setStatus("Registrati %.1f s. Ora trascrizione + Crea voce.".format(buf.size / rate.toDouble()))
        }
    }

    private fun createClone(name: String, transcript: String, lang: String) {
        val samples = recorded ?: run { setStatus("Prima registra la voce."); return }
        if (name.isBlank() || transcript.isBlank()) { setStatus("Nome e trascrizione servono."); return }
        if (!encoderReady()) { setStatus("Encoder mancante: Impostazioni → Scarica encoder cloning."); return }
        setStatus("Creo la voce…")
        thread {
            if (!ensureModel()) return@thread
            val id = name.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-")
            val out = File(voicesDir, "$id.mtv")
            val msg = Native.createVoice(File(modelDir, "neutts-voice-encoder-q8_0.gguf").absolutePath,
                samples, 24000, transcript, lang, out.absolutePath)
            if (!out.exists()) { setStatus("Errore clone: $msg"); return@thread }
            File(voicesDir, "$id.json").writeText(JSONObject().put("language", lang).put("transcript", transcript).toString())
            loadVoices()
            setStatus("Voce «$id» creata. $msg La trovi in Parla.")
        }
    }

    // ---------- tab Impostazioni ----------
    private fun tabImpostazioni() {
        content.addView(label("Token Hugging Face (lettura). I pesi sono gated: accetta i termini su huggingface.co/neuphonic/neutts-mini-1 con lo stesso account. Il token resta sul telefono."))
        val token = input("hf_…").apply { setText(prefs.getString("hf_token", "")) }
        content.addView(token)
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; visibility = View.GONE }
        content.addView(progress)
        fun dl(labelText: String, files: List<String>) = button(labelText) {
            prefs.edit().putString("hf_token", token.text.toString().trim()).apply()
            downloadModel(files, progress)
        }
        content.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, 0)
            addView(dl("Scarica modello (~81 MB)", listOf("neutts-backbone-q8_0.gguf", "neutts-decoder-q8_0.gguf", "config.json")))
            addView(dl("Scarica encoder cloning (~47 MB)", listOf("neutts-voice-encoder-q8_0.gguf")))
            addView(dl("Scarica dizionario giapponese (~107 MB)", listOf("japanese/sys.dic", "japanese/unk.dic", "japanese/char.bin", "japanese/matrix.bin")))
        })
        content.addView(label("Stato: modello ${if (modelReady()) "✓" else "✗"} · encoder ${if (encoderReady()) "✓" else "✗"} · dizionario giapponese ${if (File(modelDir, "japanese/sys.dic").exists()) "✓" else "✗"}"))
        val threads = input("Thread CPU (0 = automatico)").apply { setText(prefs.getInt("threads", 0).toString()); inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        content.addView(label("Thread")); content.addView(threads)
        content.addView(button("Salva thread (riavvia app)") {
            prefs.edit().putInt("threads", threads.text.toString().toIntOrNull() ?: 0).apply(); setStatus("Thread salvati.")
        })
        content.addView(label("Aggiornamenti: nuova release GitHub → scarico e installo da qui, stessa firma DaProd, niente conflitti."))
        content.addView(button("Controlla aggiornamenti", accent = true) { checkUpdate(silent = false) })
        content.addView(label("Versione ${versionName()} · NeuTTS ${try { Native.version() } catch (e: Exception) { "?" }} · licenza modello NeuTTS Open 1.1"))
    }

    private fun downloadModel(files: List<String>, progress: ProgressBar) {
        val token = prefs.getString("hf_token", "") ?: ""
        if (token.isBlank()) { setStatus("Metti prima il token HF."); return }
        runOnUiThread { progress.visibility = View.VISIBLE; progress.progress = 0 }
        thread {
            try {
                // SHA256SUMS per verificare ogni file scaricato.
                val sums = HashMap<String, String>()
                httpGet("https://huggingface.co/neuphonic/neutts-mini-1/resolve/main/SHA256SUMS", token) { input, _ ->
                    input.bufferedReader().readLines().forEach { line ->
                        val p = line.trim().split(Regex("\\s+"), 2)
                        if (p.size == 2) sums[p[1].removePrefix("*").removePrefix("./")] = p[0]
                    }
                }
                files.forEachIndexed { idx, path ->
                    val dest = File(modelDir, path); dest.parentFile?.mkdirs()
                    val part = File(modelDir, ".download.part")
                    setStatus("Scarico $path…")
                    httpGet("https://huggingface.co/neuphonic/neutts-mini-1/resolve/main/$path", token) { input, total ->
                        part.outputStream().use { out ->
                            val buf = ByteArray(1 shl 16); var done = 0L
                            while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); done += n
                                if (total > 0) runOnUiThread { progress.progress = ((idx * 100 + done * 100 / total) / files.size).toInt() } }
                        }
                    }
                    val want = sums[path]
                    if (want != null && sha256(part) != want) { part.delete(); throw IOException("$path: checksum sbagliato, riprova") }
                    if (!part.renameTo(dest)) { part.copyTo(dest, overwrite = true); part.delete() }
                }
                runOnUiThread { progress.progress = 100 }
                setStatus("Download finito e verificato. Vai in Parla.")
            } catch (e: Exception) {
                setStatus("Download fallito: ${e.message}. Token giusto e termini accettati?")
            }
        }
    }

    private fun httpGet(url: String, token: String?, body: (InputStream, Long) -> Unit) {
        var u = url; var hops = 0
        while (true) {
            val conn = URL(u).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            if (!token.isNullOrBlank()) conn.setRequestProperty("Authorization", "Bearer $token")
            val code = conn.responseCode
            if (code in 300..399) {
                u = conn.getHeaderField("Location") ?: throw IOException("redirect senza Location")
                if (++hops > 8) throw IOException("troppi redirect")
                conn.disconnect(); continue
            }
            if (code != 200) throw IOException("HTTP $code")
            conn.inputStream.use { body(it, conn.contentLengthLong) }
            return
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { val buf = ByteArray(1 shl 16); while (true) { val n = it.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    // ---------- aggiornamento in-app ----------
    private fun checkUpdate(silent: Boolean) {
        thread {
            try {
                var json = ""
                httpGet("https://api.github.com/repos/cammo22/DaPxNeuTTS/releases/latest", null) { input, _ -> json = input.bufferedReader().readText() }
                val rel = JSONObject(json)
                val tag = rel.optString("tag_name")
                val assets = rel.optJSONArray("assets")
                var apkUrl = ""
                if (assets != null) for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk")) apkUrl = a.optString("browser_download_url")
                }
                val newer = isNewer(tag.removePrefix("v"), versionName())
                if (!newer || apkUrl.isEmpty()) {
                    if (!silent) setStatus("Sei già all'ultima versione (${versionName()}).")
                    return@thread
                }
                runOnUiThread {
                    android.app.AlertDialog.Builder(this)
                        .setTitle("Aggiornamento $tag")
                        .setMessage("Nuova versione disponibile. Scarico e installo da qui?")
                        .setPositiveButton("Aggiorna") { _, _ -> downloadAndInstall(apkUrl) }
                        .setNegativeButton("Dopo", null).show()
                }
            } catch (e: Exception) {
                if (!silent) setStatus("Controllo aggiornamenti fallito: ${e.message}")
            }
        }
    }

    private fun isNewer(remote: String, local: String): Boolean {
        val r = remote.split(".").map { it.toIntOrNull() ?: 0 }
        val l = local.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }; val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    private fun downloadAndInstall(url: String) {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            setStatus("Consenti «installa app sconosciute» per DaPxNeuTTS, poi ripremi Controlla aggiornamenti.")
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        setStatus("Scarico l'aggiornamento…")
        thread {
            try {
                val apk = File(cacheDir, "DaPxNeuTTS-update.apk")
                httpGet(url, null) { input, _ -> apk.outputStream().use { input.copyTo(it) } }
                val uri = FileShareProvider.uriFor(this, apk)
                runOnUiThread {
                    startActivity(Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                }
            } catch (e: Exception) { setStatus("Aggiornamento fallito: ${e.message}") }
        }
    }
}
