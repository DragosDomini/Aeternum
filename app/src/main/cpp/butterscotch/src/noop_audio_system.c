#include "noop_audio_system.h"
#include "data_win.h"
#include "stb_ds.h"

#include <stdlib.h>

static void noopInit(AudioSystem* audio, DataWin* dataWin, MAYBE_UNUSED FileSystem* fileSystem) {
    arrput(audio->audioGroups, dataWin);
}

static void noopDestroy(AudioSystem* audio) {
    free(audio);
}

static void noopUpdate(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED float deltaTime) {}

static int32_t noopPlaySound(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t soundIndex, MAYBE_UNUSED int32_t priority, MAYBE_UNUSED bool loop) {
    return -1;
}

static void noopStopSound(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t soundOrInstance) {}

static void noopStopAll(MAYBE_UNUSED AudioSystem* audio) {}

static bool noopIsPlaying(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t soundOrInstance) {
    return false;
}

static void noopPauseSound(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t soundOrInstance) {}

static void noopResumeSound(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t soundOrInstance) {}

static void noopPauseAll(MAYBE_UNUSED AudioSystem* audio) {}

static void noopResumeAll(MAYBE_UNUSED AudioSystem* audio) {}

static void noopSetSoundGain(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t soundOrInstance, MAYBE_UNUSED float gain, MAYBE_UNUSED uint32_t timeMs) {}

static float noopGetSoundGain(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t soundOrInstance) {
    return 1.0f;
}

static void noopSetSoundPitch(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t soundOrInstance, MAYBE_UNUSED float pitch) {}

static float noopGetSoundPitch(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t soundOrInstance) {
    return 1.0f;
}

static float noopGetTrackPosition(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t soundOrInstance) {
    return 0.0f;
}

static void noopSetTrackPosition(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t soundOrInstance, MAYBE_UNUSED float positionSeconds) {}

// Return 1.0s (not 0) so GML code that divides by audio length doesn't hit division-by-zero.
static float noopGetSoundLength(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t soundOrInstance) {
    return 1.0f;
}

static void noopSetMasterGain(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED float gain) {}

static void noopSetChannelCount(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t count) {}

static void noopGroupLoad(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t groupIndex) {}

static bool noopGroupIsLoaded(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t groupIndex) {
    return true;
}

static int32_t noopCreateStream(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED const char* filename) {
    return -1;
}

static bool noopDestroyStream(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t streamIndex) {
    return false;
}

static int32_t noopPlaySoundEx(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t soundIndex, MAYBE_UNUSED int32_t priority, MAYBE_UNUSED bool loop, MAYBE_UNUSED float gain, MAYBE_UNUSED float offsetSeconds, MAYBE_UNUSED float pitch) {
    return -1;
}

static int32_t noopPlaySoundAt(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t soundIndex, MAYBE_UNUSED float x, MAYBE_UNUSED float y, MAYBE_UNUSED float z, MAYBE_UNUSED float falloffRef, MAYBE_UNUSED float falloffMax, MAYBE_UNUSED float falloffFactor, MAYBE_UNUSED bool loop, MAYBE_UNUSED int32_t priority, MAYBE_UNUSED float gain, MAYBE_UNUSED float offsetSeconds, MAYBE_UNUSED float pitch) {
    return -1;
}

static bool noopIsSoundPlayable(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t soundOrInstance) {
    return false;
}

static void noopGroupSetGain(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t groupIndex, MAYBE_UNUSED float gain, MAYBE_UNUSED uint32_t timeMs) {}

static float noopGroupGetGain(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t groupIndex) {
    return 1.0f;
}

static void noopGroupStopAll(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t groupIndex) {}

static void noopGroupUnload(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t groupIndex) {}

static int32_t noopEmitterCreate(MAYBE_UNUSED AudioSystem* audio) {
    return -1;
}

static void noopEmitterFree(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t emitterId) {}

static bool noopEmitterExists(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t emitterId) {
    return false;
}

static void noopEmitterSetPosition(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t emitterId, MAYBE_UNUSED float x, MAYBE_UNUSED float y, MAYBE_UNUSED float z) {}

static void noopEmitterSetGain(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t emitterId, MAYBE_UNUSED float gain) {}

static void noopEmitterSetPitch(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t emitterId, MAYBE_UNUSED float pitch) {}

static void noopEmitterSetFalloff(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t emitterId, MAYBE_UNUSED float falloffRef, MAYBE_UNUSED float falloffMax, MAYBE_UNUSED float falloffFactor) {}

static int32_t noopPlaySoundOn(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t emitterId, MAYBE_UNUSED int32_t soundIndex, MAYBE_UNUSED bool loop, MAYBE_UNUSED int32_t priority, MAYBE_UNUSED float gain, MAYBE_UNUSED float offsetSeconds, MAYBE_UNUSED float pitch) {
    return -1;
}

static void noopSetHostVolume(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED float volume) {}

static void noopSetHostMuted(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED bool muted) {}

static bool noopIsInitialized(MAYBE_UNUSED AudioSystem* audio) {
    return false;
}

static int32_t noopGetInitError(MAYBE_UNUSED AudioSystem* audio) {
    return -1;
}

static AudioSystemVtable noopVtable;

NoopAudioSystem* NoopAudioSystem_create(void) {
    NoopAudioSystem* audio = safeCalloc(1, sizeof(NoopAudioSystem));
    noopVtable.init = noopInit,
    noopVtable.destroy = noopDestroy,
    noopVtable.update = noopUpdate,
    noopVtable.playSound = noopPlaySound,
    noopVtable.stopSound = noopStopSound,
    noopVtable.stopAll = noopStopAll,
    noopVtable.isPlaying = noopIsPlaying,
    noopVtable.pauseSound = noopPauseSound,
    noopVtable.resumeSound = noopResumeSound,
    noopVtable.pauseAll = noopPauseAll,
    noopVtable.resumeAll = noopResumeAll,
    noopVtable.suspend = noopPauseAll,
    noopVtable.resume = noopResumeAll,
    noopVtable.setSoundGain = noopSetSoundGain,
    noopVtable.getSoundGain = noopGetSoundGain,
    noopVtable.setSoundPitch = noopSetSoundPitch,
    noopVtable.getSoundPitch = noopGetSoundPitch,
    noopVtable.getTrackPosition = noopGetTrackPosition,
    noopVtable.setTrackPosition = noopSetTrackPosition,
    noopVtable.getSoundLength = noopGetSoundLength,
    noopVtable.setMasterGain = noopSetMasterGain,
    noopVtable.setChannelCount = noopSetChannelCount,
    noopVtable.groupLoad = noopGroupLoad,
    noopVtable.groupIsLoaded = noopGroupIsLoaded,
    noopVtable.createStream = noopCreateStream,
    noopVtable.destroyStream = noopDestroyStream,
    noopVtable.playSoundEx = noopPlaySoundEx,
    noopVtable.playSoundAt = noopPlaySoundAt,
    noopVtable.isSoundPlayable = noopIsSoundPlayable,
    noopVtable.groupSetGain = noopGroupSetGain,
    noopVtable.groupGetGain = noopGroupGetGain,
    noopVtable.groupStopAll = noopGroupStopAll,
    noopVtable.groupUnload = noopGroupUnload,
    noopVtable.emitterCreate = noopEmitterCreate,
    noopVtable.emitterFree = noopEmitterFree,
    noopVtable.emitterExists = noopEmitterExists,
    noopVtable.emitterSetPosition = noopEmitterSetPosition,
    noopVtable.emitterSetGain = noopEmitterSetGain,
    noopVtable.emitterSetPitch = noopEmitterSetPitch,
    noopVtable.emitterSetFalloff = noopEmitterSetFalloff,
    noopVtable.playSoundOn = noopPlaySoundOn,
    noopVtable.setHostVolume = noopSetHostVolume,
    noopVtable.setHostMuted = noopSetHostMuted,
    noopVtable.isInitialized = noopIsInitialized,
    noopVtable.getInitError = noopGetInitError,
    audio->base.vtable = &noopVtable;
    return audio;
}
