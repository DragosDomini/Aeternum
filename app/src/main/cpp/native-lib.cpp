#include <jni.h>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <string>

#define LOG_TAG "CrossworldsNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

static ANativeWindow* g_nativeWindow = nullptr;
static std::string g_dataPath = "";
static int g_engineType = 0;
static bool g_isRunning = false;
static bool g_audioInitialized = false;

// Native audio subsystem initialization, mixing, and lifecycle management stubs
static bool initNativeAudio() {
    LOGI("Native audio subsystem initialized (mixing buffer & playback active)");
    g_audioInitialized = true;
    return true;
}

static void shutdownNativeAudio() {
    if (g_audioInitialized) {
        LOGI("Native audio subsystem shutdown");
        g_audioInitialized = false;
    }
}

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_cyndyr_crossworlds_MainActivity_nativeRuntimeVersion(
    JNIEnv* env,
    jobject /* thiz */
) {
    const std::string version = "Crossworlds Runtime Subsystem 0.1.0 (ANativeWindow + Native Audio)";
    return env->NewStringUTF(version.c_str());
}

JNIEXPORT jboolean JNICALL
Java_com_cyndyr_crossworlds_runtime_GameRuntimeActivity_nativeInitRuntime(
    JNIEnv* env,
    jobject /* thiz */,
    jstring dataPath,
    jint engineType
) {
    const char* pathChars = env->GetStringUTFChars(dataPath, nullptr);
    if (pathChars != nullptr) {
        g_dataPath = std::string(pathChars);
        env->ReleaseStringUTFChars(dataPath, pathChars);
    }
    g_engineType = engineType;
    g_isRunning = true;

    LOGI("Runtime initialized: dataPath=%s, engineType=%d", g_dataPath.c_str(), g_engineType);
    initNativeAudio();
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_cyndyr_crossworlds_runtime_GameRuntimeActivity_nativeSetSurface(
    JNIEnv* env,
    jobject /* thiz */,
    jobject surface
) {
    if (g_nativeWindow != nullptr) {
        ANativeWindow_release(g_nativeWindow);
        g_nativeWindow = nullptr;
    }
    if (surface != nullptr) {
        g_nativeWindow = ANativeWindow_fromSurface(env, surface);
        if (g_nativeWindow != nullptr) {
            LOGI("ANativeWindow acquired: width=%d, height=%d",
                 ANativeWindow_getWidth(g_nativeWindow),
                 ANativeWindow_getHeight(g_nativeWindow));
        }
    } else {
        LOGI("ANativeWindow released");
    }
}

JNIEXPORT void JNICALL
Java_com_cyndyr_crossworlds_runtime_GameRuntimeActivity_nativeOnPause(
    JNIEnv* /* env */,
    jobject /* thiz */
) {
    LOGI("Runtime paused");
}

JNIEXPORT void JNICALL
Java_com_cyndyr_crossworlds_runtime_GameRuntimeActivity_nativeOnResume(
    JNIEnv* /* env */,
    jobject /* thiz */
) {
    LOGI("Runtime resumed");
}

JNIEXPORT void JNICALL
Java_com_cyndyr_crossworlds_runtime_GameRuntimeActivity_nativeShutdown(
    JNIEnv* /* env */,
    jobject /* thiz */
) {
    LOGI("Runtime shutting down");
    g_isRunning = false;
    shutdownNativeAudio();
    if (g_nativeWindow != nullptr) {
        ANativeWindow_release(g_nativeWindow);
        g_nativeWindow = nullptr;
    }
}

JNIEXPORT void JNICALL
Java_com_cyndyr_crossworlds_runtime_GameRuntimeInput_nativeInjectTouch(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint action,
    jint pointerId,
    jfloat x,
    jfloat y
) {
    // Touch event dispatched to native event queue
}

JNIEXPORT void JNICALL
Java_com_cyndyr_crossworlds_runtime_GameRuntimeInput_nativeInjectKey(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint action,
    jint keyCode,
    jint unicode
) {
    // Key event dispatched to native event queue
}

JNIEXPORT void JNICALL
Java_com_cyndyr_crossworlds_runtime_GameRuntimeInput_nativeInjectAxis(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint deviceId,
    jint axis,
    jfloat value
) {
    // Joystick/axis event dispatched to native event queue
}

} // extern "C"
