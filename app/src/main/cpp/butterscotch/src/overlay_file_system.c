#include "overlay_file_system.h"
#include "utils.h"
#include "stb_ds.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <errno.h>
#include <strings.h>
#include <ctype.h>

#ifdef _WIN32
#include <direct.h>
#include <windows.h>
#define overlayMkdir(path) _mkdir(path)
#define overlayRmdir(path) _rmdir(path)
#else
#include <unistd.h>
#include <dirent.h>
#define overlayMkdir(path) mkdir((path), 0777)
#define overlayRmdir(path) rmdir(path)
#endif

// ===[ Helpers ]===

// Replaces all backslashes (\) with forward slashes (/) in a path string. (dealing with windows paths)
static inline char* normalizePath(const char* path) {
    if (path == nullptr) return nullptr;
    size_t len = strlen(path);
    char* normalized = safeMalloc(len + 1);
    size_t out = 0;
    for (size_t i = 0; i < len; i++) {
        char c = (path[i] == '\\') ? '/' : path[i];
        // Collapse consecutive slashes except nothing special needed on POSIX
        if (c == '/' && out > 0 && normalized[out - 1] == '/') {
            continue;
        }
        normalized[out++] = c;
    }
    normalized[out] = '\0';
    // Strip leading "./" when present
    if (out >= 2 && normalized[0] == '.' && normalized[1] == '/') {
        memmove(normalized, normalized + 2, out - 1);
    }
    return normalized;
}

static bool isAbsolute(const char* path) {
    return path != nullptr && path[0] == '/';
}

// Canonicalizes slashes and resolves '.' / '..' segments.
// For relative paths (isAbs == false), any '..' escaping above depth 0 fails and returns nullptr.
// For absolute paths (isAbs == true), climbs stop safely at '/' and returns a canonicalized path.
static char* canonicalizePath(const char* rawPath, bool* outIsAbs) {
    if (rawPath == nullptr) return nullptr;
    char* copy = normalizePath(rawPath);
    if (copy == nullptr) return nullptr;

    bool isAbs = isAbsolute(copy);
    if (outIsAbs != nullptr) *outIsAbs = isAbs;

    const char* segments[256];
    int segCount = 0;

    char* saveptr = nullptr;
    char* token = strtok_r(copy, "/", &saveptr);
    while (token != nullptr) {
        if (strcmp(token, ".") == 0 || token[0] == '\0') {
            token = strtok_r(nullptr, "/", &saveptr);
            continue;
        }
        if (strcmp(token, "..") == 0) {
            if (segCount == 0) {
                if (!isAbs) {
                    // Relative path tried to traverse above approved root directory.
                    free(copy);
                    return nullptr;
                }
            } else {
                segCount--;
            }
            token = strtok_r(nullptr, "/", &saveptr);
            continue;
        }
        if (segCount < 256) {
            segments[segCount++] = token;
        } else {
            free(copy);
            return nullptr;
        }
        token = strtok_r(nullptr, "/", &saveptr);
    }

    size_t totalLen = isAbs ? 1 : 0;
    for (int i = 0; i < segCount; i++) {
        totalLen += strlen(segments[i]) + (i > 0 ? 1 : 0);
    }
    if (totalLen == 0) totalLen = 1;

    char* out = safeMalloc(totalLen + 1);
    size_t pos = 0;
    if (isAbs) {
        out[pos++] = '/';
    }
    for (int i = 0; i < segCount; i++) {
        if (i > 0) out[pos++] = '/';
        size_t slen = strlen(segments[i]);
        memcpy(out + pos, segments[i], slen);
        pos += slen;
    }
    out[pos] = '\0';

    free(copy);
    return out;
}

// Joins basePath (assumed to end with '/') with a clean relative path.
static char* joinPath(const char* basePath, const char* cleanRelativePath) {
    if (basePath == nullptr || cleanRelativePath == nullptr) return nullptr;
    if (isAbsolute(cleanRelativePath)) {
        return safeStrdup(cleanRelativePath);
    }
    size_t baseLen = strlen(basePath);
    size_t relLen = strlen(cleanRelativePath);
    char* full = safeMalloc(baseLen + relLen + 1);
    memcpy(full, basePath, baseLen);
    memcpy(full + baseLen, cleanRelativePath, relLen);
    full[baseLen + relLen] = '\0';
    return full;
}

static bool pathExists(const char* fullPath) {
    if (fullPath == nullptr || fullPath[0] == '\0') return false;
    struct stat st;
    return stat(fullPath, &st) == 0;
}

#ifndef _WIN32
// Walks clean relativePath component-by-component under baseDir, matching case-insensitively when exact match fails.
// '..' components are rejected to prevent traversal escapes.
static char* resolveCaseInsensitiveUnder(const char* baseDir, const char* relativePath) {
    if (baseDir == nullptr || relativePath == nullptr || relativePath[0] == '\0') return nullptr;
    char* current = safeStrdup(baseDir);
    size_t curLen = strlen(current);
    while (curLen > 1 && current[curLen - 1] == '/') {
        current[--curLen] = '\0';
    }

    char* relCopy = safeStrdup(relativePath);
    char* saveptr = nullptr;
    char* token = strtok_r(relCopy, "/", &saveptr);
    bool foundAll = true;

    while (token != nullptr) {
        if (strcmp(token, ".") == 0 || token[0] == '\0') {
            token = strtok_r(nullptr, "/", &saveptr);
            continue;
        }
        if (strcmp(token, "..") == 0) {
            foundAll = false;
            break;
        }

        size_t baseLen = strlen(current);
        size_t tokLen = strlen(token);
        char* exact = safeMalloc(baseLen + 1 + tokLen + 1);
        snprintf(exact, baseLen + 1 + tokLen + 1, "%s/%s", current, token);
        if (pathExists(exact)) {
            free(current);
            current = exact;
            token = strtok_r(nullptr, "/", &saveptr);
            continue;
        }
        free(exact);

        DIR* dir = opendir(current);
        if (dir == nullptr) {
            foundAll = false;
            break;
        }
        const char* matchedName = nullptr;
        struct dirent* ent;
        while ((ent = readdir(dir)) != nullptr) {
            if (strcasecmp(ent->d_name, token) == 0) {
                matchedName = ent->d_name;
                break;
            }
        }
        if (matchedName == nullptr) {
            closedir(dir);
            foundAll = false;
            break;
        }
        size_t matchLen = strlen(matchedName);
        char* next = safeMalloc(baseLen + 1 + matchLen + 1);
        snprintf(next, baseLen + 1 + matchLen + 1, "%s/%s", current, matchedName);
        closedir(dir);
        free(current);
        current = next;
        token = strtok_r(nullptr, "/", &saveptr);
    }

    free(relCopy);
    if (!foundAll) {
        free(current);
        return nullptr;
    }
    return current;
}
#endif

static char* resolveRelativeInBase(const char* basePath, const char* relPath) {
    if (basePath == nullptr || relPath == nullptr) return nullptr;
    char* full = joinPath(basePath, relPath);
    if (pathExists(full)) return full;
#ifndef _WIN32
    char* ci = resolveCaseInsensitiveUnder(basePath, relPath);
    if (ci != nullptr) {
        free(full);
        return ci;
    }
#endif
    free(full);
    return nullptr;
}

static const char* stripBasePrefix(const char* basePath, const char* absPath) {
    if (basePath == nullptr || absPath == nullptr) return nullptr;
    size_t baseLen = strlen(basePath);
    if (baseLen == 0) return nullptr;
    if (strncmp(absPath, basePath, baseLen) == 0) {
        return absPath + baseLen;
    }
    if (basePath[baseLen - 1] == '/' && strncmp(absPath, basePath, baseLen - 1) == 0) {
        const char* rest = absPath + (baseLen - 1);
        if (*rest == '\0' || *rest == '/') {
            while (*rest == '/') rest++;
            return rest;
        }
    }
    return nullptr;
}

// Returns a heap-allocated full path for reads, or nullptr if path escapes approved roots.
// Precedence for relative paths: savePath -> bundlePath -> fallbackBundlePath (parent install dir).
static char* resolveForRead(OverlayFileSystem* ofs, const char* relativePath) {
    if (ofs == nullptr || relativePath == nullptr) return nullptr;
    bool isAbs = false;
    char* clean = canonicalizePath(relativePath, &isAbs);
    if (clean == nullptr) return nullptr;

    if (isAbs) {
        const char* rel = nullptr;
        if ((rel = stripBasePrefix(ofs->savePath, clean)) != nullptr) {
            if (rel[0] == '\0') return clean;
            char* found = resolveRelativeInBase(ofs->savePath, rel);
            if (found != nullptr) { free(clean); return found; }
            found = resolveRelativeInBase(ofs->bundlePath, rel);
            if (found != nullptr) { free(clean); return found; }
            found = resolveRelativeInBase(ofs->fallbackBundlePath, rel);
            if (found != nullptr) { free(clean); return found; }
            free(clean);
            return joinPath(ofs->savePath, rel);
        }
        if ((rel = stripBasePrefix(ofs->bundlePath, clean)) != nullptr) {
            if (rel[0] == '\0') return clean;
            char* found = resolveRelativeInBase(ofs->bundlePath, rel);
            if (found != nullptr) { free(clean); return found; }
            found = resolveRelativeInBase(ofs->fallbackBundlePath, rel);
            if (found != nullptr) { free(clean); return found; }
            free(clean);
            return joinPath(ofs->bundlePath, rel);
        }
        if ((rel = stripBasePrefix(ofs->fallbackBundlePath, clean)) != nullptr) {
            if (rel[0] == '\0') return clean;
            char* found = resolveRelativeInBase(ofs->fallbackBundlePath, rel);
            if (found != nullptr) { free(clean); return found; }
            free(clean);
            return joinPath(ofs->fallbackBundlePath, rel);
        }
        // Reject absolute paths outside savePath / bundlePath / fallbackBundlePath.
        free(clean);
        return nullptr;
    }

    char* found = resolveRelativeInBase(ofs->savePath, clean);
    if (found != nullptr) {
        free(clean);
        return found;
    }

    found = resolveRelativeInBase(ofs->bundlePath, clean);
    if (found != nullptr) {
        free(clean);
        return found;
    }

    found = resolveRelativeInBase(ofs->fallbackBundlePath, clean);
    if (found != nullptr) {
        free(clean);
        return found;
    }

    char* bundleFull = joinPath(ofs->bundlePath, clean);
    free(clean);
    return bundleFull;
}

// Returns a heap-allocated full path for writes strictly inside savePath, or nullptr on traversal escape.
static char* resolveForWrite(OverlayFileSystem* ofs, const char* relativePath) {
    if (ofs == nullptr || relativePath == nullptr) return nullptr;
    bool isAbs = false;
    char* clean = canonicalizePath(relativePath, &isAbs);
    if (clean == nullptr) return nullptr;

    if (isAbs) {
        const char* rel = stripBasePrefix(ofs->savePath, clean);
        if (rel != nullptr) {
            char* full = (rel[0] == '\0') ? safeStrdup(ofs->savePath) : joinPath(ofs->savePath, rel);
            free(clean);
            return full;
        }
        // Reject writes targeting outside savePath (including bundlePath or fallbackBundlePath).
        free(clean);
        return nullptr;
    }

    char* full = joinPath(ofs->savePath, clean);
    free(clean);
    return full;
}

// mkdir -p for the parent directory of fullPath. Used so writes to nested save paths work without the caller having to pre-create the directory tree.
static void ensureParentDir(const char* fullPath) {
    if (fullPath == nullptr) return;
    char buf[1024];
    size_t len = strlen(fullPath);
    if (len >= sizeof(buf)) return;
    memcpy(buf, fullPath, len + 1);
    char* lastSlash = strrchr(buf, '/');
    if (lastSlash == nullptr || lastSlash == buf) return;
    *lastSlash = '\0';
    // Walk forward, creating each component.
    for (size_t i = 1; len > i; i++) {
        if (buf[i] == '/') {
            buf[i] = '\0';
            overlayMkdir(buf);
            buf[i] = '/';
        }
    }
    overlayMkdir(buf);
}

// ===[ Vtable Implementations ]===

// Resolves a path in the "working_directory" convention (bundlePath first, then optional fallbackBundlePath when absent locally)
static char* overlayResolvePath(FileSystem* fs, const char* relativePath) {
    OverlayFileSystem* ofs = (OverlayFileSystem*) fs;
    if (ofs == nullptr) return nullptr;
    if (relativePath == nullptr || relativePath[0] == '\0') {
        return safeStrdup(ofs->bundlePath);
    }

    bool isAbs = false;
    char* clean = canonicalizePath(relativePath, &isAbs);
    if (clean == nullptr) return nullptr;

    if (isAbs) {
        const char* rel = nullptr;
        if ((rel = stripBasePrefix(ofs->bundlePath, clean)) != nullptr) {
            if (rel[0] == '\0') { free(clean); return safeStrdup(ofs->bundlePath); }
            char* found = resolveRelativeInBase(ofs->bundlePath, rel);
            if (found != nullptr) { free(clean); return found; }
            found = resolveRelativeInBase(ofs->fallbackBundlePath, rel);
            if (found != nullptr) { free(clean); return found; }
            free(clean);
            return joinPath(ofs->bundlePath, rel);
        }
        if ((rel = stripBasePrefix(ofs->fallbackBundlePath, clean)) != nullptr) {
            if (rel[0] == '\0') { free(clean); return safeStrdup(ofs->fallbackBundlePath); }
            char* found = resolveRelativeInBase(ofs->fallbackBundlePath, rel);
            if (found != nullptr) { free(clean); return found; }
            free(clean);
            return joinPath(ofs->fallbackBundlePath, rel);
        }
        if ((rel = stripBasePrefix(ofs->savePath, clean)) != nullptr) {
            if (rel[0] == '\0') { free(clean); return safeStrdup(ofs->savePath); }
            char* found = resolveRelativeInBase(ofs->savePath, rel);
            if (found != nullptr) { free(clean); return found; }
            free(clean);
            return joinPath(ofs->savePath, rel);
        }
        free(clean);
        return nullptr;
    }

    if (clean[0] == '\0') {
        free(clean);
        return safeStrdup(ofs->bundlePath);
    }

    char* found = resolveRelativeInBase(ofs->bundlePath, clean);
    if (found != nullptr) {
        free(clean);
        return found;
    }
    found = resolveRelativeInBase(ofs->fallbackBundlePath, clean);
    if (found != nullptr) {
        free(clean);
        return found;
    }

    char* full = joinPath(ofs->bundlePath, clean);
    free(clean);
    return full;
}

static bool overlayFileExists(FileSystem* fs, const char* relativePath) {
    char* fullPath = resolveForRead((OverlayFileSystem*) fs, relativePath);
    if (fullPath == nullptr) return false;
    bool exists = pathExists(fullPath);
    free(fullPath);
    return exists;
}

static char* overlayReadFileText(FileSystem* fs, const char* relativePath) {
    char* fullPath = resolveForRead((OverlayFileSystem*) fs, relativePath);
    if (fullPath == nullptr) return nullptr;
    FILE* f = fopen(fullPath, "rb");
    free(fullPath);
    if (f == nullptr) return nullptr;

    fseek(f, 0, SEEK_END);
    long size = ftell(f);
    fseek(f, 0, SEEK_SET);
    if (size < 0) {
        fclose(f);
        return nullptr;
    }

    char* content = safeMalloc((size_t) size + 1);
    size_t bytesRead = fread(content, 1, (size_t) size, f);
    content[bytesRead] = '\0';
    fclose(f);
    return content;
}

static bool overlayWriteFileText(FileSystem* fs, const char* relativePath, const char* contents) {
    char* fullPath = resolveForWrite((OverlayFileSystem*) fs, relativePath);
    if (fullPath == nullptr) return false;
    ensureParentDir(fullPath);
    FILE* f = fopen(fullPath, "wb");
    free(fullPath);
    if (f == nullptr) return false;

    size_t len = strlen(contents);
    size_t written = fwrite(contents, 1, len, f);
    fclose(f);
    return written == len;
}

static bool overlayDeleteFile(FileSystem* fs, const char* relativePath) {
    char* fullPath = resolveForWrite((OverlayFileSystem*) fs, relativePath);
    if (fullPath == nullptr) return false;
    int result = remove(fullPath);
    free(fullPath);
    return result == 0;
}

static bool overlayReadFileBinary(FileSystem* fs, const char* relativePath, uint8_t** outData, int32_t* outSize) {
    char* fullPath = resolveForRead((OverlayFileSystem*) fs, relativePath);
    if (fullPath == nullptr) return false;
    FILE* f = fopen(fullPath, "rb");
    free(fullPath);
    if (f == nullptr) return false;

    fseek(f, 0, SEEK_END);
    long size = ftell(f);
    fseek(f, 0, SEEK_SET);
    if (size < 0) {
        fclose(f);
        return false;
    }

    uint8_t* data = safeMalloc((size_t) size);
    size_t bytesRead = fread(data, 1, (size_t) size, f);
    fclose(f);

    *outData = data;
    *outSize = (int32_t) bytesRead;
    return true;
}

static bool overlayWriteFileBinary(FileSystem* fs, const char* relativePath, const uint8_t* data, int32_t size) {
    char* fullPath = resolveForWrite((OverlayFileSystem*) fs, relativePath);
    if (fullPath == nullptr) return false;
    ensureParentDir(fullPath);
    FILE* f = fopen(fullPath, "wb");
    free(fullPath);
    if (f == nullptr) return false;

    size_t written = fwrite(data, 1, (size_t) size, f);
    fclose(f);
    return written == (size_t) size;
}

// ===[ Streaming Binary I/O ]===
// Handle wraps the FILE* plus the resolved on-disk path

typedef struct {
    FILE* fp;
    char* fullPath; // already-resolved absolute path used at open time
} OverlayBinaryHandle;

static OverlayBinaryHandle* overlayBinaryHandleNew(FILE* fp, char* fullPathTaken) {
    OverlayBinaryHandle* h = safeMalloc(sizeof(OverlayBinaryHandle));
    h->fp = fp;
    h->fullPath = fullPathTaken; // takes ownership
    return h;
}

static void* overlayBinaryOpen(FileSystem* fs, const char* relativePath, int32_t mode) {
    OverlayFileSystem* ofs = (OverlayFileSystem*) fs;
    if (mode == GML_FILE_BIN_READ) {
        char* path = resolveForRead(ofs, relativePath);
        if (path == nullptr) return nullptr;
        FILE* f = fopen(path, "rb");
        if (f == nullptr) { free(path); return nullptr; }
        return overlayBinaryHandleNew(f, path);
    }
    if (mode == GML_FILE_BIN_WRITE) {
        char* path = resolveForWrite(ofs, relativePath);
        if (path == nullptr) return nullptr;
        ensureParentDir(path);
        FILE* f = fopen(path, "wb");
        if (f == nullptr) { free(path); return nullptr; }
        return overlayBinaryHandleNew(f, path);
    }
    // GML_FILE_BIN_READWRITE: preserve existing contents
    char* readPath = resolveForRead(ofs, relativePath);
    if (readPath != nullptr) {
        const char* inSave = stripBasePrefix(ofs->savePath, readPath);
        if (inSave != nullptr) {
            FILE* f = fopen(readPath, "r+b");
            if (f != nullptr) return overlayBinaryHandleNew(f, readPath);
        }
        free(readPath);
    }
    char* writePath = resolveForWrite(ofs, relativePath);
    if (writePath == nullptr) return nullptr;
    ensureParentDir(writePath);
    FILE* f = fopen(writePath, "w+b");
    if (f == nullptr) { free(writePath); return nullptr; }
    return overlayBinaryHandleNew(f, writePath);
}

static void overlayBinaryClose(MAYBE_UNUSED FileSystem* fs, void* handle) {
    if (handle == nullptr) return;
    OverlayBinaryHandle* h = (OverlayBinaryHandle*) handle;
    if (h->fp != nullptr) fclose(h->fp);
    free(h->fullPath);
    free(h);
}

static int32_t overlayBinaryRead(MAYBE_UNUSED FileSystem* fs, void* handle, void* dst, int32_t n) {
    if (handle == nullptr || 0 >= n) return 0;
    return (int32_t) fread(dst, 1, (size_t) n, ((OverlayBinaryHandle*) handle)->fp);
}

static int32_t overlayBinaryWrite(MAYBE_UNUSED FileSystem* fs, void* handle, const void* src, int32_t n) {
    if (handle == nullptr || 0 >= n) return 0;
    return (int32_t) fwrite(src, 1, (size_t) n, ((OverlayBinaryHandle*) handle)->fp);
}

static int32_t overlayBinaryTell(MAYBE_UNUSED FileSystem* fs, void* handle) {
    if (handle == nullptr) return 0;
    return (int32_t) ftell(((OverlayBinaryHandle*) handle)->fp);
}

static bool overlayBinarySeek(MAYBE_UNUSED FileSystem* fs, void* handle, int32_t pos) {
    if (handle == nullptr) return false;
    return fseek(((OverlayBinaryHandle*) handle)->fp, pos, SEEK_SET) == 0;
}

static int32_t overlayBinarySize(MAYBE_UNUSED FileSystem* fs, void* handle) {
    if (handle == nullptr) return 0;
    FILE* f = ((OverlayBinaryHandle*) handle)->fp;
    long saved = ftell(f);
    fseek(f, 0, SEEK_END);
    long size = ftell(f);
    fseek(f, saved, SEEK_SET);
    return (int32_t) size;
}

static void overlayBinaryRewrite(MAYBE_UNUSED FileSystem* fs, void* handle) {
    if (handle == nullptr) return;
    OverlayBinaryHandle* h = (OverlayBinaryHandle*) handle;
    if (h->fp != nullptr) fclose(h->fp);
    // "wb+" truncates the existing file (or creates it if it vanished since open) and gives back read+write
    h->fp = fopen(h->fullPath, "wb+");
}

static bool overlayDirectoryExists(FileSystem* fs, const char* relativePath) {
    char* fullPath = resolveForRead((OverlayFileSystem*) fs, relativePath);
    if (fullPath == nullptr) return false;
    struct stat st;
    bool exists = (stat(fullPath, &st) == 0 && S_ISDIR(st.st_mode));
    free(fullPath);
    return exists;
}

static bool overlayCreateDirectory(FileSystem* fs, const char* relativePath) {
    char* fullPath = resolveForWrite((OverlayFileSystem*) fs, relativePath);
    if (fullPath == nullptr) return false;
    int result = overlayMkdir(fullPath);
    free(fullPath);
    return result == 0;
}

static bool overlayDeleteDirectory(FileSystem* fs, const char* relativePath) {
    char* fullPath = resolveForWrite((OverlayFileSystem*) fs, relativePath);
    if (fullPath == nullptr) return false;
    int result = overlayRmdir(fullPath);
    free(fullPath);
    return result == 0;
}

// ===[ Directory Enumeration ]===

// Appends an entry, deduping by name.
static void dirListPush(FileSystemDirEntry** list, const char* name, bool isDirectory) {
    repeat(arrlen(*list), i) {
        if (strcmp((*list)[i].name, name) == 0) return;
    }
    FileSystemDirEntry entry = {0};
    entry.name = safeStrdup(name);
    entry.isDirectory = isDirectory;
    arrput(*list, entry);
}

// Enumerates a single on-disk directory, appending its entries to the list. Missing directories are silently skipped.
static void listSingleDir(FileSystemDirEntry** list, const char* fullDir) {
#ifdef _WIN32
    // FindFirstFileA wants a "<dir>/*" search pattern.
    size_t dirLen = strlen(fullDir);
    char* search = safeMalloc(dirLen + 3);
    memcpy(search, fullDir, dirLen);
    search[dirLen] = '/';
    search[dirLen + 1] = '*';
    search[dirLen + 2] = '\0';
    WIN32_FIND_DATAA findData;
    HANDLE h = FindFirstFileA(search, &findData);
    free(search);
    if (h == INVALID_HANDLE_VALUE) return;
    do {
        const char* name = findData.cFileName;
        if (strcmp(name, ".") == 0 || strcmp(name, "..") == 0) continue;
        bool isDir = (findData.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) != 0;
        dirListPush(list, name, isDir);
    } while (FindNextFileA(h, &findData));
    FindClose(h);
#else
    DIR* dir = opendir(fullDir);
    if (dir == nullptr) return;
    struct dirent* ent;
    while ((ent = readdir(dir)) != nullptr) {
        if (strcmp(ent->d_name, ".") == 0 || strcmp(ent->d_name, "..") == 0) continue;
        // d_type may be DT_UNKNOWN on some filesystems, so stat to be sure.
        bool isDir = false;
        size_t dirLen = strlen(fullDir);
        size_t nameLen = strlen(ent->d_name);
        char* full = safeMalloc(dirLen + nameLen + 2);
        memcpy(full, fullDir, dirLen);
        full[dirLen] = '/';
        memcpy(full + dirLen + 1, ent->d_name, nameLen + 1);
        struct stat st;
        if (stat(full, &st) == 0) isDir = S_ISDIR(st.st_mode);
        free(full);
        dirListPush(list, ent->d_name, isDir);
    }
    closedir(dir);
#endif
}

static FileSystemDirEntry* overlayListDirectory(FileSystem* fs, const char* relativeDirPath) {
    OverlayFileSystem* ofs = (OverlayFileSystem*) fs;
    if (ofs == nullptr) return nullptr;
    bool isAbs = false;
    char* clean = canonicalizePath(relativeDirPath ? relativeDirPath : "", &isAbs);
    FileSystemDirEntry* list = nullptr;
    if (clean == nullptr) return list;

    if (isAbs) {
        const char* rel = stripBasePrefix(ofs->bundlePath, clean);
        if (rel != nullptr) {
            listSingleDir(&list, clean);
            if (ofs->fallbackBundlePath != nullptr) {
                char* fb = joinPath(ofs->fallbackBundlePath, rel);
                if (fb != nullptr) {
                    listSingleDir(&list, fb);
                    free(fb);
                }
            }
        } else if (stripBasePrefix(ofs->savePath, clean) != nullptr || stripBasePrefix(ofs->fallbackBundlePath, clean) != nullptr) {
            listSingleDir(&list, clean);
        }
    } else {
        // Save area first so it wins on dedupe, matching the read overlay (save shadows bundle).
        char* saveFull = joinPath(ofs->savePath, clean);
        if (saveFull != nullptr) {
            listSingleDir(&list, saveFull);
            free(saveFull);
        }
        char* bundleFull = joinPath(ofs->bundlePath, clean);
        if (bundleFull != nullptr) {
            listSingleDir(&list, bundleFull);
            free(bundleFull);
        }
        if (ofs->fallbackBundlePath != nullptr) {
            char* fallbackFull = joinPath(ofs->fallbackBundlePath, clean);
            if (fallbackFull != nullptr) {
                listSingleDir(&list, fallbackFull);
                free(fallbackFull);
            }
        }
    }
    free(clean);
    return list;
}

// ===[ Vtable ]===

static FileSystemVtable overlayFileSystemVtable = {
};

// ===[ Lifecycle ]===

// Returns a heap-allocated copy of `path` guaranteed to end with '/'. Empty input becomes "./".
static char* withTrailingSlash(const char* path) {
    if (path == nullptr || path[0] == '\0') return safeStrdup("./");
    size_t len = strlen(path);
    char last = path[len - 1];
    if (last == '/' || last == '\\') {
        char* out = safeStrdup(path);
        if (last == '\\') out[len - 1] = '/';
        return out;
    }
    char* out = safeMalloc(len + 2);
    memcpy(out, path, len);
    out[len] = '/';
    out[len + 1] = '\0';
    return out;
}

OverlayFileSystem* OverlayFileSystem_create(const char* bundlePath, const char* savePath) {
    OverlayFileSystem* fs = safeCalloc(1, sizeof(OverlayFileSystem));
    fs->base.vtable = &overlayFileSystemVtable;
    overlayFileSystemVtable.resolvePath = overlayResolvePath;
    overlayFileSystemVtable.fileExists = overlayFileExists;
    overlayFileSystemVtable.readFileText = overlayReadFileText;
    overlayFileSystemVtable.writeFileText = overlayWriteFileText;
    overlayFileSystemVtable.deleteFile = overlayDeleteFile;
    overlayFileSystemVtable.readFileBinary = overlayReadFileBinary;
    overlayFileSystemVtable.writeFileBinary = overlayWriteFileBinary;
    overlayFileSystemVtable.binaryOpen = overlayBinaryOpen;
    overlayFileSystemVtable.binaryClose = overlayBinaryClose;
    overlayFileSystemVtable.binaryRead = overlayBinaryRead;
    overlayFileSystemVtable.binaryWrite = overlayBinaryWrite;
    overlayFileSystemVtable.binaryTell = overlayBinaryTell;
    overlayFileSystemVtable.binarySeek = overlayBinarySeek;
    overlayFileSystemVtable.binarySize = overlayBinarySize;
    overlayFileSystemVtable.binaryRewrite = overlayBinaryRewrite;
    overlayFileSystemVtable.directoryExists = overlayDirectoryExists;
    overlayFileSystemVtable.createDirectory = overlayCreateDirectory;
    overlayFileSystemVtable.deleteDirectory = overlayDeleteDirectory;
    overlayFileSystemVtable.listDirectory = overlayListDirectory;
    fs->bundlePath = withTrailingSlash(bundlePath);
    fs->savePath = withTrailingSlash(savePath);
    return fs;
}

void OverlayFileSystem_setFallbackBundlePath(OverlayFileSystem* fs, const char* fallbackPath) {
    if (fs == nullptr) return;
    free(fs->fallbackBundlePath);
    fs->fallbackBundlePath = (fallbackPath != nullptr && fallbackPath[0] != '\0')
        ? withTrailingSlash(fallbackPath)
        : nullptr;
}

void OverlayFileSystem_destroy(OverlayFileSystem* fs) {
    if (fs == nullptr) return;
    free(fs->bundlePath);
    free(fs->savePath);
    free(fs->fallbackBundlePath);
    free(fs);
}
