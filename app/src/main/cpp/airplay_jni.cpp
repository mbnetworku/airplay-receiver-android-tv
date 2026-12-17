// Bridge between RPiPlay's AirPlay server core (C) and the Kotlin app.
//  - Video: encrypted H.264 is decrypted by the core and handed to Kotlin, which decodes it with MediaCodec.
//  - Audio: AAC-ELD is decoded here with fdk-aac, and the PCM is handed to Kotlin for AudioTrack.
//  - Network announcement: the core builds the service records, Kotlin announces them with NsdManager.
#include <jni.h>
#include <pthread.h>
#include <string.h>
#include <stdlib.h>
#include <android/log.h>

extern "C" {
#include "raop.h"
#include "dnssd.h"
#include "stream.h"
#include "aacdecoder_lib.h"
extern void (*dnssd_android_register_cb)(int kind, const char *name, unsigned short port, const unsigned char *txt, int txt_len);
extern void (*dnssd_android_unregister_cb)(int kind);
extern int dnssd_android_password;
}

#define TAG "AirPlay"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

static JavaVM *g_vm = nullptr;
static jobject g_core = nullptr;          // global ref to the Kotlin AirPlayCore
static jmethodID m_register, m_unregister, m_video, m_pcm, m_connect, m_disconnect, m_volume, m_flush, m_approve, m_vplay, m_vrate, m_vseek, m_vstop, m_vinfo;
static pthread_key_t g_key;
static raop_t *g_raop = nullptr;
static dnssd_t *g_dnssd = nullptr;
static HANDLE_AACDECODER g_dec = nullptr;
static pthread_mutex_t g_dec_lock = PTHREAD_MUTEX_INITIALIZER;

static void detach_thread(void *) { if (g_vm) g_vm->DetachCurrentThread(); }

// Native threads of the AirPlay core call back into Kotlin, so each one is attached once and detached when it ends.
static JNIEnv *env_for_thread() {
    JNIEnv *env = nullptr;
    if (g_vm->GetEnv((void **) &env, JNI_VERSION_1_6) == JNI_OK) return env;
    if (g_vm->AttachCurrentThread(&env, nullptr) != JNI_OK) return nullptr;
    pthread_setspecific(g_key, env);
    return env;
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    g_vm = vm;
    pthread_key_create(&g_key, detach_thread);
    return JNI_VERSION_1_6;
}

// ---- Audio decoder (AAC-ELD, 44.1 kHz stereo, the format AirPlay mirroring uses) ----
static void open_decoder() {
    pthread_mutex_lock(&g_dec_lock);
    if (g_dec) { aacDecoder_Close(g_dec); g_dec = nullptr; }
    g_dec = aacDecoder_Open(TT_MP4_RAW, 1);
    if (g_dec) {
        UCHAR eld_conf[] = {0xF8, 0xE8, 0x50, 0x00};   // AudioSpecificConfig for AAC-ELD
        UCHAR *conf[] = {eld_conf};
        UINT conf_len = sizeof(eld_conf);
        if (aacDecoder_ConfigRaw(g_dec, conf, &conf_len) != AAC_DEC_OK) LOGE("aac ConfigRaw failed");
    } else LOGE("aacDecoder_Open failed");
    pthread_mutex_unlock(&g_dec_lock);
}

static void cb_audio(void *cls, raop_ntp_t *ntp, aac_decode_struct *data) {
    JNIEnv *env = env_for_thread();
    if (!env || !data || data->data_len <= 0) return;
    static INT_PCM pcm[4096];
    pthread_mutex_lock(&g_dec_lock);
    if (!g_dec) { pthread_mutex_unlock(&g_dec_lock); return; }
    UCHAR *in[] = {data->data};
    UINT size = data->data_len, valid = data->data_len;
    int n = 0;
    if (aacDecoder_Fill(g_dec, in, &size, &valid) == AAC_DEC_OK &&
        aacDecoder_DecodeFrame(g_dec, pcm, 4096, 0) == AAC_DEC_OK) {
        CStreamInfo *info = aacDecoder_GetStreamInfo(g_dec);
        if (info) n = info->frameSize * info->numChannels;
    }
    pthread_mutex_unlock(&g_dec_lock);
    if (n > 0) {
        jobject bb = env->NewDirectByteBuffer(pcm, n * sizeof(INT_PCM));
        env->CallVoidMethod(g_core, m_pcm, bb, (jint) (n * sizeof(INT_PCM)));
        env->DeleteLocalRef(bb);
    }
}

static void cb_video(void *cls, raop_ntp_t *ntp, h264_decode_struct *data) {
    JNIEnv *env = env_for_thread();
    if (!env || !data || data->data_len <= 0) return;
    jobject bb = env->NewDirectByteBuffer(data->data, data->data_len);
    // frame_type 0 = the SPS/PPS "codec config" packet, 1 = a picture
    env->CallVoidMethod(g_core, m_video, bb, (jint) data->data_len, (jboolean) (data->frame_type == 0), (jlong) data->pts);
    env->DeleteLocalRef(bb);
    if (env->ExceptionCheck()) { env->ExceptionClear(); }
}

static void cb_conn_init(void *) {
    open_decoder();
    JNIEnv *env = env_for_thread();
    if (env) env->CallVoidMethod(g_core, m_connect);
}
static void cb_conn_destroy(void *) {
    JNIEnv *env = env_for_thread();
    if (env) env->CallVoidMethod(g_core, m_disconnect);
}
static void cb_flush(void *) {
    JNIEnv *env = env_for_thread();
    if (env) env->CallVoidMethod(g_core, m_flush);
}
static void cb_volume(void *, float v) {
    JNIEnv *env = env_for_thread();
    if (env) env->CallVoidMethod(g_core, m_volume, (jfloat) v);
}
// A device asks to mirror: Kotlin shows Allow / Deny on the TV and returns the answer (it may wait for the user).
static int cb_approve(void *, const char *name, const char *model, const char *id) {
    JNIEnv *env = env_for_thread();
    if (!env) return 1;
    jstring jn = env->NewStringUTF(name), jm = env->NewStringUTF(model), ji = env->NewStringUTF(id);
    jboolean ok = env->CallBooleanMethod(g_core, m_approve, jn, jm, ji);
    env->DeleteLocalRef(jn); env->DeleteLocalRef(jm); env->DeleteLocalRef(ji);
    return ok ? 1 : 0;
}
// ---- AirPlay video: the phone sends a web address to play and then controls the player ----
static int cb_video_play(void *, const char *url, double start, int start_in_seconds) {
    JNIEnv *env = env_for_thread();
    if (!env) return 0;
    jstring ju = env->NewStringUTF(url);
    jboolean ok = env->CallBooleanMethod(g_core, m_vplay, ju, (jdouble) start, (jboolean) start_in_seconds);
    env->DeleteLocalRef(ju);
    return ok ? 1 : 0;
}
static void cb_video_rate(void *, double rate) { JNIEnv *env = env_for_thread(); if (env) env->CallVoidMethod(g_core, m_vrate, (jdouble) rate); }
static void cb_video_seek(void *, double sec) { JNIEnv *env = env_for_thread(); if (env) env->CallVoidMethod(g_core, m_vseek, (jdouble) sec); }
static void cb_video_stop(void *) { JNIEnv *env = env_for_thread(); if (env) env->CallVoidMethod(g_core, m_vstop); }
static void cb_video_info(void *, double *duration, double *position, double *rate, int *ready) {
    JNIEnv *env = env_for_thread();
    if (!env) return;
    jdoubleArray arr = env->NewDoubleArray(4);
    env->CallVoidMethod(g_core, m_vinfo, arr);
    jdouble v[4];
    env->GetDoubleArrayRegion(arr, 0, 4, v);
    env->DeleteLocalRef(arr);
    *duration = v[0]; *position = v[1]; *rate = v[2]; *ready = v[3] > 0.5 ? 1 : 0;
}

static void cb_log(void *, int level, const char *msg) {
    if (level <= 3) LOGE("%s", msg); else LOGI("%s", msg);
}

static void cb_dnssd_register(int kind, const char *name, unsigned short port, const unsigned char *txt, int len) {
    JNIEnv *env = env_for_thread();
    if (!env) return;
    jstring jn = env->NewStringUTF(name);
    jbyteArray jt = env->NewByteArray(len);
    env->SetByteArrayRegion(jt, 0, len, (const jbyte *) txt);
    env->CallVoidMethod(g_core, m_register, (jint) kind, jn, (jint) port, jt);
    env->DeleteLocalRef(jn);
    env->DeleteLocalRef(jt);
}
static void cb_dnssd_unregister(int kind) {
    JNIEnv *env = env_for_thread();
    if (env) env->CallVoidMethod(g_core, m_unregister, (jint) kind);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_mb_airplay_AirPlayCore_nativeStart(JNIEnv *env, jobject self, jstring jname, jbyteArray jhw, jstring jpass) {
    if (g_raop) return 0;
    g_core = env->NewGlobalRef(self);
    jclass c = env->GetObjectClass(self);
    m_register = env->GetMethodID(c, "onRegister", "(ILjava/lang/String;I[B)V");
    m_unregister = env->GetMethodID(c, "onUnregister", "(I)V");
    m_video = env->GetMethodID(c, "onVideo", "(Ljava/nio/ByteBuffer;IZJ)V");
    m_pcm = env->GetMethodID(c, "onPcm", "(Ljava/nio/ByteBuffer;I)V");
    m_connect = env->GetMethodID(c, "onConnect", "()V");
    m_disconnect = env->GetMethodID(c, "onDisconnect", "()V");
    m_volume = env->GetMethodID(c, "onVolume", "(F)V");
    m_flush = env->GetMethodID(c, "onFlush", "()V");
    m_approve = env->GetMethodID(c, "onApprove", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Z");
    m_vplay = env->GetMethodID(c, "onVideoPlay", "(Ljava/lang/String;DZ)Z");
    m_vrate = env->GetMethodID(c, "onVideoRate", "(D)V");
    m_vseek = env->GetMethodID(c, "onVideoSeek", "(D)V");
    m_vstop = env->GetMethodID(c, "onVideoStop", "()V");
    m_vinfo = env->GetMethodID(c, "onVideoInfo", "([D)V");

    dnssd_android_register_cb = cb_dnssd_register;
    dnssd_android_unregister_cb = cb_dnssd_unregister;

    raop_callbacks_t cbs;
    memset(&cbs, 0, sizeof(cbs));
    cbs.conn_init = cb_conn_init;
    cbs.conn_destroy = cb_conn_destroy;
    cbs.audio_process = cb_audio;
    cbs.video_process = cb_video;
    cbs.audio_flush = cb_flush;
    cbs.video_flush = cb_flush;
    cbs.audio_set_volume = cb_volume;
    cbs.approve = cb_approve;
    cbs.video_play = cb_video_play;
    cbs.video_rate = cb_video_rate;
    cbs.video_seek = cb_video_seek;
    cbs.video_stop = cb_video_stop;
    cbs.video_info = cb_video_info;

    g_raop = raop_init(10, &cbs);
    if (!g_raop) { LOGE("raop_init failed"); return -1; }
    const char *pw = jpass ? env->GetStringUTFChars(jpass, nullptr) : nullptr;
    raop_set_password(g_raop, pw);
    dnssd_android_password = (pw && pw[0]) ? 1 : 0;
    if (pw) env->ReleaseStringUTFChars(jpass, pw);
    raop_set_log_callback(g_raop, cb_log, nullptr);
    raop_set_log_level(g_raop, RAOP_LOG_INFO);

    unsigned short port = 0;
    if (raop_start(g_raop, &port) < 0) { LOGE("raop_start failed"); return -2; }
    raop_set_port(g_raop, port);
    LOGI("AirPlay server listening on port %d", port);

    const char *name = env->GetStringUTFChars(jname, nullptr);
    jbyte hw[6];
    env->GetByteArrayRegion(jhw, 0, 6, hw);
    int err = 0;
    g_dnssd = dnssd_init(name, (int) strlen(name), (const char *) hw, 6, &err);
    env->ReleaseStringUTFChars(jname, name);
    if (!g_dnssd || err) { LOGE("dnssd_init failed"); return -3; }
    raop_set_dnssd(g_raop, g_dnssd);
    dnssd_register_raop(g_dnssd, port);
    dnssd_register_airplay(g_dnssd, port);   // one server answers both services, so both use the same port
    return port;
}

extern "C" JNIEXPORT void JNICALL
Java_com_mb_airplay_AirPlayCore_nativeStop(JNIEnv *env, jobject self) {
    if (!g_raop) return;
    raop_destroy(g_raop);
    g_raop = nullptr;
    if (g_dnssd) {
        dnssd_unregister_raop(g_dnssd);
        dnssd_unregister_airplay(g_dnssd);
        dnssd_destroy(g_dnssd);
        g_dnssd = nullptr;
    }
    pthread_mutex_lock(&g_dec_lock);
    if (g_dec) { aacDecoder_Close(g_dec); g_dec = nullptr; }
    pthread_mutex_unlock(&g_dec_lock);
    if (g_core) { env->DeleteGlobalRef(g_core); g_core = nullptr; }
}

// The TV's video player tells the phone what it is doing (loading, playing, paused, stopped).
extern "C" JNIEXPORT void JNICALL
Java_com_mb_airplay_AirPlayCore_nativeVideoEvent(JNIEnv *env, jobject self, jstring jstate) {
    if (!g_raop) return;
    const char *st = env->GetStringUTFChars(jstate, nullptr);
    raop_video_event(g_raop, st);
    env->ReleaseStringUTFChars(jstate, st);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_mb_airplay_AirPlayCore_nativeFetchPlaylist(JNIEnv *env, jobject, jstring url) {
    const char *address = env->GetStringUTFChars(url, nullptr);
    if (!address) return nullptr;
    int size = 0;
    char *bytes = raop_fetch_playlist(address, &size);
    env->ReleaseStringUTFChars(url, address);
    if (!bytes) return nullptr;
    jbyteArray result = env->NewByteArray(size);
    if (result) env->SetByteArrayRegion(result, 0, size, reinterpret_cast<jbyte *>(bytes));
    free(bytes);
    return result;
}
