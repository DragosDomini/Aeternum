#pragma once

#include "common.h"
#include <stdint.h>
#include <stdbool.h>

#include "data_win.h"
#include "file_system.h"

// ===[ AudioSystem Vtable ]===

typedef struct AudioSystem AudioSystem;

typedef struct {
    void (*init)(AudioSystem* audio, DataWin* dataWin, FileSystem* fileSystem);
    void (*destroy)(AudioSystem* audio);
    void (*update)(AudioSystem* audio, float deltaTime);
    int32_t (*playSound)(AudioSystem* audio, int32_t soundIndex, int32_t priority, bool loop);
    void (*stopSound)(AudioSystem* audio, int32_t soundOrInstance);
    void (*stopAll)(AudioSystem* audio);
    bool (*isPlaying)(AudioSystem* audio, int32_t soundOrInstance);
    void (*pauseSound)(AudioSystem* audio, int32_t soundOrInstance);
    void (*resumeSound)(AudioSystem* audio, int32_t soundOrInstance);
    void (*pauseAll)(AudioSystem* audio);
    void (*resumeAll)(AudioSystem* audio);
    void (*suspend)(AudioSystem* audio);
    void (*resume)(AudioSystem* audio);
    void (*setSoundGain)(AudioSystem* audio, int32_t soundOrInstance, float gain, uint32_t timeMs);
    float (*getSoundGain)(AudioSystem* audio, int32_t soundOrInstance);
    void (*setSoundPitch)(AudioSystem* audio, int32_t soundOrInstance, float pitch);
    float (*getSoundPitch)(AudioSystem* audio, int32_t soundOrInstance);
    float (*getTrackPosition)(AudioSystem* audio, int32_t soundOrInstance);
    void (*setTrackPosition)(AudioSystem* audio, int32_t soundOrInstance, float positionSeconds);
    // Total length of a sound in seconds. Accepts either a SOND index or an active sound instance id.
    // Returns 0.0 if unknown (e.g. stream not yet loaded or invalid index).
    float (*getSoundLength)(AudioSystem* audio, int32_t soundOrInstance);
    void (*setMasterGain)(AudioSystem* audio, float gain);
    void (*setChannelCount)(AudioSystem* audio, int32_t count);
    void (*groupLoad)(AudioSystem* audio, int32_t groupIndex);
    bool (*groupIsLoaded)(AudioSystem* audio, int32_t groupIndex);
    int32_t (*createStream)(AudioSystem* audio, const char* filename);
    bool (*destroyStream)(AudioSystem* audio, int32_t streamIndex);

    // Extended GML audio functions & host mixer controls
    int32_t (*playSoundEx)(AudioSystem* audio, int32_t soundIndex, int32_t priority, bool loop, float gain, float offsetSeconds, float pitch);
    int32_t (*playSoundAt)(AudioSystem* audio, int32_t soundIndex, float x, float y, float z, float falloffRef, float falloffMax, float falloffFactor, bool loop, int32_t priority, float gain, float offsetSeconds, float pitch);
    bool (*isSoundPlayable)(AudioSystem* audio, int32_t soundOrInstance);
    void (*groupSetGain)(AudioSystem* audio, int32_t groupIndex, float gain, uint32_t timeMs);
    float (*groupGetGain)(AudioSystem* audio, int32_t groupIndex);
    void (*groupStopAll)(AudioSystem* audio, int32_t groupIndex);
    void (*groupUnload)(AudioSystem* audio, int32_t groupIndex);
    int32_t (*emitterCreate)(AudioSystem* audio);
    void (*emitterFree)(AudioSystem* audio, int32_t emitterId);
    bool (*emitterExists)(AudioSystem* audio, int32_t emitterId);
    void (*emitterSetPosition)(AudioSystem* audio, int32_t emitterId, float x, float y, float z);
    void (*emitterSetGain)(AudioSystem* audio, int32_t emitterId, float gain);
    void (*emitterSetPitch)(AudioSystem* audio, int32_t emitterId, float pitch);
    void (*emitterSetFalloff)(AudioSystem* audio, int32_t emitterId, float falloffRef, float falloffMax, float falloffFactor);
    int32_t (*playSoundOn)(AudioSystem* audio, int32_t emitterId, int32_t soundIndex, bool loop, int32_t priority, float gain, float offsetSeconds, float pitch);
    void (*setHostVolume)(AudioSystem* audio, float volume);
    void (*setHostMuted)(AudioSystem* audio, bool muted);
    bool (*isInitialized)(AudioSystem* audio);
    int32_t (*getInitError)(AudioSystem* audio);
} AudioSystemVtable;

// ===[ AudioSystem Base Struct ]===

struct AudioSystem {
    AudioSystemVtable* vtable;
    DataWin* dw;
    DataWin** audioGroups;
};
