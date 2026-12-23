// Ponte JNI verso la C API ufficiale NeuTTS (neutts.h). CPU-only, telemetria spenta.
#include <jni.h>
#include <neutts.h>
#include <string>
#include <vector>

static neutts_model *g_model = nullptr;

static std::string jstr(JNIEnv *env, jstring s) {
    if (!s) return "";
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

struct StreamCtx {
    JNIEnv *env;
    jobject listener;
    jmethodID onChunk;
    jmethodID onWord;
    std::vector<float> all;
};

static int audio_cb(const float *samples, size_t n, void *user) {
    auto *ctx = static_cast<StreamCtx *>(user);
    ctx->all.insert(ctx->all.end(), samples, samples + n);
    if (ctx->listener && ctx->onChunk) {
        jfloatArray arr = ctx->env->NewFloatArray((jsize)n);
        ctx->env->SetFloatArrayRegion(arr, 0, (jsize)n, samples);
        jboolean keep = ctx->env->CallBooleanMethod(ctx->listener, ctx->onChunk, arr);
        ctx->env->DeleteLocalRef(arr);
        return keep ? 1 : 0;
    }
    return 1;
}

static void word_cb(int index, const char *text, double start_s, double end_s, void *user) {
    auto *ctx = static_cast<StreamCtx *>(user);
    if (ctx->listener && ctx->onWord) {
        jstring t = ctx->env->NewStringUTF(text ? text : "");
        ctx->env->CallVoidMethod(ctx->listener, ctx->onWord, index, t, start_s, end_s);
        ctx->env->DeleteLocalRef(t);
    }
}

extern "C" {

JNIEXPORT jstring JNICALL Java_it_daprod_dapxneutts_Native_version(JNIEnv *env, jobject) {
    return env->NewStringUTF(neutts_version());
}

JNIEXPORT jstring JNICALL Java_it_daprod_dapxneutts_Native_lastError(JNIEnv *env, jobject) {
    const char *e = neutts_last_error();
    return env->NewStringUTF(e ? e : "");
}

JNIEXPORT jboolean JNICALL Java_it_daprod_dapxneutts_Native_open(JNIEnv *env, jobject, jstring dirJ, jint threads) {
    if (g_model) return JNI_TRUE;
    std::string dir = jstr(env, dirJ);
    std::string data = dir + "/neutts-data";
    neutts_options options = neutts_options_default();
    options.data_dir = data.c_str();
    options.n_threads = threads;
    options.neural_engine = NEUTTS_NEURAL_ENGINE_OFF; // CPU sempre
    options.telemetry = 0;
    neutts_status st = neutts_model_open((dir + "/neutts-backbone-q8_0.gguf").c_str(),
                                         (dir + "/neutts-decoder-q8_0.gguf").c_str(), &options, &g_model);
    return st == NEUTTS_OK ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_it_daprod_dapxneutts_Native_close(JNIEnv *, jobject) {
    if (g_model) { neutts_model_close(g_model); g_model = nullptr; }
}

// Ritorna tutto il PCM 24kHz mono; durante la sintesi chiama listener.onChunk/onWord.
JNIEXPORT jfloatArray JNICALL Java_it_daprod_dapxneutts_Native_synthesize(
        JNIEnv *env, jobject, jstring textJ, jstring langJ, jstring voicePathJ, jstring transcriptJ,
        jlong seed, jobject listener) {
    if (!g_model) return nullptr;
    std::string text = jstr(env, textJ), lang = jstr(env, langJ);
    std::string voicePath = jstr(env, voicePathJ), transcript = jstr(env, transcriptJ);
    neutts_voice *voice = nullptr;
    if (neutts_voice_open(g_model, voicePath.c_str(), transcript.c_str(), lang.c_str(), &voice) != NEUTTS_OK)
        return nullptr;
    StreamCtx ctx{env, listener, nullptr, nullptr, {}};
    if (listener) {
        jclass cls = env->GetObjectClass(listener);
        ctx.onChunk = env->GetMethodID(cls, "onChunk", "([F)Z");
        ctx.onWord = env->GetMethodID(cls, "onWord", "(ILjava/lang/String;DD)V");
        if (env->ExceptionCheck()) env->ExceptionClear();
    }
    neutts_audio *audio = nullptr;
    neutts_status st = neutts_synthesize_stream_words(g_model, voice, text.c_str(), lang.c_str(),
                                                      (uint64_t)seed, audio_cb, word_cb, &ctx, &audio);
    neutts_voice_close(voice);
    if (st != NEUTTS_OK) { if (audio) neutts_audio_free(audio); return nullptr; }
    std::vector<float> pcm = ctx.all;
    if (pcm.empty() && audio) {
        size_t n = 0; const float *s = neutts_audio_samples(audio, &n);
        if (s && n) pcm.assign(s, s + n);
    }
    if (audio) neutts_audio_free(audio);
    jfloatArray out = env->NewFloatArray((jsize)pcm.size());
    if (!pcm.empty()) env->SetFloatArrayRegion(out, 0, (jsize)pcm.size(), pcm.data());
    return out;
}

// Crea una voce clonata .mtv. Ritorna "" se ok, altrimenti l'errore; warnings in coda se presenti.
JNIEXPORT jstring JNICALL Java_it_daprod_dapxneutts_Native_createVoice(
        JNIEnv *env, jobject, jstring encoderJ, jfloatArray samplesJ, jint sampleRate,
        jstring transcriptJ, jstring langJ, jstring outJ) {
    if (!g_model) return env->NewStringUTF("modello non aperto");
    std::string encoder = jstr(env, encoderJ), transcript = jstr(env, transcriptJ);
    std::string lang = jstr(env, langJ), out = jstr(env, outJ);
    jsize n = env->GetArrayLength(samplesJ);
    std::vector<float> samples(n);
    env->GetFloatArrayRegion(samplesJ, 0, n, samples.data());
    uint32_t warnings = 0;
    neutts_status st = neutts_voice_create_ex(g_model, encoder.c_str(), samples.data(), samples.size(),
                                              sampleRate, transcript.c_str(), lang.c_str(), out.c_str(), &warnings);
    if (st != NEUTTS_OK) {
        const char *e = neutts_last_error();
        return env->NewStringUTF(e ? e : "errore creazione voce");
    }
    std::string msg;
    if (warnings & NEUTTS_VOICE_WARN_SHORT) msg += "audio corto (<3s): voce meno simile. ";
    if (warnings & NEUTTS_VOICE_WARN_LONG) msg += "audio lungo (>15s): richieste piu' lente. ";
    if (warnings & NEUTTS_VOICE_WARN_EDGE_NOISE) msg += "possibile rumore ai bordi. ";
    if (warnings & NEUTTS_VOICE_WARN_TIMING) msg += "tempi parola forse imprecisi. ";
    return env->NewStringUTF(msg.c_str());
}

} // extern "C"
