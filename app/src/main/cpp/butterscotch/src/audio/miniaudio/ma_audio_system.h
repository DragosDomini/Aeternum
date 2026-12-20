#pragma once

#include "common.h"
#include "audio_system.h"
#include "miniaudio.h"

#define MAX_SOUND_INSTANCES 256
#define SOUND_INSTANCE_ID_BASE 100000
#define MAX_AUDIO_STREAMS 32
// This is the index space that the native runner uses
#define AUDIO_STREAM_INDEX_BASE 300000
#define MAX_AUDIO_EMITTERS 64
#define AUDIO_EMITTER_ID_BASE 1

typedef struct {
    bool active;
    int32_t soundIndex; // SOND resource that spawned this
    int32_t instanceId; // unique ID returned to GML
    int32_t audioGroup; // audio group index (0 for default/streams)
    int32_t emitterId;  // non-zero if spawned via audio_play_sound_on
    ma_sound maSound; // miniaudio sound object
    ma_decoder decoder; // decoder for memory-based audio
    bool ownsDecoder; // true if decoder needs uninit
    float targetGain;
    float currentGain;
    float fadeTimeRemaining;
    float fadeTotalTime;
    float startGain;
    int32_t priority;
} SoundInstance;

typedef struct {
    bool active;
    char* filePath; // resolved file path (owned, freed on destroy)
    float initialGain;
    float initialPitch;
} AudioStreamEntry;

typedef struct {
    float currentGain;
    float startGain;
    float targetGain;
    float fadeTimeRemaining;
    float fadeTotalTime;
} AudioGroupGainState;

typedef struct {
    bool active;
    int32_t emitterId;
    float x;
    float y;
    float z;
    float gain;
    float pitch;
    float falloffRef;
    float falloffMax;
    float falloffFactor;
} AudioEmitterEntry;

typedef struct {
    AudioSystem base;
    ma_engine engine;
    bool engineReady;
    int32_t initError;
    bool deviceSuspended;
    bool hasTickedUpdate;
    float gmlMasterGain;
    float hostVolume;
    float hostTargetVolume;
    bool hostMuted;
    SoundInstance instances[MAX_SOUND_INSTANCES];
    int32_t nextInstanceCounter;
    FileSystem* fileSystem;
    AudioStreamEntry streams[MAX_AUDIO_STREAMS];
    AudioGroupGainState* groupGains;
    AudioEmitterEntry emitters[MAX_AUDIO_EMITTERS];
    int32_t nextEmitterCounter;
} MaAudioSystem;

MaAudioSystem* MaAudioSystem_create(DataWin* dataWin);
