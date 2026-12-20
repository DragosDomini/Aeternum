#pragma once

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

typedef enum {
    DIAG_CAT_INFO = 0,
    DIAG_CAT_INIT,
    DIAG_CAT_RESOURCE,
    DIAG_CAT_MISSING_BUILTIN,
    DIAG_CAT_INVALID_CALL,
    DIAG_CAT_AUDIO,
    DIAG_CAT_GRAPHICS,
    DIAG_CAT_TRANSITION,
    DIAG_CAT_FATAL
} DiagCategory;

// Records a categorized diagnostic message into the thread-safe ring buffer and platform log.
void Diag_record(DiagCategory category, const char* fmt, ...);

// Records a fatal error message into gFatalError (also logs as DIAG_CAT_FATAL).
void Diag_setFatal(const char* fmt, ...);

// Clears the fatal error and diagnostic log ring buffer (e.g., on clean runner start/stop).
void Diag_clear(void);

// Returns the last fatal/launch error message (nullptr if none).
const char* Diag_getFatal(void);

// Copies up to maxLen-1 bytes of recent diagnostic lines (newline-separated) into outBuf.
// Returns the number of bytes written (excluding NUL).
size_t Diag_copyLogs(char* outBuf, size_t maxLen);

// Logs an immediate pre-abort requirement failure directly to platform logcat/stderr.
void Diag_logPreAbort(const char* file, int line, const char* fmt, ...);
