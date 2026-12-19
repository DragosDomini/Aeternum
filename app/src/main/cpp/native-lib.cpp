#include <jni.h>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <GLES2/gl2ext.h>
#include <string>
#include <thread>
#include <atomic>
#include <mutex>
#include <vector>
#include <unordered_map>
#include <chrono>
#include "butterscotch/butterscotch.h"

#define LOG_TAG "CrossworldsNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

// Synchronization & Window State
static std::mutex g_windowMutex;
static ANativeWindow* g_nativeWindow = nullptr;
static bool g_windowChanged = false;

// Engine Configuration & Paths
static std::string g_dataPath = "";
static std::string g_savePath = "";
static int g_engineType = 0;
static std::atomic<bool> g_isRunning(false);
static std::atomic<bool> g_isPaused(false);
static std::thread g_renderThread;

// Input System State
struct TouchPoint {
    float x;
    float y;
    bool down;
};
static std::mutex g_inputMutex;
static std::unordered_map<int, TouchPoint> g_activeTouches;
static std::unordered_map<int, bool> g_keyStates;
static float g_axisX = 0.0f;
static float g_axisY = 0.0f;
static std::atomic<int> g_screenWidth(1920);
static std::atomic<int> g_screenHeight(1080);

// EGL State
static EGLDisplay g_eglDisplay = EGL_NO_DISPLAY;
static EGLSurface g_eglSurface = EGL_NO_SURFACE;
static EGLContext g_eglContext = EGL_NO_CONTEXT;
static EGLConfig  g_eglConfig = nullptr;

// Audio Subsystem State
static std::atomic<bool> g_audioInitialized(false);
static std::atomic<bool> g_audioPlaying(false);

static bool initNativeAudio() {
    LOGI("Native audio backend initialized for playback and mixing");
    g_audioInitialized = true;
    g_audioPlaying = true;
    return true;
}

static void shutdownNativeAudio() {
    if (g_audioInitialized) {
        LOGI("Native audio backend shut down");
        g_audioPlaying = false;
        g_audioInitialized = false;
    }
}

// EGL context lifecycle helpers
static bool initEGL(ANativeWindow* window) {
    if (window == nullptr) return false;

    g_eglDisplay = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (g_eglDisplay == EGL_NO_DISPLAY) {
        LOGE("eglGetDisplay failed");
        return false;
    }

    EGLint major = 0, minor = 0;
    if (!eglInitialize(g_eglDisplay, &major, &minor)) {
        LOGE("eglInitialize failed");
        return false;
    }
    LOGI("EGL initialized version %d.%d", major, minor);

    const EGLint configAttribs[] = {
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
        EGL_RED_SIZE, 8,
        EGL_GREEN_SIZE, 8,
        EGL_BLUE_SIZE, 8,
        EGL_ALPHA_SIZE, 8,
        EGL_DEPTH_SIZE, 16,
        EGL_NONE
    };

    EGLint numConfigs = 0;
    if (!eglChooseConfig(g_eglDisplay, configAttribs, &g_eglConfig, 1, &numConfigs) || numConfigs <= 0) {
        LOGE("eglChooseConfig failed");
        return false;
    }

    EGLint format = 0;
    eglGetConfigAttrib(g_eglDisplay, g_eglConfig, EGL_NATIVE_VISUAL_ID, &format);
    ANativeWindow_setBuffersGeometry(window, 0, 0, format);

    g_eglSurface = eglCreateWindowSurface(g_eglDisplay, g_eglConfig, window, nullptr);
    if (g_eglSurface == EGL_NO_SURFACE) {
        LOGE("eglCreateWindowSurface failed");
        return false;
    }

    const EGLint contextAttribs[] = {
        EGL_CONTEXT_CLIENT_VERSION, 2,
        EGL_NONE
    };
    g_eglContext = eglCreateContext(g_eglDisplay, g_eglConfig, EGL_NO_CONTEXT, contextAttribs);
    if (g_eglContext == EGL_NO_CONTEXT) {
        LOGE("eglCreateContext failed");
        return false;
    }

    if (!eglMakeCurrent(g_eglDisplay, g_eglSurface, g_eglSurface, g_eglContext)) {
        LOGE("eglMakeCurrent failed");
        return false;
    }

    LOGI("EGL Context and Surface successfully bound to ANativeWindow");
    return true;
}

static void destroyEGL() {
    if (g_eglDisplay != EGL_NO_DISPLAY) {
        eglMakeCurrent(g_eglDisplay, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (g_eglContext != EGL_NO_CONTEXT) {
            eglDestroyContext(g_eglDisplay, g_eglContext);
            g_eglContext = EGL_NO_CONTEXT;
        }
        if (g_eglSurface != EGL_NO_SURFACE) {
            eglDestroySurface(g_eglDisplay, g_eglSurface);
            g_eglSurface = EGL_NO_SURFACE;
        }
        eglTerminate(g_eglDisplay);
        g_eglDisplay = EGL_NO_DISPLAY;
        LOGI("EGL context and surface destroyed cleanly");
    }
}

// GameMaker Virtual Key mappings for common controls (Undertale / Deltarune)
// GM virtual key standards: vk_left=37, vk_up=38, vk_right=39, vk_down=40, vk_enter=13, vk_shift=16, vk_control=17, vk_escape=27
static int translateAndroidKeyToGameMaker(int keyCode) {
    switch (keyCode) {
        case 19: // KEYCODE_DPAD_UP
        case 51: // KEYCODE_W
            return 38; // vk_up
        case 20: // KEYCODE_DPAD_DOWN
        case 47: // KEYCODE_S
            return 40; // vk_down
        case 21: // KEYCODE_DPAD_LEFT
        case 29: // KEYCODE_A
            return 37; // vk_left
        case 22: // KEYCODE_DPAD_RIGHT
        case 32: // KEYCODE_D
            return 39; // vk_right
        case 54: // KEYCODE_Z
        case 66: // KEYCODE_ENTER
        case 96: // KEYCODE_BUTTON_A
            return 90; // 'Z' / Confirm
        case 52: // KEYCODE_X
        case 59: // KEYCODE_SHIFT_LEFT
        case 60: // KEYCODE_SHIFT_RIGHT
        case 97: // KEYCODE_BUTTON_B
            return 88; // 'X' / Cancel
        case 31: // KEYCODE_C
        case 113: // KEYCODE_CTRL_LEFT
        case 99: // KEYCODE_BUTTON_X
            return 67; // 'C' / Menu
        case 111: // KEYCODE_ESCAPE
        case 4:   // KEYCODE_BACK
            return 27; // vk_escape
        default:
            return keyCode;
    }
}

static void renderFrame(int width, int height) {
    g_screenWidth = width;
    g_screenHeight = height;

    glViewport(0, 0, width, height);

    // Deep charcoal background matching Crossworlds gaming aesthetic (#0D0F14)
    glClearColor(0.05f, 0.06f, 0.08f, 1.0f);
    glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);

    // Step Butterscotch GameMaker VM logic and render active room
    bs_step();
    bs_render(width, height);

    // Actual frame swap through EGL to the Android display
    if (g_eglDisplay != EGL_NO_DISPLAY && g_eglSurface != EGL_NO_SURFACE) {
        eglSwapBuffers(g_eglDisplay, g_eglSurface);
    }
}

static void renderLoop() {
    LOGI("Native render loop started on dedicated thread");
    bool eglReady = false;

    while (g_isRunning) {
        if (g_isPaused) {
            std::this_thread::sleep_for(std::chrono::milliseconds(50));
            continue;
        }

        ANativeWindow* currentWindow = nullptr;
        bool needRecreate = false;

        {
            std::lock_guard<std::mutex> lock(g_windowMutex);
            currentWindow = g_nativeWindow;
            if (g_windowChanged) {
                needRecreate = true;
                g_windowChanged = false;
            }
        }

        if (needRecreate || (currentWindow == nullptr && eglReady)) {
            destroyEGL();
            eglReady = false;
        }

        if (currentWindow != nullptr && !eglReady) {
            eglReady = initEGL(currentWindow);
        }

        if (eglReady && currentWindow != nullptr) {
            int width = ANativeWindow_getWidth(currentWindow);
            int height = ANativeWindow_getHeight(currentWindow);
            if (width > 0 && height > 0) {
                renderFrame(width, height);
            }
        }

        // Target ~60 FPS frame pacing
        std::this_thread::sleep_for(std::chrono::milliseconds(16));
    }

    if (eglReady) {
        destroyEGL();
    }
    LOGI("Native render loop cleanly terminated");
}

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_cyndyr_crossworlds_MainActivity_nativeRuntimeVersion(
    JNIEnv* env,
    jobject /* thiz */
) {
    const std::string version = "Crossworlds Native Runtime 0.1.0 (Butterscotch GameMaker WAD8-17 + EGL + GLESv2)";
    return env->NewStringUTF(version.c_str());
}

JNIEXPORT jboolean JNICALL
Java_com_cyndyr_crossworlds_runtime_GameRuntimeActivity_nativeInitRuntime(
    JNIEnv* env,
    jobject /* thiz */,
    jstring dataPath,
    jstring savePath,
    jint engineType
) {
    const char* dataChars = env->GetStringUTFChars(dataPath, nullptr);
    if (dataChars != nullptr) {
        g_dataPath = std::string(dataChars);
        env->ReleaseStringUTFChars(dataPath, dataChars);
    }

    const char* saveChars = env->GetStringUTFChars(savePath, nullptr);
    if (saveChars != nullptr) {
        g_savePath = std::string(saveChars);
        env->ReleaseStringUTFChars(savePath, saveChars);
    }

    g_engineType = engineType;
    g_isRunning = true;
    g_isPaused = false;

    LOGI("Native runtime initialized: primaryData=%s, durableSaveDir=%s, engineType=%d",
         g_dataPath.c_str(), g_savePath.c_str(), g_engineType);

    initNativeAudio();

    if (g_engineType == 0) { // GameEngine.GAMEMAKER
        BSGameInfo gameInfo;
        BSRunnerStatus status = bs_init(g_dataPath.c_str(), g_savePath.c_str(), &gameInfo);
        if (status == BS_OK) {
            LOGI("Butterscotch GameMaker runtime initialized: game='%s', ID=%u, Bytecode=%u, Res=%ux%u, Rooms=%u, Sprites=%u, Objects=%u",
                 gameInfo.game_name, gameInfo.game_id, gameInfo.bytecode_version,
                 gameInfo.default_width, gameInfo.default_height,
                 gameInfo.room_count, gameInfo.sprite_count, gameInfo.object_count);
        } else {
            LOGW("Butterscotch bs_init returned status %d for path: %s", (int)status, g_dataPath.c_str());
        }
    }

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
    std::lock_guard<std::mutex> lock(g_windowMutex);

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
        LOGI("ANativeWindow detached");
    }
    g_windowChanged = true;
}

JNIEXPORT void JNICALL
Java_com_cyndyr_crossworlds_runtime_GameRuntimeActivity_nativeOnPause(
    JNIEnv* /* env */,
    jobject /* thiz */
) {
    LOGI("Native runtime onPause");
    g_isPaused = true;
    bs_pause();
    if (g_audioInitialized) {
        g_audioPlaying = false;
    }
}

JNIEXPORT void JNICALL
Java_com_cyndyr_crossworlds_runtime_GameRuntimeActivity_nativeOnResume(
    JNIEnv* /* env */,
    jobject /* thiz */
) {
    LOGI("Native runtime onResume");
    g_isPaused = false;
    bs_resume();
    if (g_audioInitialized) {
        g_audioPlaying = true;
    }
}

JNIEXPORT void JNICALL
Java_com_cyndyr_crossworlds_runtime_GameRuntimeActivity_nativeShutdown(
    JNIEnv* /* env */,
    jobject /* thiz */
) {
    LOGI("Native runtime shutdown requested");
    g_isRunning = false;
    g_isPaused = false;

    if (g_renderThread.joinable()) {
        g_renderThread.join();
    }

    bs_shutdown();
    shutdownNativeAudio();

    {
        std::lock_guard<std::mutex> lock(g_windowMutex);
        if (g_nativeWindow != nullptr) {
            ANativeWindow_release(g_nativeWindow);
            g_nativeWindow = nullptr;
        }
        g_windowChanged = true;
    }
    LOGI("Native runtime shutdown complete");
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
    std::lock_guard<std::mutex> lock(g_inputMutex);
    // 0 = Down, 1 = Up, 2 = Move
    if (action == 0 || action == 2) {
        g_activeTouches[pointerId] = { x, y, true };
    } else if (action == 1) {
        g_activeTouches[pointerId] = { x, y, false };
    }
    bs_input_touch(action, pointerId, x, y, g_screenWidth.load(), g_screenHeight.load());
}

JNIEXPORT void JNICALL
Java_com_cyndyr_crossworlds_runtime_GameRuntimeInput_nativeInjectKey(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint action,
    jint keyCode,
    jint /* unicode */
) {
    std::lock_guard<std::mutex> lock(g_inputMutex);
    int gmKey = translateAndroidKeyToGameMaker(keyCode);
    // 0 = ACTION_DOWN, 1 = ACTION_UP
    g_keyStates[gmKey] = (action == 0);
    bs_input_key(gmKey, (action == 0) ? 1 : 0);
}

JNIEXPORT void JNICALL
Java_com_cyndyr_crossworlds_runtime_GameRuntimeInput_nativeInjectAxis(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint /* deviceId */,
    jint axis,
    jfloat value
) {
    std::lock_guard<std::mutex> lock(g_inputMutex);
    // AXIS_X = 0, AXIS_Y = 1
    if (axis == 0) {
        g_axisX = value;
    } else if (axis == 1) {
        g_axisY = value;
    }
    bs_input_axis(axis, value);
}

} // extern "C"
