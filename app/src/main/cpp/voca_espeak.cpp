// espeak-ng (the Cairene arz voice) for the on-device voice engine.
//
// The library is loaded at run time with dlopen, never linked: if libespeak-ng.so or its data
// tree is missing, every call here reports the failure and returns nothing, and the rest of the
// app is unaffected. espeak-ng is built from the arz fork in CI and packaged per ABI.
//
// Two rules are not optional:
//  - espeak_Initialize must be called with espeakINITIALIZE_DONT_EXIT (0x10). Without it a
//    missing or incomplete data tree makes the library call exit(1) from inside itself, which
//    kills the process and cannot be caught in Kotlin. That was the worst bug in the first app.
//  - Every failure path returns an error string. Nothing here aborts, and nothing calls exit.
#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>
#include <string>

#define LOG_TAG "voca_espeak"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

using init_fn = int (*)(int, int, const char *, int);
using voice_fn = int (*)(const char *);
using phon_fn = const char *(*)(const void **, int, int);
using term_fn = int (*)(void);

init_fn p_init = nullptr;
voice_fn p_voice = nullptr;
phon_fn p_phon = nullptr;
term_fn p_term = nullptr;
void * espeak_handle = nullptr;
bool espeak_ready = false;

// Kept so a failed start explains itself instead of leaving the caller guessing.
std::string last_error;

const char * kLibrary = "libespeak-ng.so";

void remember(const std::string & what) {
    last_error = what;
    LOGE("%s", last_error.c_str());
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_androidharness_app_data_audio_voca_VocaEspeak_nativeLastError(JNIEnv * env, jclass) {
    return env->NewStringUTF(last_error.c_str());
}

/**
 * Loads the library, initialises it with DONT_EXIT and selects the arz voice.
 * Returns an empty string on success, or a plain reason on failure.
 */
extern "C" JNIEXPORT jstring JNICALL
Java_com_androidharness_app_data_audio_voca_VocaEspeak_nativeInit(JNIEnv * env, jclass, jstring jdata) {
    if (espeak_ready) return env->NewStringUTF("");

    if (espeak_handle == nullptr) {
        espeak_handle = dlopen(kLibrary, RTLD_NOW | RTLD_LOCAL);
        if (espeak_handle == nullptr) {
            const char * why = dlerror();
            remember(std::string("dlopen ") + kLibrary + ": " + (why == nullptr ? "unknown" : why));
            return env->NewStringUTF(last_error.c_str());
        }
    }
    if (p_init == nullptr) p_init = (init_fn) dlsym(espeak_handle, "espeak_Initialize");
    if (p_voice == nullptr) p_voice = (voice_fn) dlsym(espeak_handle, "espeak_SetVoiceByName");
    if (p_phon == nullptr) p_phon = (phon_fn) dlsym(espeak_handle, "espeak_TextToPhonemes");
    if (p_term == nullptr) p_term = (term_fn) dlsym(espeak_handle, "espeak_Terminate");
    if (p_init == nullptr || p_voice == nullptr || p_phon == nullptr) {
        remember("espeak symbols missing");
        return env->NewStringUTF(last_error.c_str());
    }

    const char * data = jdata == nullptr ? nullptr : env->GetStringUTFChars(jdata, nullptr);
    if (data == nullptr) {
        remember("espeak data dir empty");
        return env->NewStringUTF(last_error.c_str());
    }
    // AUDIO_OUTPUT_SYNCHRONOUS (2): we only want phonemes, nothing is played by espeak itself.
    int rate = p_init(2, 0, data, 0x10 /* espeakINITIALIZE_DONT_EXIT */);
    env->ReleaseStringUTFChars(jdata, data);
    if (rate <= 0) {
        remember("espeak init failed (data tree missing or incomplete)");
        return env->NewStringUTF(last_error.c_str());
    }
    if (p_voice("arz") != 0) {
        remember("espeak arz voice missing");
        return env->NewStringUTF(last_error.c_str());
    }
    espeak_ready = true;
    last_error.clear();
    LOGI("espeak ready at %d Hz", rate);
    return env->NewStringUTF("");
}

/**
 * Phonemises one sentence to the IPA string the Kotlin front end consumes.
 * Empty output means "not ready" or "nothing to say", never a crash.
 */
extern "C" JNIEXPORT jstring JNICALL
Java_com_androidharness_app_data_audio_voca_VocaEspeak_nativePhonemes(JNIEnv * env, jclass, jstring jtext) {
    if (!espeak_ready || jtext == nullptr) return env->NewStringUTF("");
    const char * text = env->GetStringUTFChars(jtext, nullptr);
    if (text == nullptr) return env->NewStringUTF("");
    std::string out;
    const char * p = text;
    int guard = 0;
    while (p != nullptr && *p != 0 && guard++ < 4096) {
        const void * cursor = (const void *) p;
        const char * ipa = p_phon(&cursor, 1 /* espeakCHARS_UTF8 */, 0x02 /* espeakPHONEMES_IPA */);
        if (ipa == nullptr) break;
        if (!out.empty()) out += " ";
        out += ipa;
        const char * next = (const char *) cursor;
        if (next == p) break;
        p = next;
    }
    env->ReleaseStringUTFChars(jtext, text);
    return env->NewStringUTF(out.c_str());
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_androidharness_app_data_audio_voca_VocaEspeak_nativeClose(JNIEnv *, jclass) {
    espeak_ready = false;
    if (p_term != nullptr) p_term();
    // The library stays loaded: espeak-ng does not support a clean re-initialise after Terminate
    // in every build, and unloading it under a running synthesis is worse than leaving it mapped.
    return JNI_TRUE;
}
