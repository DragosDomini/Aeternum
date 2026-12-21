#include <jni.h>
#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <errno.h>
#include <sys/stat.h>
#include <dirent.h>
#include <strings.h>
#include <android/log.h>
#include <GLES3/gl3.h>

#include "common.h"
#include "data_win.h"
#include "diag.h"
#include "runner.h"
#include "overlay_file_system.h"
#include "ma_audio_system.h"
#include "noop_audio_system.h"
#include "gl/gl_renderer.h"
#include "stb_ds.h"

#define LOG_TAG "Butterscotch"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO,  LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN,  LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

// ===[ Runner state ]===

static Runner* gRunner = nullptr;

// Global attributes that we need to store to persist between game_change calls.
static char* gRootGameDir = nullptr;
static char* gCurrentDataWinPath = nullptr;
static char* gSavesPath = nullptr;
static char gLastError[512] = "";
static bool gAudioInitialized = false;
static bool gAudioMuted = false;
static float gHostAudioVolume = 1.0f;
static bool gGraphicsInitialized = false;
static YoYoOperatingSystem gReportedOs = OS_WINDOWS;

static void setLastError(const char* msg) {
    if (msg == nullptr) {
        gLastError[0] = '\0';
    } else {
        snprintf(gLastError, sizeof(gLastError), "%s", msg);
        Diag_setFatal("%s", gLastError);
        LOGE("%s", gLastError);
    }
}

static bool pathsReferToSameDir(const char* a, const char* b) {
    if (a == nullptr || b == nullptr) return false;
    size_t lenA = strlen(a);
    size_t lenB = strlen(b);
    while (lenA > 1 && (a[lenA - 1] == '/' || a[lenA - 1] == '\\')) lenA--;
    while (lenB > 1 && (b[lenB - 1] == '/' || b[lenB - 1] == '\\')) lenB--;
    if (lenA != lenB) return false;
    return strncmp(a, b, lenA) == 0;
}

static bool hasParentTraversalSegment(const char* path) {
    if (path == nullptr) return false;
    const char* p = path;
    while (*p != '\0') {
        while (*p == '/' || *p == '\\') p++;
        if (*p == '\0') break;
        const char* start = p;
        while (*p != '\0' && *p != '/' && *p != '\\') p++;
        if ((p - start) == 2 && start[0] == '.' && start[1] == '.') {
            return true;
        }
    }
    return false;
}

static char* parentDirectoryOf(const char* path) {
    if (path == nullptr || path[0] == '\0') return safeStrdup(".");
    char* copy = safeStrdup(path);
    char* lastSlash = strrchr(copy, '/');
    char* lastBackslash = strrchr(copy, '\\');
    char* sep = (lastSlash > lastBackslash) ? lastSlash : lastBackslash;
    if (sep != nullptr) {
        if (sep == copy) {
            copy[1] = '\0';
        } else {
            *sep = '\0';
        }
    } else {
        free(copy);
        return safeStrdup(".");
    }
    return copy;
}

static char* findPathCaseInsensitive(const char* baseDir, const char* relPath) {
    if (baseDir == nullptr || relPath == nullptr) return nullptr;
    char* current = safeStrdup(baseDir);
    size_t curLen = strlen(current);
    while (curLen > 1 && current[curLen - 1] == '/') current[--curLen] = '\0';

    char* copy = safeStrdup(relPath);
    for (size_t i = 0; copy[i] != '\0'; i++) {
        if (copy[i] == '\\') copy[i] = '/';
    }

    char* saveptr = nullptr;
    char* token = strtok_r(copy, "/", &saveptr);
    bool ok = true;
    while (token != nullptr) {
        if (strcmp(token, ".") == 0 || token[0] == '\0') {
            token = strtok_r(nullptr, "/", &saveptr);
            continue;
        }
        if (strcmp(token, "..") == 0) {
            char* lastSlash = strrchr(current, '/');
            if (lastSlash != nullptr && lastSlash != current) {
                *lastSlash = '\0';
            } else if (lastSlash == current) {
                current[1] = '\0';
            }
            token = strtok_r(nullptr, "/", &saveptr);
            continue;
        }
        size_t cLen = strlen(current);
        size_t tLen = strlen(token);
        char* exact = safeMalloc(cLen + 1 + tLen + 1);
        snprintf(exact, cLen + 1 + tLen + 1, "%s/%s", current, token);
        struct stat st;
        if (stat(exact, &st) == 0) {
            free(current);
            current = exact;
            token = strtok_r(nullptr, "/", &saveptr);
            continue;
        }
        free(exact);

        DIR* dir = opendir(current);
        if (dir == nullptr) { ok = false; break; }
        const char* match = nullptr;
        struct dirent* ent;
        while ((ent = readdir(dir)) != nullptr) {
            if (strcasecmp(ent->d_name, token) == 0) {
                match = ent->d_name;
                break;
            }
        }
        if (match == nullptr) {
            closedir(dir);
            ok = false;
            break;
        }
        size_t mLen = strlen(match);
        char* next = safeMalloc(cLen + 1 + mLen + 1);
        snprintf(next, cLen + 1 + mLen + 1, "%s/%s", current, match);
        closedir(dir);
        free(current);
        current = next;
        token = strtok_r(nullptr, "/", &saveptr);
    }
    free(copy);
    if (!ok) {
        free(current);
        return nullptr;
    }
    return current;
}
// Host-owned offscreen FBO that the composited frame is presented into for post-processing; 0 == straight to the window
static GLuint gHostFramebuffer = 0;
static float gWidescreenHackAspectRatio = 0.0f;
static float gFreeCamPanX = 0.0f;
static float gFreeCamPanY = 0.0f;
static float gFreeCamZoom = 1.0f;
static float gNormalizedCursorX = 0.0f;
static float gNormalizedCursorY = 0.0f;
// We don't need to worry about game changes because the profiler will be automatically disabled then
static int32_t gProfilerStartedAtFrame = 0;

// Android has no platformGetWindowSize like the desktop, so we cache the EGL surface size the host
// passes into stepAndDraw and expose it through the getWindowSize hook below.
static int32_t gWindowW = 0;
static int32_t gWindowH = 0;

// Returns false until the first frame so callers fall back to the GEN8 default instead of reading 0x0.
static bool androidGetWindowSize(int32_t* outW, int32_t* outH) {
    if (gWindowW <= 0 || gWindowH <= 0) return false;
    if (outW != nullptr) *outW = gWindowW;
    if (outH != nullptr) *outH = gWindowH;
    return true;
}

// ===[ JNI -> Kotlin push callbacks ]===

static JavaVM* gJvm = nullptr;
static jclass gNativeClass = nullptr;
static jmethodID gOnTitleChangedMethod = nullptr;
static jmethodID gOnGameSizeChangedMethod = nullptr;

static JNIEnv* getEnvNoAttach(void) {
    if (gJvm == nullptr) return nullptr;
    JNIEnv* env = nullptr;
    if ((*gJvm)->GetEnv(gJvm, (void**) &env, JNI_VERSION_1_6) != JNI_OK) return nullptr;
    return env;
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, MAYBE_UNUSED void* reserved) {
    gJvm = vm;
    JNIEnv* env = nullptr;
    if ((*vm)->GetEnv(vm, (void**) &env, JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;

    jclass localCls = (*env)->FindClass(env, "net/perfectdreams/butterscotch/android/ButterscotchNative");
    if (localCls == nullptr) {
        LOGE("JNI_OnLoad: FindClass failed for ButterscotchNative");
        return JNI_ERR;
    }
    gNativeClass = (*env)->NewGlobalRef(env, localCls);
    (*env)->DeleteLocalRef(env, localCls);

    gOnTitleChangedMethod = (*env)->GetStaticMethodID(env, gNativeClass, "onTitleChanged", "(Ljava/lang/String;)V");
    gOnGameSizeChangedMethod = (*env)->GetStaticMethodID(env, gNativeClass, "onGameSizeChanged", "(II)V");
    if (gOnTitleChangedMethod == nullptr || gOnGameSizeChangedMethod == nullptr) {
        LOGE("JNI_OnLoad: GetStaticMethodID failed");
        return JNI_ERR;
    }
    return JNI_VERSION_1_6;
}

static void setWindowTitle(const char* title) {
    if (title == nullptr) title = "";
    LOGI("Window title: %s", title);
    JNIEnv* env = getEnvNoAttach();
    if (env == nullptr || gNativeClass == nullptr) return;
    jstring jTitle = (*env)->NewStringUTF(env, title);
    (*env)->CallStaticVoidMethod(env, gNativeClass, gOnTitleChangedMethod, jTitle);
    (*env)->DeleteLocalRef(env, jTitle);
}

// ===[ JNI exports ]===

#define JNI_FN(name) Java_net_perfectdreams_butterscotch_android_ButterscotchNative_##name

JNIEXPORT void JNICALL JNI_FN(init)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls) {
    // Set stdout and stderr to not be buffered
    setvbuf(stdout, nullptr, _IOLBF, 0);
    setvbuf(stderr, nullptr, _IONBF, 0);
    LOGI("Butterscotch native init");
}

JNIEXPORT jstring JNICALL JNI_FN(getLastError)(JNIEnv* env, MAYBE_UNUSED jclass cls) {
    const char* fatal = Diag_getFatal();
    if (fatal != nullptr && fatal[0] != '\0') {
        return (*env)->NewStringUTF(env, fatal);
    }
    if (gLastError[0] == '\0') return nullptr;
    return (*env)->NewStringUTF(env, gLastError);
}

JNIEXPORT jboolean JNICALL JNI_FN(isAudioInitialized)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls) {
    return gAudioInitialized ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL JNI_FN(getAudioInitError)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls) {
    if (gRunner == nullptr || gRunner->audioSystem == nullptr || gRunner->audioSystem->vtable == nullptr) {
        return gAudioInitialized ? 0 : -1;
    }
    if (gRunner->audioSystem->vtable->getInitError != nullptr) {
        return (jint) gRunner->audioSystem->vtable->getInitError(gRunner->audioSystem);
    }
    return gAudioInitialized ? 0 : -1;
}

JNIEXPORT jstring JNICALL JNI_FN(getNativeDiagnosticLogs)(JNIEnv* env, MAYBE_UNUSED jclass cls) {
    char buf[4096];
    size_t len = Diag_copyLogs(buf, sizeof(buf));
    if (len == 0) return nullptr;
    return (*env)->NewStringUTF(env, buf);
}

JNIEXPORT jboolean JNICALL JNI_FN(isGraphicsInitialized)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls) {
    return gGraphicsInitialized ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL JNI_FN(getTargetFrameHz)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls) {
    Runner* runner = gRunner;
    if (runner == nullptr || runner->currentRoom == nullptr) return 0;
    return (jint) runner->currentRoom->speed;
}

// Fills out[4] with the letterboxed game viewport (x, y, w, h) in window pixels, as computed by the last stepAndDraw.
// This is the same box the runner blits the game into inside the host framebuffer, so the host can post-process the game region without touching the letterbox bars.
JNIEXPORT void JNICALL JNI_FN(getViewport)(JNIEnv* env, MAYBE_UNUSED jclass cls, jintArray out) {
    Runner* runner = gRunner;
    jint values[4];
    if (runner == nullptr) {
        values[0] = 0;
        values[1] = 0;
        values[2] = 0;
        values[3] = 0;
    } else {
        values[0] = (jint) runner->viewportX;
        values[1] = (jint) runner->viewportY;
        values[2] = (jint) runner->viewportW;
        values[3] = (jint) runner->viewportH;
    }
    (*env)->SetIntArrayRegion(env, out, 0, 4, values);
}

JNIEXPORT jint JNICALL JNI_FN(getRoomCount)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls) {
    Runner* runner = gRunner;
    if (runner == nullptr || runner->currentRoom == nullptr || runner->dataWin == nullptr) return 0;
    return (jint) runner->dataWin->room.count;
}

JNIEXPORT jstring JNICALL JNI_FN(getRoomName)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls, jint roomIndex) {
    Runner* runner = gRunner;
    if (runner == nullptr || runner->currentRoom == nullptr || runner->dataWin == nullptr) return nullptr;
    if (roomIndex < 0 || (uint32_t) roomIndex >= runner->dataWin->room.count) return nullptr;
    const char* name = runner->dataWin->room.rooms[roomIndex].name;
    return name != nullptr ? (*env)->NewStringUTF(env, name) : nullptr;
}

JNIEXPORT void JNICALL JNI_FN(gotoRoom)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls, jint roomIndex) {
    Runner* runner = gRunner;
    if (runner == nullptr || runner->currentRoom == nullptr || runner->dataWin == nullptr) return;
    if (roomIndex < 0 || (uint32_t) roomIndex >= runner->dataWin->room.count) return;
    runner->pendingRoom = roomIndex;
}

JNIEXPORT void JNICALL JNI_FN(setWidescreenHackAspectRatio)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls, jfloat aspectRatio) {
    gWidescreenHackAspectRatio = aspectRatio;
}

// panX/panY are fractions of the (zoomed) view, zoom is a magnification multiplier (1.0 = identity).
JNIEXPORT void JNICALL JNI_FN(setFreeCamera)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls, jfloat panX, jfloat panY, jfloat zoom) {
    gFreeCamPanX = panX;
    gFreeCamPanY = panY;
    gFreeCamZoom = zoom;
}

JNIEXPORT void JNICALL JNI_FN(setNormalizedCursorPosition)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls, jfloat x, jfloat y) {
    gNormalizedCursorX = x;
    gNormalizedCursorY = y;
}

JNIEXPORT void JNICALL JNI_FN(setMouseButtonState)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls, jint button, jboolean down) {
    Runner* runner = gRunner;
    if (runner == nullptr) return;

    if (down) {
        RunnerMouse_onButtonDown(runner->mouse, button);
    } else {
        RunnerMouse_onButtonUp(runner->mouse, button);
    }
}

// ===[ DataWin handle API ]===

JNIEXPORT jlong JNICALL JNI_FN(dataWinParseLight)(JNIEnv* env, MAYBE_UNUSED jclass cls, jstring jWadPath) {
    const char* wadPath = (*env)->GetStringUTFChars(env, jWadPath, nullptr);
    DataWin* dataWin = DataWin_parse(
        wadPath,
        (DataWinParserOptions) {
            .parseGen8 = true,
            .parseStrg = true,
        }
    );
    (*env)->ReleaseStringUTFChars(env, jWadPath, wadPath);
    return (jlong) (uintptr_t) dataWin;
}

static DataWin* requireDataWin(JNIEnv* env, jlong handle) {
    DataWin* dataWin = (DataWin*) (uintptr_t) handle;
    if (dataWin == nullptr) {
        jclass exClass = (*env)->FindClass(env, "java/lang/IllegalStateException");
        if (exClass != nullptr) {
            (*env)->ThrowNew(env, exClass, "DataWin handle is null (use-after-free or never parsed)");
        }
    }
    return dataWin;
}

JNIEXPORT void JNICALL JNI_FN(dataWinFree)(JNIEnv* env, MAYBE_UNUSED jclass cls, jlong handle) {
    DataWin* dataWin = requireDataWin(env, handle);
    if (dataWin == nullptr) return;
    DataWin_free(dataWin);
}

JNIEXPORT jstring JNICALL JNI_FN(dataWinName)(JNIEnv* env, MAYBE_UNUSED jclass cls, jlong handle) {
    DataWin* dataWin = requireDataWin(env, handle);
    if (dataWin == nullptr) return nullptr;
    const char* name = dataWin->gen8.name;
    return (name != nullptr && name[0] != '\0') ? (*env)->NewStringUTF(env, name) : nullptr;
}

JNIEXPORT jstring JNICALL JNI_FN(dataWinDisplayName)(JNIEnv* env, MAYBE_UNUSED jclass cls, jlong handle) {
    DataWin* dataWin = requireDataWin(env, handle);
    if (dataWin == nullptr) return nullptr;
    const char* name = dataWin->gen8.displayName;
    return (name != nullptr && name[0] != '\0') ? (*env)->NewStringUTF(env, name) : nullptr;
}

JNIEXPORT jint JNICALL JNI_FN(dataWinWadVersion)(JNIEnv* env, MAYBE_UNUSED jclass cls, jlong handle) {
    DataWin* dataWin = requireDataWin(env, handle);
    if (dataWin == nullptr) return 0;
    return (jint) dataWin->gen8.wadVersion;
}

JNIEXPORT jstring JNICALL JNI_FN(dataWinGmsVersion)(JNIEnv* env, MAYBE_UNUSED jclass cls, jlong handle) {
    DataWin* dataWin = requireDataWin(env, handle);
    if (dataWin == nullptr) return nullptr;
    char buf[64];
    snprintf(buf, sizeof(buf), "%u.%u.%u.%u", dataWin->gen8.major, dataWin->gen8.minor, dataWin->gen8.release, dataWin->gen8.build);
    return (*env)->NewStringUTF(env, buf);
}

JNIEXPORT jstring JNICALL JNI_FN(dataWinDetectedGmsVersion)(JNIEnv* env, MAYBE_UNUSED jclass cls, jlong handle) {
    DataWin* dataWin = requireDataWin(env, handle);
    if (dataWin == nullptr) return nullptr;
    char buf[64];
    snprintf(buf, sizeof(buf), "%u.%u.%u.%u", dataWin->detectedFormat.major, dataWin->detectedFormat.minor, dataWin->detectedFormat.release, dataWin->detectedFormat.build);
    return (*env)->NewStringUTF(env, buf);
}

// Extracts the Runner arguments from a string, returning the values on stb_ds array
// The "Runner arguments" is used for the "--game-args" and for the game_change GML function
// Returns the modified array
// (From desktop/main.c)
static char** extractRunnerArguments(char* rawArguments) {
    char** array = nullptr;
    if (rawArguments == nullptr) return array;

    const char* p = rawArguments;
    while (*p != '\0') {
        while (*p == ' ' || *p == '\t' || *p == '\r' || *p == '\n') p++;
        if (*p == '\0') break;

        char quote = 0;
        if (*p == '"' || *p == '\'') {
            quote = *p++;
        }

        const char* start = p;
        while (*p != '\0') {
            if (quote != 0) {
                if (*p == quote) break;
            } else if (*p == ' ' || *p == '\t' || *p == '\r' || *p == '\n') {
                break;
            }
            p++;
        }

        size_t len = (size_t) (p - start);
        char* token = safeMalloc(len + 1);
        memcpy(token, start, len);
        token[len] = '\0';
        arrput(array, token);

        if (quote != 0 && *p == quote) p++;
    }
    return array;
}

// Builds the VM/runner/renderer/audio from a data.win on disk and fires the first room, leaving the result in gRunner
static bool startRunnerFromPath(const char* dataWinPath, const char* savesPath, char** gameArgs, jint jOsType) {
    requireNotNull(dataWinPath);
    requireNotNull(savesPath);
    requireNotNull(gameArgs);

    if (gRunner != nullptr) {
        LOGW("startRunnerFromPath called while a runner is already alive; ignoring");
        return false;
    }

    if (mkdir(savesPath, 0777) != 0 && errno != EEXIST) {
        LOGW("Could not create saves dir %s: %s", savesPath, strerror(errno));
    }

    DataWin* dataWin = DataWin_parse(
        dataWinPath,
        (DataWinParserOptions) {
            .parseGen8 = true,
            .parseOptn = true,
            .parseLang = true,
            .parseExtn = true,
            .parseSond = true,
            .parseAgrp = true,
            .parseSprt = true,
            .parseBgnd = true,
            .parsePath = true,
            .parseScpt = true,
            .parseGlob = true,
            .parseShdr = true,
            .parseFont = true,
            .parseTmln = true,
            .parseObjt = true,
            .parseRoom = true,
            .parseTpag = true,
            .parseCode = true,
            .parseVari = true,
            .parseFunc = true,
            .parseStrg = true,
            .parseTxtr = true,
            .parseAudo = true,
            .skipLoadingPreciseMasksForNonPreciseSprites = true,
            .loadType = DATAWINLOADTYPE_LOAD_IN_MEMORY_AHEAD_OF_TIME,
            .lazyLoadRooms = false,
            .eagerlyLoadedRooms = nullptr
        }
    );

    if (dataWin == nullptr) {
        char msg[512];
        snprintf(msg, sizeof(msg), "Failed to parse GameMaker data file at %s", dataWinPath);
        setLastError(msg);
        return false;
    }

    char* bundleDir = nullptr;
    const char* lastSlash = strrchr(dataWinPath, '/');
    if (lastSlash != nullptr) {
        size_t len = (size_t) (lastSlash - dataWinPath + 1);
        bundleDir = safeMalloc(len + 1);
        memcpy(bundleDir, dataWinPath, len);
        bundleDir[len] = '\0';
    } else {
        bundleDir = safeStrdup("./");
    }

    VMContext* vm = VM_create(dataWin);
    if (vm == nullptr) {
        free(bundleDir);
        DataWin_free(dataWin);
        setLastError("Failed to initialize the Butterscotch GML virtual machine.");
        return false;
    }

    Renderer* renderer = GLRenderer_create();
    gGraphicsInitialized = (renderer != nullptr);
    if (renderer == nullptr) {
        free(bundleDir);
        VM_free(vm);
        DataWin_free(dataWin);
        setLastError("Failed to create the OpenGL ES renderer.");
        return false;
    }
    ((GLRenderer*) renderer)->hostFramebuffer = gHostFramebuffer;

    OverlayFileSystem* overlayFs = OverlayFileSystem_create(bundleDir, savesPath);
    if (overlayFs == nullptr) {
        free(bundleDir);
        if (renderer->vtable != nullptr && renderer->vtable->destroy != nullptr) {
            renderer->vtable->destroy(renderer);
        }
        gGraphicsInitialized = false;
        VM_free(vm);
        DataWin_free(dataWin);
        setLastError("Failed to initialize the game overlay filesystem.");
        return false;
    }
    if (gRootGameDir != nullptr && !pathsReferToSameDir(bundleDir, gRootGameDir)) {
        // Chapter bundles (e.g. Deltarune chapterN_windows/) resolve local chapter files first
        // and fall back to the parent install root (e.g. shared mus/ or root assets) when absent locally.
        OverlayFileSystem_setFallbackBundlePath(overlayFs, gRootGameDir);
        Diag_record(DIAG_CAT_INIT, "Configured fallback bundle path: %s", gRootGameDir);
    }
    free(bundleDir);

    AudioSystem* audioSystem = (AudioSystem*) MaAudioSystem_create(dataWin);
    if (audioSystem == nullptr) {
        LOGW("MaAudioSystem_create returned NULL; falling back to silent audio");
        Diag_record(DIAG_CAT_AUDIO, "MaAudioSystem_create returned NULL; falling back to silent audio");
        audioSystem = (AudioSystem*) NoopAudioSystem_create();
    }

    Runner* runner = Runner_create(dataWin, vm, renderer, (FileSystem*) overlayFs, audioSystem);
    if (runner == nullptr) {
        if (audioSystem != nullptr && audioSystem->vtable != nullptr && audioSystem->vtable->destroy != nullptr) {
            audioSystem->vtable->destroy(audioSystem);
        }
        if (renderer->vtable != nullptr && renderer->vtable->destroy != nullptr) {
            renderer->vtable->destroy(renderer);
        }
        gGraphicsInitialized = false;
        OverlayFileSystem_destroy(overlayFs);
        VM_free(vm);
        DataWin_free(dataWin);
        setLastError("Failed to initialize the GameMaker runner.");
        return false;
    }
    runner->osType = jOsType;
    runner->setWindowTitle = setWindowTitle;
    runner->windowHasFocus = nullptr;
    runner->getWindowSize = androidGetWindowSize;
    if (gameArgs != nullptr) {
        Runner_setGameArgs(runner, gameArgs, (int32_t) arrlen(gameArgs));
    }

    gAudioInitialized = (audioSystem != nullptr && audioSystem->vtable != nullptr && audioSystem->vtable->isInitialized != nullptr)
        ? audioSystem->vtable->isInitialized(audioSystem)
        : false;
    if (!gAudioInitialized) {
        int32_t audioErr = (audioSystem != nullptr && audioSystem->vtable != nullptr && audioSystem->vtable->getInitError != nullptr)
            ? audioSystem->vtable->getInitError(audioSystem)
            : -1;
        Diag_record(DIAG_CAT_AUDIO, "Audio engine not ready after init (error=%d)", audioErr);
    } else {
        if (audioSystem->vtable->setHostVolume != nullptr) {
            audioSystem->vtable->setHostVolume(audioSystem, gHostAudioVolume);
        }
        if (audioSystem->vtable->setHostMuted != nullptr) {
            audioSystem->vtable->setHostMuted(audioSystem, gAudioMuted);
        }
    }

    const char* initialTitle = dataWin->gen8.displayName;
    if (initialTitle == nullptr || initialTitle[0] == '\0') initialTitle = dataWin->gen8.name;
    setWindowTitle(initialTitle);

    JNIEnv* env = getEnvNoAttach();
    if (env != nullptr && gNativeClass != nullptr && gOnGameSizeChangedMethod != nullptr) {
        (*env)->CallStaticVoidMethod(env, gNativeClass, gOnGameSizeChangedMethod, (jint) dataWin->gen8.defaultWindowWidth, (jint) dataWin->gen8.defaultWindowHeight);
    }

    Runner_initFirstRoom(runner);

    // Store the current data.win and save path so we can reuse it when game_change is called
    char* newDataWinPath = safeStrdup(dataWinPath);
    char* newSavesPath = safeStrdup(savesPath);

    // Free the current stored paths
    free(gCurrentDataWinPath);
    free(gSavesPath);

    // And set it the new one!
    gCurrentDataWinPath = newDataWinPath;
    gSavesPath = newSavesPath;
    gReportedOs = jOsType;

    gRunner = runner;
    LOGI("Runner started OK (osType=%d, audioOk=%d, vol=%.2f, muted=%d)", (int) jOsType, gAudioInitialized ? 1 : 0, gHostAudioVolume, gAudioMuted ? 1 : 0);
    return true;
}

// Tears down the runner/renderer/audio/VM/filesystem/data.win and clears gRunner
static void teardownRunner() {
    Runner* runner = gRunner;
    if (runner == nullptr) return;
    gRunner = nullptr;

    if (runner->audioSystem != nullptr && runner->audioSystem->vtable != nullptr && runner->audioSystem->vtable->destroy != nullptr) {
        runner->audioSystem->vtable->destroy(runner->audioSystem);
    }
    runner->audioSystem = nullptr;
    if (runner->renderer != nullptr && runner->renderer->vtable != nullptr && runner->renderer->vtable->destroy != nullptr) {
        runner->renderer->vtable->destroy(runner->renderer);
    }
    runner->renderer = nullptr;

    FileSystem* fs = runner->fileSystem;
    DataWin* dataWin = runner->dataWin;
    VMContext* vm = runner->vmContext;
    Runner_free(runner);
    if (fs != nullptr) {
        OverlayFileSystem_destroy((OverlayFileSystem*) fs);
    }
    if (vm != nullptr) {
        VM_free(vm);
    }
    if (dataWin != nullptr) {
        DataWin_free(dataWin);
    }
}

JNIEXPORT jboolean JNICALL JNI_FN(startRunner)(JNIEnv* env, MAYBE_UNUSED jclass cls, jstring jDataWinPath, jstring jSavesPath, jint jOsType, jint jHostFramebuffer) {
    if (gRunner != nullptr) {
        LOGW("startRunner called while a runner is already alive; ignoring");
        return JNI_FALSE;
    }
    gHostFramebuffer = (GLuint) jHostFramebuffer;
    Diag_clear();
    setLastError(nullptr);
    gGraphicsInitialized = false;
    gAudioInitialized = false;
    const char* dataWinPath = (*env)->GetStringUTFChars(env, jDataWinPath, nullptr);
    const char* savesPath   = (*env)->GetStringUTFChars(env, jSavesPath,   nullptr);
    char** gameArgs = nullptr;
    arrput(gameArgs, safeStrdup("butterscotch")); // Synthetic argv[0]

    // Resolve gRootGameDir BEFORE starting the runner so OverlayFileSystem can use it as fallback during initial room setup.
    free(gRootGameDir);
    char* directDir = parentDirectoryOf(dataWinPath);
    const char* baseName = strrchr(directDir, '/');
    baseName = baseName ? (baseName + 1) : directDir;
    if (strncasecmp(baseName, "chapter", 7) == 0 || (strncasecmp(baseName, "ch", 2) == 0 && baseName[2] >= '0' && baseName[2] <= '9')) {
        gRootGameDir = parentDirectoryOf(directDir);
        free(directDir);
    } else {
        gRootGameDir = directDir;
    }

    bool ok = startRunnerFromPath(dataWinPath, savesPath, gameArgs, jOsType);
    gWidescreenHackAspectRatio = 0.0f; // Reset the widescreen hack aspect ratio
    gFreeCamPanX = 0.0f; // Reset the free camera back to identity
    gFreeCamPanY = 0.0f;
    gFreeCamZoom = 1.0f;

    repeat(arrlen(gameArgs), i) free(gameArgs[i]);
    arrfree(gameArgs);
    (*env)->ReleaseStringUTFChars(env, jDataWinPath, dataWinPath);
    (*env)->ReleaseStringUTFChars(env, jSavesPath,   savesPath);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlong JNICALL JNI_FN(getRunningDataWinHandle)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls) {
    if (gRunner == nullptr)
        return -1;

    return (jlong) gRunner->dataWin;
}

JNIEXPORT jlong JNICALL JNI_FN(getRunnerFrameCount)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls) {
    if (gRunner == nullptr)
        return -1;

    return gRunner->frameCount;
}


JNIEXPORT jboolean JNICALL JNI_FN(isProfilerEnabled)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls) {
    if (gRunner == nullptr)
        return false;

    return gRunner->vmContext->profiler != nullptr;
}

JNIEXPORT void JNICALL JNI_FN(setProfilerEnabled)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls, jboolean enabled) {
    if (gRunner == nullptr)
        return;

    if (enabled) {
        gProfilerStartedAtFrame = gRunner->frameCount;
    }

    Profiler_setEnabled(&gRunner->vmContext->profiler, enabled);
}

JNIEXPORT jlong JNICALL JNI_FN(getProfilerStartedAtFrame)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls) {
    if (gRunner == nullptr)
        return -1;

    return gProfilerStartedAtFrame;
}

JNIEXPORT jlong JNICALL JNI_FN(getProfilerEntriesCount)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls) {
    if (gRunner == nullptr)
        return 0;

    if (gRunner->vmContext->profiler == nullptr)
        return 0;

    return shlen(gRunner->vmContext->profiler->entries);
}

JNIEXPORT jstring JNICALL JNI_FN(getProfilerEntryKey)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls, jlong index) {
    if (gRunner == nullptr)
        return 0;

    if (gRunner->vmContext->profiler == nullptr)
        return 0;

    return (*env)->NewStringUTF(env, gRunner->vmContext->profiler->entries[index].key);
}

JNIEXPORT jlong JNICALL JNI_FN(getProfilerEntryNanos)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls, jlong index) {
    if (gRunner == nullptr)
        return 0;

    if (gRunner->vmContext->profiler == nullptr)
        return 0;

    return gRunner->vmContext->profiler->entries[index].value.nanos;
}

JNIEXPORT jlong JNICALL JNI_FN(getProfilerEntryOps)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls, jlong index) {
    if (gRunner == nullptr)
        return 0;

    if (gRunner->vmContext->profiler == nullptr)
        return 0;

    return gRunner->vmContext->profiler->entries[index].value.ops;
}

JNIEXPORT void JNICALL JNI_FN(beginFrame)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls) {
    Runner* runner = gRunner;
    if (runner == nullptr) return;
    RunnerKeyboard_beginFrame(runner->keyboard);

    RunnerGamepadState* gamepads = runner->gamepads;
    if (gamepads != nullptr) {
        for (int i = 0; i < MAX_GAMEPADS; i++) {
            GamepadSlot* slot = &gamepads->slots[i];
            slot->connectedPrev = slot->connected;
            memset(slot->buttonPressed, 0, sizeof(slot->buttonPressed));
            memset(slot->buttonReleased, 0, sizeof(slot->buttonReleased));
        }
    }

    RunnerMouse_beginFrame(runner->mouse);
}

JNIEXPORT void JNICALL JNI_FN(onKeyDown)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls, jint keyCode) {
    Runner* runner = gRunner;
    if (runner == nullptr) return;
    if (keyCode < 0 || keyCode >= GML_KEY_COUNT) return;
    RunnerKeyboard_onKeyDown(runner->keyboard, keyCode);
}

JNIEXPORT void JNICALL JNI_FN(onKeyUp)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls, jint keyCode) {
    Runner* runner = gRunner;
    if (runner == nullptr) return;
    if (keyCode < 0 || keyCode >= GML_KEY_COUNT) return;
    RunnerKeyboard_onKeyUp(runner->keyboard, keyCode);
}

JNIEXPORT void JNICALL JNI_FN(onCharacter)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls, jint codePoint) {
    Runner* runner = gRunner;
    if (runner == nullptr) return;
    if (codePoint <= 0) return;
    RunnerKeyboard_onCharacter(runner->keyboard, (unsigned int) codePoint);
}

// ===[ Gamepad input ]===

static GamepadSlot* androidGamepadSlot(int device) {
    Runner* runner = gRunner;
    if (runner == nullptr || runner->gamepads == nullptr) return nullptr;
    if (device < 0 || device >= MAX_GAMEPADS) return nullptr;
    return &runner->gamepads->slots[device];
}

static void androidGamepadEnsureConnected(GamepadSlot* slot, const char* name) {
    if (gRunner == nullptr || gRunner->gamepads == nullptr) return;
    if (!slot->connected) {
        slot->connected = true;
        gRunner->gamepads->connectedCount++;
    }
    if (name != nullptr && name[0] != '\0') {
        snprintf(slot->description, sizeof(slot->description), "%s", name);
    } else if (slot->description[0] == '\0') {
        snprintf(slot->description, sizeof(slot->description), "Gamepad");
    }
}

JNIEXPORT void JNICALL JNI_FN(gamepadConnected)(JNIEnv* env, MAYBE_UNUSED jclass cls, jint device, jstring jName) {
    GamepadSlot* slot = androidGamepadSlot(device);
    if (slot == nullptr) return;
    const char* name = (jName != nullptr) ? (*env)->GetStringUTFChars(env, jName, nullptr) : nullptr;
    androidGamepadEnsureConnected(slot, name);
    if (name != nullptr) (*env)->ReleaseStringUTFChars(env, jName, name);
}

JNIEXPORT void JNICALL JNI_FN(gamepadDisconnected)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls, jint device) {
    GamepadSlot* slot = androidGamepadSlot(device);
    if (slot == nullptr) return;
    if (slot->connected && gRunner->gamepads->connectedCount > 0) {
        gRunner->gamepads->connectedCount--;
    }
    slot->connected = false;
    slot->description[0] = '\0';
    slot->guid[0] = '\0';
    memset(slot->buttonDown, 0, sizeof(slot->buttonDown));
    memset(slot->buttonDownPrev, 0, sizeof(slot->buttonDownPrev));
    memset(slot->buttonPressed, 0, sizeof(slot->buttonPressed));
    memset(slot->buttonReleased, 0, sizeof(slot->buttonReleased));
    memset(slot->buttonValue, 0, sizeof(slot->buttonValue));
    memset(slot->axisValue, 0, sizeof(slot->axisValue));
}

JNIEXPORT void JNICALL JNI_FN(gamepadButton)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls, jint device, jint button, jboolean down) {
    GamepadSlot* slot = androidGamepadSlot(device);
    if (slot == nullptr) return;
    if (button < 0 || button >= GP_BUTTON_COUNT) return;
    androidGamepadEnsureConnected(slot, nullptr);
    bool isDown = (down == JNI_TRUE);
    bool wasDown = slot->buttonDown[button];
    // Edge detection mirrors the keyboard path: pressed/released are one-frame flags cleared by beginFrame, so we only raise them on an actual transition.
    if (isDown && !wasDown) slot->buttonPressed[button] = true;
    if (!isDown && wasDown) slot->buttonReleased[button] = true;
    slot->buttonDown[button] = isDown;
    slot->buttonValue[button] = isDown ? 1.0f : 0.0f;
}

JNIEXPORT void JNICALL JNI_FN(gamepadAxis)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls, jint device, jint axis, jfloat value) {
    GamepadSlot* slot = androidGamepadSlot(device);
    if (slot == nullptr) return;
    if (axis < 0 || axis >= GP_AXIS_COUNT) return;
    androidGamepadEnsureConnected(slot, nullptr);
    // Store the raw value (clamped to the normalized range); RunnerGamepad_axisValue applies the deadzone on read, matching every other backend.
    if (value < -1.0f) value = -1.0f;
    if (value > 1.0f) value = 1.0f;
    slot->axisValue[axis] = value;
}

#define BUTTERSCOTCH_DROID_CONTINUE 0
#define BUTTERSCOTCH_DROID_SHOULD_EXIT 1
#define BUTTERSCOTCH_DROID_CONTINUE_NO_SWAP 2

static bool performGameChange(const char* workingDirectory, char* launchParameters) {
    char** newArguments = extractRunnerArguments(launchParameters);

    // Find the data.win named by the "-game <file>" entry inside the launch parameters
    char* dataWinFilename = nullptr;
    size_t argCount = arrlen(newArguments);
    repeat(argCount, i) {
        if (strcmp(newArguments[i], "-game") == 0 && argCount - 1 > i) {
            dataWinFilename = newArguments[i + 1];
            break;
        }
    }

    if (dataWinFilename == nullptr) {
        char msg[512];
        snprintf(msg, sizeof(msg), "game_change launch parameters '%s' missing '-game <file>'", launchParameters);
        setLastError(msg);
        repeat(arrlen(newArguments), i) {
            free(newArguments[i]);
        }
        arrfree(newArguments);
        return false;
    }

    // Get the parent directory of the currently running chapter/launcher data.win
    char* parentDir = parentDirectoryOf(gCurrentDataWinPath);

    // Normalize workingDirectory and dataWinFilename (replace backslashes, trim leading/trailing slashes)
    char* relDir = safeStrdup(workingDirectory ? workingDirectory : "");
    for (size_t i = 0; relDir[i] != '\0'; i++) {
        if (relDir[i] == '\\') relDir[i] = '/';
    }
    char* relDirStart = relDir;
    while (*relDirStart == '/') relDirStart++;
    size_t relLen = strlen(relDirStart);
    while (relLen > 0 && relDirStart[relLen - 1] == '/') relDirStart[--relLen] = '\0';

    char* cleanDataFile = safeStrdup(dataWinFilename);
    for (size_t i = 0; cleanDataFile[i] != '\0'; i++) {
        if (cleanDataFile[i] == '\\') cleanDataFile[i] = '/';
    }
    char* dataStart = cleanDataFile;
    while (*dataStart == '/') dataStart++;

    size_t relCombinedLen = strlen(relDirStart) + 1 + strlen(dataStart) + 1;
    char* relCombined = safeMalloc(relCombinedLen);
    if (relDirStart[0] != '\0') {
        snprintf(relCombined, relCombinedLen, "%s/%s", relDirStart, dataStart);
    } else {
        snprintf(relCombined, relCombinedLen, "%s", dataStart);
    }

    if (hasParentTraversalSegment(relDirStart) || hasParentTraversalSegment(dataStart)) {
        char msg[512];
        snprintf(msg, sizeof(msg), "Blocked chapter transition outside game directory: '%s'", relCombined);
        Diag_record(DIAG_CAT_TRANSITION, "%s", msg);
        setLastError(msg);
        free(relCombined);
        free(cleanDataFile);
        free(relDir);
        free(parentDir);
        repeat(arrlen(newArguments), i) free(newArguments[i]);
        arrfree(newArguments);
        return false;
    }

    // Try resolving chapter data.win against:
    //  1) current chapter/launcher dir + workingDirectory + dataFile
    //  2) original root install dir + workingDirectory + dataFile (crucial for Ch1->Ch2->Ch3->Ch4->Ch5+ switches)
    //  3) original root install dir + dataFile directly (returning to chapter select)
    char* newPath = findPathCaseInsensitive(parentDir, relCombined);
    if (newPath == nullptr && gRootGameDir != nullptr) {
        newPath = findPathCaseInsensitive(gRootGameDir, relCombined);
    }
    if (newPath == nullptr && gRootGameDir != nullptr && strcmp(relCombined, dataStart) != 0) {
        newPath = findPathCaseInsensitive(gRootGameDir, dataStart);
    }
    if (newPath == nullptr) {
        const char* base = (gRootGameDir != nullptr) ? gRootGameDir : parentDir;
        size_t fallbackLen = strlen(base) + 1 + strlen(relCombined) + 1;
        newPath = safeMalloc(fallbackLen);
        snprintf(newPath, fallbackLen, "%s/%s", base, relCombined);
    }
    LOGI("performGameChange: '%s' + '%s' -> '%s' (root='%s')",
         workingDirectory ? workingDirectory : "",
         dataWinFilename,
         newPath,
         gRootGameDir ? gRootGameDir : "");
    Diag_record(DIAG_CAT_TRANSITION, "game_change: '%s' -> '%s'", dataWinFilename, newPath);

    free(relCombined);
    free(cleanDataFile);
    free(relDir);
    free(parentDir);

    struct stat st;
    if (stat(newPath, &st) != 0) {
        char msg[512];
        snprintf(msg, sizeof(msg), "Chapter data file not found: %s (check chapter folder staging)", newPath);
        Diag_record(DIAG_CAT_TRANSITION, "%s", msg);
        setLastError(msg);
        free(newPath);
        repeat(arrlen(newArguments), i) free(newArguments[i]);
        arrfree(newArguments);
        return false;
    }

    // Rebuild the gameArgs
    char** gameArgs = nullptr;
    arrput(gameArgs, safeStrdup("butterscotch")); // Synthetic argv[0]
    repeat(arrlen(newArguments), i) {
        arrput(gameArgs, safeStrdup(newArguments[i]));
    }

    teardownRunner();
    bool ok = startRunnerFromPath(newPath, gSavesPath, gameArgs, gReportedOs);

    free(newPath);
    repeat(arrlen(gameArgs), i) free(gameArgs[i]);
    arrfree(gameArgs);
    repeat(arrlen(newArguments), i) {
        free(newArguments[i]);
    }
    arrfree(newArguments);
    return ok;
}

JNIEXPORT jint JNICALL JNI_FN(stepAndDraw)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls, jint winW, jint winH, jfloat deltaTime) {
    Runner* runner = gRunner;

    if (runner == nullptr)
        return BUTTERSCOTCH_DROID_SHOULD_EXIT;

    runner->deltaTime = deltaTime * 1000000;

    if (runner->shouldExit)
        return BUTTERSCOTCH_DROID_SHOULD_EXIT;

    if (runner->pendingWorkingDirectory != nullptr && runner->pendingLaunchParameters != nullptr) {
        // Snapshot the pending game_change request, then rebuild the runner from the new game
        char* nextWorkingDirectory = runner->pendingWorkingDirectory;
        char* nextLaunchParameters = runner->pendingLaunchParameters;
        runner->pendingWorkingDirectory = nullptr;
        runner->pendingLaunchParameters = nullptr;

        bool ok = performGameChange(nextWorkingDirectory, nextLaunchParameters);
        free(nextWorkingDirectory);
        free(nextLaunchParameters);
        return ok ? BUTTERSCOTCH_DROID_CONTINUE : BUTTERSCOTCH_DROID_SHOULD_EXIT;
    }

    Runner_step(runner);

    // Apply the visual-only free camera. Identity (0,0,1) when the UI hasn't enabled photo mode, so this is a no-op in the common case.
    runner->freeCamPanX = gFreeCamPanX;
    runner->freeCamPanY = gFreeCamPanY;
    runner->freeCamZoom = (gFreeCamZoom > 0.0f) ? gFreeCamZoom : 1.0f;

    // Update audio system (gain fading, cleanup ended sounds)
    if (0.0f > deltaTime) deltaTime = 0.0f;
    if (deltaTime > 0.1f) deltaTime = 0.1f; // cap delta to avoid huge fades on lag spikes
    runner->audioSystem->vtable->update(runner->audioSystem, deltaTime);

    // winW/winH is the EGL surface size the host gives us; the desktop instead queries it via
    // platformGetWindowSize. Cache it so the getWindowSize hook can read it.
    if (winW < 1) winW = 1;
    if (winH < 1) winH = 1;
    int32_t fbWidth = winW;
    int32_t fbHeight = winH;
    gWindowW = fbWidth;
    gWindowH = fbHeight;

    Gen8* gen8 = &runner->dataWin->gen8;

    if (!runner->appSurfaceEnabled) {
        runner->applicationWidth = fbWidth;
        runner->applicationHeight = fbHeight;
        runner->usingAppSurface = false;
    } else {
        if (runner->applicationWidth <= 0 || runner->applicationHeight <= 0) {
            runner->applicationWidth = (int32_t) gen8->defaultWindowWidth;
            runner->applicationHeight = (int32_t) gen8->defaultWindowHeight;
        }
        runner->usingAppSurface = true;
    }

    int32_t gameW = runner->applicationWidth;
    int32_t gameH = runner->applicationHeight;

    runner->widescreenExtraWidth = 0;
    runner->widescreenExtraHeight = 0;
    if (gWidescreenHackAspectRatio && runner->usingAppSurface && gameW > 0 && gameH > 0) {
        float nativeAspect = (float) gameW / (float) gameH;
        if (gWidescreenHackAspectRatio > nativeAspect) {
            int32_t targetW = (int32_t) ((float) gameH * gWidescreenHackAspectRatio + 0.5f);
            if (targetW > gameW) {
                runner->widescreenExtraWidth = targetW - gameW;
                gameW = targetW;
            }
        } else if (gWidescreenHackAspectRatio < nativeAspect) {
            int32_t targetH = (int32_t) ((float) gameW / gWidescreenHackAspectRatio + 0.5f);
            if (targetH > gameH) {
                runner->widescreenExtraHeight = targetH - gameH;
                gameH = targetH;
            }
        }
    }

    glBindFramebuffer(GL_FRAMEBUFFER, gHostFramebuffer);
    glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
    glClear(GL_COLOR_BUFFER_BIT);

    Runner_drawPre(runner, winW, winH);

    // gameW/gameH include the widescreen expansion at this point, so the mouse mapping maps across the expanded view instead of the original room size
    Runner_beginFrame(runner, gameW, gameH, winW, winH, winW, winH);

    Runner_updateMousePosition(runner, winW, winH, gNormalizedCursorX * winW, gNormalizedCursorY * winH);

    Runner_drawViews(runner, gameW, gameH, false);
    runner->renderer->vtable->endFrameInit(runner->renderer);
    Runner_drawPost(runner, winW, winH);
    runner->renderer->vtable->endFrameEnd(runner->renderer);
    Runner_drawGUI(runner, winW, winH, gameW, gameH);

    // Only present this frame when there isn't a room change queued, to match the original runner
    bool shouldSwap = (runner->pendingRoom == -1);
    Runner_handlePendingRoomChange(runner);

    return shouldSwap ? BUTTERSCOTCH_DROID_CONTINUE : BUTTERSCOTCH_DROID_CONTINUE_NO_SWAP;
}

// Suspend the audio backend during Android lifecycle pause without altering user mute preference.
JNIEXPORT void JNICALL JNI_FN(suspendAudio)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls) {
    if (gRunner == nullptr || gRunner->audioSystem == nullptr || gRunner->audioSystem->vtable == nullptr)
        return;

    if (gRunner->audioSystem->vtable->suspend != nullptr) {
        gRunner->audioSystem->vtable->suspend(gRunner->audioSystem);
    }
}

// Resume the audio backend after Android lifecycle resume without clobbering user mute state.
JNIEXPORT void JNICALL JNI_FN(resumeAudio)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls) {
    if (gRunner == nullptr || gRunner->audioSystem == nullptr || gRunner->audioSystem->vtable == nullptr)
        return;

    if (gRunner->audioSystem->vtable->resume != nullptr) {
        gRunner->audioSystem->vtable->resume(gRunner->audioSystem);
    }
}

// Set explicit user mute state independently of lifecycle pause/resume.
JNIEXPORT void JNICALL JNI_FN(setAudioMuted)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls, jboolean muted) {
    gAudioMuted = (muted == JNI_TRUE);
    if (gRunner == nullptr || gRunner->audioSystem == nullptr || gRunner->audioSystem->vtable == nullptr)
        return;

    if (gRunner->audioSystem->vtable->setHostMuted != nullptr) {
        gRunner->audioSystem->vtable->setHostMuted(gRunner->audioSystem, gAudioMuted);
    }
}

// Set per-game host volume in normalized linear scale [0.0f, 1.0f], persisted across game_change.
JNIEXPORT void JNICALL JNI_FN(setAudioVolume)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls, jfloat volume) {
    float clamped = volume;
    if (clamped < 0.0f) clamped = 0.0f;
    if (clamped > 1.0f) clamped = 1.0f;
    gHostAudioVolume = clamped;
    if (gRunner == nullptr || gRunner->audioSystem == nullptr || gRunner->audioSystem->vtable == nullptr)
        return;

    if (gRunner->audioSystem->vtable->setHostVolume != nullptr) {
        gRunner->audioSystem->vtable->setHostVolume(gRunner->audioSystem, gHostAudioVolume);
    }
}

JNIEXPORT void JNICALL JNI_FN(stopRunner)(MAYBE_UNUSED JNIEnv* env, MAYBE_UNUSED jclass cls) {
    if (gRunner == nullptr)
        return;

    LOGI("Stopping runner");

    teardownRunner();
    gGraphicsInitialized = false;
    gAudioInitialized = false;
    gAudioMuted = false;
    gHostAudioVolume = 1.0f;

    free(gRootGameDir);
    gRootGameDir = nullptr;
    free(gCurrentDataWinPath);
    gCurrentDataWinPath = nullptr;
    free(gSavesPath);
    gSavesPath = nullptr;
}