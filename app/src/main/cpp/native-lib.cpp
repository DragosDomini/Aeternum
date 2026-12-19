#include <jni.h>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <GLES2/gl2.h>
#include <GLES2/gl2ext.h>
#include <string>
#include <thread>
#include <atomic>

#define LOG_TAG "CrossworldsButterscotch"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static ANativeWindow* g_nativeWindow = nullptr;
static std::string g_dataPath = "";
static int g_engineType = 0;
static std::atomic<bool> g_isRunning(false);
static std::atomic<bool> g_isPaused(false);
static std::thread g_renderThread;

// Butterscotch VM / Runner Integration Adapter Stubs & Hooks
// (Based on upstream Android implementation reference commits: afe0d080cd and 7ececa3b3b)
static void butterscotch_vm_init(const char* data_path, int engine_type) {
    LOGI("Butterscotch VM initializing with data path: %s (engine: %d)", data_path, engine_type);
}

static void butterscotch_vm_render_tick() {
    if (g_nativeWindow != nullptr) {
        // Clear screen with a crisp dark gaming backdrop (or execute GL render pass)
        glClearColor(0.05f, 0.06f, 0.08f, 1.0f);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
    }
}

static void butterscotch_vm_shutdown() {
    LOGI("Butterscotch VM shutting down");
}

static void renderLoop() {
    LOGI("Butterscotch render thread started");
    while (g_isRunning) {
        if (g_isPaused) {
            std::this_thread::sleep_for(std::chrono::milliseconds(50));
            continue;
        }

        if (g_nativeWindow != nullptr) {
            int width = ANativeWindow_getWidth(g_nativeWindow);
            int height = ANativeWindow_getHeight(g_nativeWindow);
            if (width > 0 && height > 0) {
                glViewport(0, 0, width, height);
                butterscotch_vm_render_tick();
            }
        }

        // Target ~60 FPS frame pacing
        std::this_thread::sleep_for(std::chrono::milliseconds(16));
    }
    LOGI("Butterscotch render thread exited");
}

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_cyndyr_crossworlds_MainActivity_nativeRuntimeVersion(
    JNIEnv* env,
    jobject /* thiz */
) {
    const std::string version = "Butterscotch GameMaker Runtime Adapter 1.0 (Upstream Android Ref)";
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
    g_isPaused = false;

    LOGI("Native runtime init invoked for: %s", g_dataPath.c_str());
    butterscotch_vm_init(g_dataPath.c_str(), g_engineType);

    // Start dedicated native render/execution thread
    g_renderThread = std::thread(renderLoop);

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
            LOGI("ANativeWindow acquired successfully: %dx%d",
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
    LOGI("Native runtime paused");
    g_isPaused = true;
}

JNIEXPORT void JNICALL
Java_com_cyndyr_crossworlds_runtime_GameRuntimeActivity_nativeOnResume(
    JNIEnv* /* env */,
    jobject /* thiz */
) {
    LOGI("Native runtime resumed");
    g_isPaused = false;
}

JNIEXPORT void JNICALL
Java_com_cyndyr_crossworlds_runtime_GameRuntimeActivity_nativeShutdown(
    JNIEnv* /* env */,
    jobject /* thiz */
) {
    LOGI("Native runtime shutdown initiated");
    g_isRunning = false;
    g_isPaused = false;

    if (g_renderThread.joinable()) {
        g_renderThread.join();
    }

    butterscotch_vm_shutdown();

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
    // Forward touch events into Butterscotch event queue
}

JNIEXPORT void JNICALL
Java_com_cyndyr_crossworlds_runtime_GameRuntimeInput_nativeInjectKey(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint action,
    jint keyCode,
    jint unicode
) {
    // Forward keyboard events into Butterscotch event queue
}

JNIEXPORT void JNICALL
Java_com_cyndyr_crossworlds_runtime_GameRuntimeInput_nativeInjectAxis(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint deviceId,
    jint axis,
    jfloat value
) {
    // Forward gamepad/joystick axes into Butterscotch event queue
}

} // extern "C"
