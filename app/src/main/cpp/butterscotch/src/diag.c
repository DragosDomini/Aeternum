#include "diag.h"

#include <stdarg.h>
#include <stdio.h>
#include <string.h>

#ifdef __ANDROID__
#include <android/log.h>
#define DIAG_LOGI(...) __android_log_print(ANDROID_LOG_INFO, "ButterscotchDiag", __VA_ARGS__)
#define DIAG_LOGW(...) __android_log_print(ANDROID_LOG_WARN, "ButterscotchDiag", __VA_ARGS__)
#define DIAG_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "ButterscotchDiag", __VA_ARGS__)
#define DIAG_LOGF(...) __android_log_print(ANDROID_LOG_FATAL, "ButterscotchDiag", __VA_ARGS__)
#else
#define DIAG_LOGI(...) do { fprintf(stderr, __VA_ARGS__); fputc('\n', stderr); } while (0)
#define DIAG_LOGW(...) do { fprintf(stderr, __VA_ARGS__); fputc('\n', stderr); } while (0)
#define DIAG_LOGE(...) do { fprintf(stderr, __VA_ARGS__); fputc('\n', stderr); } while (0)
#define DIAG_LOGF(...) do { fprintf(stderr, __VA_ARGS__); fputc('\n', stderr); } while (0)
#endif

#if !defined(_WIN32) && !defined(PLATFORM_PS2) && !defined(PLATFORM_PS3)
#include <pthread.h>
static pthread_mutex_t gDiagMutex = PTHREAD_MUTEX_INITIALIZER;
#define DIAG_LOCK() pthread_mutex_lock(&gDiagMutex)
#define DIAG_UNLOCK() pthread_mutex_unlock(&gDiagMutex)
#else
#define DIAG_LOCK() ((void) 0)
#define DIAG_UNLOCK() ((void) 0)
#endif

#define DIAG_MAX_ENTRIES 48
#define DIAG_LINE_LEN 240

static char gDiagLines[DIAG_MAX_ENTRIES][DIAG_LINE_LEN];
static size_t gDiagWriteIdx = 0;
static size_t gDiagCount = 0;
static char gFatalError[512] = "";

static const char* categoryTag(DiagCategory category) {
    switch (category) {
        case DIAG_CAT_INIT: return "INIT";
        case DIAG_CAT_RESOURCE: return "RESOURCE";
        case DIAG_CAT_MISSING_BUILTIN: return "MISSING_BUILTIN";
        case DIAG_CAT_INVALID_CALL: return "INVALID_CALL";
        case DIAG_CAT_AUDIO: return "AUDIO";
        case DIAG_CAT_GRAPHICS: return "GRAPHICS";
        case DIAG_CAT_TRANSITION: return "TRANSITION";
        case DIAG_CAT_FATAL: return "FATAL";
        case DIAG_CAT_INFO:
        default: return "INFO";
    }
}

static void pushLineLocked(const char* line) {
    snprintf(gDiagLines[gDiagWriteIdx], DIAG_LINE_LEN, "%s", line);
    gDiagWriteIdx = (gDiagWriteIdx + 1) % DIAG_MAX_ENTRIES;
    if (gDiagCount < DIAG_MAX_ENTRIES) {
        gDiagCount++;
    }
}

void Diag_record(DiagCategory category, const char* fmt, ...) {
    if (fmt == NULL) return;
    char body[200];
    va_list args;
    va_start(args, fmt);
    vsnprintf(body, sizeof(body), fmt, args);
    va_end(args);

    char formatted[DIAG_LINE_LEN];
    snprintf(formatted, sizeof(formatted), "[%s] %s", categoryTag(category), body);

    DIAG_LOCK();
    pushLineLocked(formatted);
    DIAG_UNLOCK();

    if (category == DIAG_CAT_FATAL || category == DIAG_CAT_GRAPHICS || category == DIAG_CAT_INIT || category == DIAG_CAT_TRANSITION) {
        DIAG_LOGE("%s", formatted);
    } else if (category == DIAG_CAT_AUDIO || category == DIAG_CAT_MISSING_BUILTIN || category == DIAG_CAT_INVALID_CALL || category == DIAG_CAT_RESOURCE) {
        DIAG_LOGW("%s", formatted);
    } else {
        DIAG_LOGI("%s", formatted);
    }
}

void Diag_setFatal(const char* fmt, ...) {
    DIAG_LOCK();
    if (fmt == NULL) {
        gFatalError[0] = '\0';
        DIAG_UNLOCK();
        return;
    }

    va_list args;
    va_start(args, fmt);
    vsnprintf(gFatalError, sizeof(gFatalError), fmt, args);
    va_end(args);

    char formatted[DIAG_LINE_LEN];
    snprintf(formatted, sizeof(formatted), "[FATAL] %s", gFatalError);
    pushLineLocked(formatted);
    DIAG_UNLOCK();

    DIAG_LOGE("[FATAL] %s", gFatalError);
}

void Diag_clear(void) {
    DIAG_LOCK();
    gFatalError[0] = '\0';
    gDiagWriteIdx = 0;
    gDiagCount = 0;
    DIAG_UNLOCK();
}

const char* Diag_getFatal(void) {
    return (gFatalError[0] != '\0') ? gFatalError : NULL;
}

size_t Diag_copyLogs(char* outBuf, size_t maxLen) {
    if (outBuf == NULL || maxLen == 0) return 0;
    outBuf[0] = '\0';

    DIAG_LOCK();
    size_t written = 0;
    size_t startIdx = (gDiagCount < DIAG_MAX_ENTRIES) ? 0 : gDiagWriteIdx;
    for (size_t i = 0; i < gDiagCount; i++) {
        size_t slot = (startIdx + i) % DIAG_MAX_ENTRIES;
        const char* line = gDiagLines[slot];
        size_t lineLen = strlen(line);
        size_t need = lineLen + (i + 1 < gDiagCount ? 1 : 0);
        if (written + need >= maxLen) break;
        memcpy(outBuf + written, line, lineLen);
        written += lineLen;
        if (i + 1 < gDiagCount) {
            outBuf[written++] = '\n';
        }
    }
    outBuf[written] = '\0';
    DIAG_UNLOCK();
    return written;
}

void Diag_logPreAbort(const char* file, int line, const char* fmt, ...) {
    char body[256];
    va_list args;
    va_start(args, fmt);
    vsnprintf(body, sizeof(body), fmt, args);
    va_end(args);

#ifdef __ANDROID__
    __android_log_print(ANDROID_LOG_FATAL, "ButterscotchDiag", "%s:%d: %s", file ? file : "?", line, body);
#else
    fprintf(stderr, "FATAL %s:%d: %s\n", file ? file : "?", line, body);
#endif
}
