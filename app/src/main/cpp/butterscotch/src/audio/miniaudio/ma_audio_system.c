// On Windows, include windows.h first so its headers are processed before stb_vorbis
// defines single-letter macros (L, C, R) that conflict with winnt.h struct field names.
#ifdef _WIN32
#include <windows.h>
#endif

// Include stb_vorbis BEFORE miniaudio so that STB_VORBIS_INCLUDE_STB_VORBIS_H is defined,
// which enables miniaudio's built-in OGG Vorbis decoding support.
#include "stb_vorbis.c"

#define MINIAUDIO_IMPLEMENTATION
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wunused-parameter"
#include "miniaudio.h"
#pragma GCC diagnostic pop

#include "ma_audio_system.h"
#include "data_win.h"
#include "utils.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "stb_ds.h"

#ifdef __ANDROID__
#include <android/log.h>
#define AUDIO_LOGI(...) __android_log_print(ANDROID_LOG_INFO, "ButterscotchAudio", __VA_ARGS__)
#define AUDIO_LOGW(...) __android_log_print(ANDROID_LOG_WARN, "ButterscotchAudio", __VA_ARGS__)
#define AUDIO_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "ButterscotchAudio", __VA_ARGS__)
#else
#define AUDIO_LOGI(...) do { fprintf(stderr, __VA_ARGS__); fprintf(stderr, "\n"); } while (0)
#define AUDIO_LOGW(...) do { fprintf(stderr, __VA_ARGS__); fprintf(stderr, "\n"); } while (0)
#define AUDIO_LOGE(...) do { fprintf(stderr, __VA_ARGS__); fprintf(stderr, "\n"); } while (0)
#endif

// ===[ Helpers ]===

static SoundInstance* findFreeSlot(MaAudioSystem* ma) {
    // First pass: find an inactive slot
    repeat(MAX_SOUND_INSTANCES, i) {
        if (!ma->instances[i].active) {
            memset(&ma->instances[i], 0, sizeof(SoundInstance));
            return &ma->instances[i];
        }
    }

    // Second pass: evict the lowest-priority ended sound
    SoundInstance* best = nullptr;
    repeat(MAX_SOUND_INSTANCES, i) {
        SoundInstance* inst = &ma->instances[i];
        if (!ma_sound_is_playing(&inst->maSound) && !ma_sound_is_looping(&inst->maSound)) {
            if (best == nullptr || best->priority > inst->priority) {
                best = inst;
            }
        }
    }

    // Third pass: if every slot is actively playing, preempt the lowest-priority non-looping sound
    // so rapid Undertale text blips/battle SFX never silently drop while preserving looping music.
    if (best == nullptr) {
        repeat(MAX_SOUND_INSTANCES, i) {
            SoundInstance* inst = &ma->instances[i];
            if (!ma_sound_is_looping(&inst->maSound)) {
                if (best == nullptr || best->priority > inst->priority) {
                    best = inst;
                }
            }
        }
    }

    if (best != nullptr) {
        ma_sound_stop(&best->maSound);
        ma_sound_uninit(&best->maSound);
        if (best->ownsDecoder) {
            ma_decoder_uninit(&best->decoder);
        }
        memset(best, 0, sizeof(SoundInstance));
    }

    return best;
}

static bool isValidSoundInstanceId(int32_t instanceId) {
    return AUDIO_STREAM_INDEX_BASE > instanceId && instanceId >= SOUND_INSTANCE_ID_BASE;
}

static SoundInstance* findInstanceById(MaAudioSystem* ma, int32_t instanceId) {
    if (!isValidSoundInstanceId(instanceId))
        return nullptr;

    repeat(MAX_SOUND_INSTANCES, i) {
        SoundInstance* inst = &ma->instances[i];
        if (inst->active && inst->instanceId == instanceId) {
            return inst;
        }
    }
    return nullptr;
}

static char* tryResolveWithExtension(MaAudioSystem* ma, const char* base, const char* ext) {
    char candidate[512];
    snprintf(candidate, sizeof(candidate), "%s%s", base, ext);
    if (ma->fileSystem->vtable->fileExists(ma->fileSystem, candidate)) {
        return ma->fileSystem->vtable->resolvePath(ma->fileSystem, candidate);
    }
    return nullptr;
}

// Helper: resolve external audio file path from Sound entry (handles backslashes, dot-containing dirs, and extension fallbacks)
static char* resolveExternalPath(MaAudioSystem* ma, Sound* sound) {
    const char* file = sound->file;
    if (file == nullptr || file[0] == '\0') return nullptr;

    char normalized[512];
    size_t len = strlen(file);
    if (len >= sizeof(normalized)) len = sizeof(normalized) - 1;
    for (size_t i = 0; i < len; i++) {
        normalized[i] = (file[i] == '\\') ? '/' : file[i];
    }
    normalized[len] = '\0';

    // Check for an extension only in the basename (after the last '/')
    const char* lastSlash = strrchr(normalized, '/');
    const char* baseName = lastSlash ? (lastSlash + 1) : normalized;
    bool hasExtension = (strchr(baseName, '.') != nullptr);

    if (hasExtension) {
        char* resolved = ma->fileSystem->vtable->resolvePath(ma->fileSystem, normalized);
        if (resolved != nullptr && ma->fileSystem->vtable->fileExists(ma->fileSystem, normalized)) {
            return resolved;
        }
        free(resolved);

        // Fallback: try swapping common GameMaker audio extensions (e.g. .wav -> .ogg)
        char stem[512];
        snprintf(stem, sizeof(stem), "%s", normalized);
        char* dot = strrchr(stem, '.');
        if (dot != nullptr) *dot = '\0';
        const char* exts[] = {".ogg", ".wav", ".mp3", ".flac"};
        for (size_t i = 0; i < sizeof(exts) / sizeof(exts[0]); i++) {
            char* alt = tryResolveWithExtension(ma, stem, exts[i]);
            if (alt != nullptr) return alt;
        }
        return nullptr;
    }

    const char* exts[] = {".ogg", ".wav", ".mp3", ".flac"};
    for (size_t i = 0; i < sizeof(exts) / sizeof(exts[0]); i++) {
        char* alt = tryResolveWithExtension(ma, normalized, exts[i]);
        if (alt != nullptr) return alt;
    }

    char fallback[512];
    snprintf(fallback, sizeof(fallback), "%s.ogg", normalized);
    return ma->fileSystem->vtable->resolvePath(ma->fileSystem, fallback);
}

// ===[ Vtable Implementations ]===

static void maInit(AudioSystem* audio, DataWin* dataWin, FileSystem* fileSystem) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;
    arrput(ma->base.audioGroups, dataWin);
    ma->fileSystem = fileSystem;

    ma_engine_config config = ma_engine_config_init();
#ifdef __ANDROID__
    // Larger period buffer reduces underrun crackling/stuttering on Android OpenSL ES/AAudio
    config.periodSizeInFrames = 1024;
    config.noAutoStart = MA_FALSE;
#endif
    ma_result result = ma_engine_init(&config, &ma->engine);
    if (result != MA_SUCCESS) {
        AUDIO_LOGE("Audio: Failed to initialize miniaudio engine (error %d)", result);
        return;
    }

    memset(ma->instances, 0, sizeof(ma->instances));
    ma->nextInstanceCounter = 0;

    AUDIO_LOGI("Audio: miniaudio engine initialized (sampleRate=%u, channels=%u)",
               ma_engine_get_sample_rate(&ma->engine),
               ma_engine_get_channels(&ma->engine));
}

static void maDestroy(AudioSystem* audio) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;

    // Uninit all active sound instances
    repeat(MAX_SOUND_INSTANCES, i) {
        if (ma->instances[i].active) {
            ma_sound_uninit(&ma->instances[i].maSound);
            if (ma->instances[i].ownsDecoder) {
                ma_decoder_uninit(&ma->instances[i].decoder);
            }
            ma->instances[i].active = false;
        }
    }

    // Free stream entries
    repeat(MAX_AUDIO_STREAMS, i) {
        if (ma->streams[i].active) {
            free(ma->streams[i].filePath);
        }
    }

    // Free loaded audio groups. The main data.win is owned by the caller, so skip index 0.
    if (arrlen(ma->base.audioGroups) > 1) {
        for (int32_t i = 1; i < (int32_t) arrlen(ma->base.audioGroups); i++) {
            if (ma->base.audioGroups[i] != nullptr) {
                DataWin_free(ma->base.audioGroups[i]);
            }
        }
    }
    arrfree(ma->base.audioGroups);

    ma_engine_uninit(&ma->engine);
    free(ma);
}

static void maUpdate(AudioSystem* audio, float deltaTime) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;

    repeat(MAX_SOUND_INSTANCES, i) {
        SoundInstance* inst = &ma->instances[i];
        if (!inst->active) continue;

        // Handle gain fading (for cases where we do manual fading)
        if (inst->fadeTimeRemaining > 0.0f) {
            inst->fadeTimeRemaining -= deltaTime;
            if (0.0f >= inst->fadeTimeRemaining) {
                inst->fadeTimeRemaining = 0.0f;
                inst->currentGain = inst->targetGain;
            } else {
                float t = 1.0f - (inst->fadeTimeRemaining / inst->fadeTotalTime);
                inst->currentGain = inst->startGain + (inst->targetGain - inst->startGain) * t;
            }
            ma_sound_set_volume(&inst->maSound, inst->currentGain);
        }

        // Clean up ended non-looping sounds (ma_sound_at_end avoids reaping still-loading async sounds)
        if (ma_sound_at_end(&inst->maSound) && !ma_sound_is_looping(&inst->maSound)) {
            ma_sound_uninit(&inst->maSound);
            if (inst->ownsDecoder) {
                ma_decoder_uninit(&inst->decoder);
            }
            memset(inst, 0, sizeof(SoundInstance));
        }
    }
}

static int32_t maPlaySound(AudioSystem* audio, int32_t soundIndex, int32_t priority, bool loop) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;

    // Check if this is a stream index (created by audio_create_stream)
    bool isStream = (soundIndex >= AUDIO_STREAM_INDEX_BASE);
    Sound* sound = nullptr;
    char* streamPath = nullptr;
    float streamPitch = 1.0f;
    float streamGain = 1.0f;

    if (isStream) {
        int32_t streamSlot = soundIndex - AUDIO_STREAM_INDEX_BASE;
        if (0 > streamSlot || streamSlot >= MAX_AUDIO_STREAMS || !ma->streams[streamSlot].active) {
            fprintf(stderr, "Audio: Invalid stream index %d\n", soundIndex);
            return -1;
        }
        AudioStreamEntry* stream = &ma->streams[streamSlot];
        streamPath = stream->filePath;
        streamPitch = stream->initialPitch;
        streamGain = stream->initialGain;
    } else {
        DataWin* dw = ma->base.audioGroups[0]; // Audio Group 0 should always be data.win
        if (0 > soundIndex || (uint32_t) soundIndex >= dw->sond.count) {
            fprintf(stderr, "Audio: Invalid sound index %d\n", soundIndex);
            return -1;
        }
        sound = &dw->sond.sounds[soundIndex];
    }

    SoundInstance* slot = findFreeSlot(ma);
    if (slot == nullptr) {
        fprintf(stderr, "Audio: No free sound slots for sound %d\n", soundIndex);
        return -1;
    }

    ma_result result;

    if (isStream) {
        // Stream incrementally from disk (without ASYNC so length/seek/isPlaying are accurate on frame 1).
        result = ma_sound_init_from_file(
            &ma->engine,
            streamPath,
            MA_SOUND_FLAG_STREAM,
            nullptr,
            nullptr,
            &slot->maSound
        );
        if (result != MA_SUCCESS) {
            AUDIO_LOGE("Audio: Failed to load stream file '%s' (error %d)", streamPath, result);
            return -1;
        }
        slot->ownsDecoder = false;
    } else {
        bool isRegular = (sound->flags & AUDIO_ENTRY_FLAG_REGULAR) == AUDIO_ENTRY_FLAG_REGULAR;
        bool isEmbedded = (sound->flags & AUDIO_ENTRY_FLAG_IS_EMBEDDED) != 0;
        bool isCompressed = (sound->flags & AUDIO_ENTRY_FLAG_IS_COMPRESSED) != 0;
        bool inAudo = !isRegular || isEmbedded || isCompressed;
        bool loadedEmbedded = false;

        if (inAudo) {
            int32_t groupIdx = sound->audioGroup;
            DataWin* groupDw = (groupIdx >= 0 && groupIdx < (int32_t) arrlen(ma->base.audioGroups))
                ? ma->base.audioGroups[groupIdx]
                : nullptr;

            if (groupDw == nullptr) {
                AUDIO_LOGW("Audio: Audio group %d not loaded for sound '%s'", groupIdx, sound->name);
            } else if (0 > sound->audioFile || (uint32_t) sound->audioFile >= groupDw->audo.count) {
                AUDIO_LOGW("Audio: Invalid audio file index %d (count=%u) in group %d for sound '%s'",
                           sound->audioFile, groupDw->audo.count, groupIdx, sound->name);
            } else {
                AudioEntry* entry = &groupDw->audo.entries[sound->audioFile];
                if (entry->data == nullptr || entry->dataSize == 0) {
                    AUDIO_LOGW("Audio: Empty AUDO entry %d for sound '%s'", sound->audioFile, sound->name);
                } else {
                    ma_decoder_config decoderConfig = ma_decoder_config_init_default();
                    result = ma_decoder_init_memory(entry->data, entry->dataSize, &decoderConfig, &slot->decoder);
                    if (result != MA_SUCCESS) {
                        AUDIO_LOGE("Audio: Failed to init decoder for '%s' (error %d, size=%u)",
                                   sound->name, result, entry->dataSize);
                        return -1;
                    }
                    slot->ownsDecoder = true;

                    result = ma_sound_init_from_data_source(&ma->engine, &slot->decoder, 0, nullptr, &slot->maSound);
                    if (result != MA_SUCCESS) {
                        AUDIO_LOGE("Audio: Failed to init sound from decoder for '%s' (error %d)", sound->name, result);
                        ma_decoder_uninit(&slot->decoder);
                        slot->ownsDecoder = false;
                        return -1;
                    }
                    loadedEmbedded = true;
                }
            }
        }

        if (!loadedEmbedded) {
            // External audio (or fallback when AUDO entry is empty/missing): stream from file synchronously.
            char* path = resolveExternalPath(ma, sound);
            if (path == nullptr) {
                AUDIO_LOGW("Audio: Could not resolve path for sound '%s' (file='%s', flags=0x%x)",
                           sound->name, sound->file ? sound->file : "", sound->flags);
                return -1;
            }

            result = ma_sound_init_from_file(
                &ma->engine,
                path,
                MA_SOUND_FLAG_STREAM,
                nullptr,
                nullptr,
                &slot->maSound
            );
            if (result != MA_SUCCESS) {
                AUDIO_LOGE("Audio: Failed to load file for '%s' at '%s' (error %d)", sound->name, path, result);
                free(path);
                return -1;
            }
            free(path);
            slot->ownsDecoder = false;
        }
    }

    // Apply properties
    float volume = isStream ? streamGain : sound->volume;
    float pitch = isStream ? streamPitch : sound->pitch;
    ma_sound_set_volume(&slot->maSound, volume);
    if (pitch != 1.0f && pitch > 0.0f) {
        ma_sound_set_pitch(&slot->maSound, pitch);
    }
    ma_sound_set_looping(&slot->maSound, loop);

    // Assign a monotonically increasing unique ID inside [SOUND_INSTANCE_ID_BASE, AUDIO_STREAM_INDEX_BASE)
    // so recycled slots never collide with stale instance handles held by GML scripts.
    const int32_t idSpan = AUDIO_STREAM_INDEX_BASE - SOUND_INSTANCE_ID_BASE;
    int32_t newInstanceId = SOUND_INSTANCE_ID_BASE + (ma->nextInstanceCounter % idSpan);
    ma->nextInstanceCounter++;
    if (ma->nextInstanceCounter >= idSpan) {
        ma->nextInstanceCounter = 0;
    }

    // Set up instance tracking
    slot->active = true;
    slot->soundIndex = soundIndex;
    slot->instanceId = newInstanceId;
    slot->currentGain = volume;
    slot->targetGain = volume;
    slot->fadeTimeRemaining = 0.0f;
    slot->fadeTotalTime = 0.0f;
    slot->startGain = volume;
    slot->priority = priority;

    ma_sound_start(&slot->maSound);

    return slot->instanceId;
}

static void maStopSound(AudioSystem* audio, int32_t soundOrInstance) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;

    if (soundOrInstance >= SOUND_INSTANCE_ID_BASE) {
        // Stop specific instance
        SoundInstance* inst = findInstanceById(ma, soundOrInstance);
        if (inst != nullptr) {
            ma_sound_stop(&inst->maSound);
            ma_sound_uninit(&inst->maSound);
            if (inst->ownsDecoder) {
                ma_decoder_uninit(&inst->decoder);
            }
            inst->active = false;
        }
    } else {
        // Stop all instances of this sound resource
        repeat(MAX_SOUND_INSTANCES, i) {
            SoundInstance* inst = &ma->instances[i];
            if (inst->active && inst->soundIndex == soundOrInstance) {
                ma_sound_stop(&inst->maSound);
                ma_sound_uninit(&inst->maSound);
                if (inst->ownsDecoder) {
                    ma_decoder_uninit(&inst->decoder);
                }
                inst->active = false;
            }
        }
    }
}

static void maStopAll(AudioSystem* audio) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;

    repeat(MAX_SOUND_INSTANCES, i) {
        SoundInstance* inst = &ma->instances[i];
        if (inst->active) {
            ma_sound_stop(&inst->maSound);
            ma_sound_uninit(&inst->maSound);
            if (inst->ownsDecoder) {
                ma_decoder_uninit(&inst->decoder);
            }
            inst->active = false;
        }
    }
}

static bool maIsPlaying(AudioSystem* audio, int32_t soundOrInstance) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;

    if (soundOrInstance >= SOUND_INSTANCE_ID_BASE) {
        SoundInstance* inst = findInstanceById(ma, soundOrInstance);
        return inst != nullptr && ma_sound_is_playing(&inst->maSound);
    } else {
        // Check if any instance of this sound resource is playing
        repeat(MAX_SOUND_INSTANCES, i) {
            SoundInstance* inst = &ma->instances[i];
            if (inst->active && inst->soundIndex == soundOrInstance && ma_sound_is_playing(&inst->maSound)) {
                return true;
            }
        }
        return false;
    }
}

static void maPauseSound(AudioSystem* audio, int32_t soundOrInstance) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;

    if (soundOrInstance >= SOUND_INSTANCE_ID_BASE) {
        SoundInstance* inst = findInstanceById(ma, soundOrInstance);
        if (inst != nullptr) {
            ma_sound_stop(&inst->maSound);
        }
    } else {
        repeat(MAX_SOUND_INSTANCES, i) {
            SoundInstance* inst = &ma->instances[i];
            if (inst->active && inst->soundIndex == soundOrInstance) {
                ma_sound_stop(&inst->maSound);
            }
        }
    }
}

static void maResumeSound(AudioSystem* audio, int32_t soundOrInstance) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;

    if (soundOrInstance >= SOUND_INSTANCE_ID_BASE) {
        SoundInstance* inst = findInstanceById(ma, soundOrInstance);
        if (inst != nullptr) {
            ma_sound_start(&inst->maSound);
        }
    } else {
        repeat(MAX_SOUND_INSTANCES, i) {
            SoundInstance* inst = &ma->instances[i];
            if (inst->active && inst->soundIndex == soundOrInstance) {
                ma_sound_start(&inst->maSound);
            }
        }
    }
}

static void maPauseAll(AudioSystem* audio) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;

    repeat(MAX_SOUND_INSTANCES, i) {
        SoundInstance* inst = &ma->instances[i];
        if (inst->active && ma_sound_is_playing(&inst->maSound)) {
            ma_sound_stop(&inst->maSound);
        }
    }
}

static void maResumeAll(AudioSystem* audio) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;

    repeat(MAX_SOUND_INSTANCES, i) {
        SoundInstance* inst = &ma->instances[i];
        if (inst->active) {
            ma_sound_start(&inst->maSound);
        }
    }
}

static void maSuspend(AudioSystem* audio) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;
    ma_device_stop(ma_engine_get_device(&ma->engine));
}

static void maResume(AudioSystem* audio) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;
    ma_device_start(ma_engine_get_device(&ma->engine));
}

static void maSetSoundGain(AudioSystem* audio, int32_t soundOrInstance, float gain, uint32_t timeMs) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;

    if (soundOrInstance >= AUDIO_STREAM_INDEX_BASE) {
        int32_t streamSlot = soundOrInstance - AUDIO_STREAM_INDEX_BASE;
        if (streamSlot >= 0 && streamSlot < MAX_AUDIO_STREAMS && ma->streams[streamSlot].active) {
            ma->streams[streamSlot].initialGain = gain;
        }
        // We want it to "fallthrough" to the check below so that any playing instances are updated
    }

    if (isValidSoundInstanceId(soundOrInstance)) {
        SoundInstance* inst = findInstanceById(ma, soundOrInstance);
        if (inst != nullptr) {
            if (timeMs == 0) {
                inst->currentGain = gain;
                inst->targetGain = gain;
                inst->fadeTimeRemaining = 0.0f;
                ma_sound_set_volume(&inst->maSound, gain);
            } else {
                inst->startGain = inst->currentGain;
                inst->targetGain = gain;
                inst->fadeTotalTime = (float) timeMs / 1000.0f;
                inst->fadeTimeRemaining = inst->fadeTotalTime;
            }
        }
    } else {
        // Before GameMaker 2024.11+, you could NOT change the audio of a streamed OGG file because it went through a path that did NOT support
        // setting the gain of the audio
        //
        // Here's a fun fact for you: https://x.com/MrPowerGamerBR/status/2066291262970356037
        //
        // Thanks YoYo!!!
        if (AUDIO_STREAM_INDEX_BASE > soundOrInstance || DataWin_isVersionAtLeast(audio->dw, 2024, 11, 0, 0)) {
            repeat(MAX_SOUND_INSTANCES, i) {
                SoundInstance* inst = &ma->instances[i];
                if (inst->active && inst->soundIndex == soundOrInstance) {
                    if (timeMs == 0) {
                        inst->currentGain = gain;
                        inst->targetGain = gain;
                        inst->fadeTimeRemaining = 0.0f;
                        ma_sound_set_volume(&inst->maSound, gain);
                    } else {
                        inst->startGain = inst->currentGain;
                        inst->targetGain = gain;
                        inst->fadeTotalTime = (float) timeMs / 1000.0f;
                        inst->fadeTimeRemaining = inst->fadeTotalTime;
                    }
                }
            }
        }
    }
}

static float maGetSoundGain(AudioSystem* audio, int32_t soundOrInstance) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;

    if (soundOrInstance >= AUDIO_STREAM_INDEX_BASE) {
        int32_t streamSlot = soundOrInstance - AUDIO_STREAM_INDEX_BASE;
        if (streamSlot >= 0 && streamSlot < MAX_AUDIO_STREAMS && ma->streams[streamSlot].active) {
            return ma->streams[streamSlot].initialGain;
        }
        // We want it to "fallthrough" to the check below so that any playing instances are retrieved
    }

    if (isValidSoundInstanceId(soundOrInstance)) {
        SoundInstance* inst = findInstanceById(ma, soundOrInstance);
        if (inst != nullptr) return inst->currentGain;
    } else {
        repeat(MAX_SOUND_INSTANCES, i) {
            SoundInstance* inst = &ma->instances[i];
            if (inst->active && inst->soundIndex == soundOrInstance) {
                return inst->currentGain;
            }
        }
    }
    return 0.0f;
}

static void maSetSoundPitch(AudioSystem* audio, int32_t soundOrInstance, float pitch) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;

    if (soundOrInstance >= AUDIO_STREAM_INDEX_BASE) {
        int32_t streamSlot = soundOrInstance - AUDIO_STREAM_INDEX_BASE;
        if (streamSlot >= 0 && streamSlot < MAX_AUDIO_STREAMS && ma->streams[streamSlot].active) {
            ma->streams[streamSlot].initialPitch = pitch;
        }
        // We want it to "fallthrough" to the check below so that any playing instances are updated
    }

    if (isValidSoundInstanceId(soundOrInstance)) {
        SoundInstance* inst = findInstanceById(ma, soundOrInstance);
        if (inst != nullptr) {
            ma_sound_set_pitch(&inst->maSound, pitch);
        }
    } else {
        repeat(MAX_SOUND_INSTANCES, i) {
            SoundInstance* inst = &ma->instances[i];
            if (inst->active && inst->soundIndex == soundOrInstance) {
                ma_sound_set_pitch(&inst->maSound, pitch);
            }
        }
    }
}

static float maGetSoundPitch(AudioSystem* audio, int32_t soundOrInstance) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;

    if (soundOrInstance >= AUDIO_STREAM_INDEX_BASE) {
        int32_t streamSlot = soundOrInstance - AUDIO_STREAM_INDEX_BASE;
        if (streamSlot >= 0 && streamSlot < MAX_AUDIO_STREAMS && ma->streams[streamSlot].active) {
            return ma->streams[streamSlot].initialPitch;
        }
        // We want it to "fallthrough" to the check below so that any playing instances are retrieved
    }

    if (isValidSoundInstanceId(soundOrInstance)) {
        SoundInstance* inst = findInstanceById(ma, soundOrInstance);
        if (inst != nullptr) return ma_sound_get_pitch(&inst->maSound);
    } else {
        repeat(MAX_SOUND_INSTANCES, i) {
            SoundInstance* inst = &ma->instances[i];
            if (inst->active && inst->soundIndex == soundOrInstance) {
                return ma_sound_get_pitch(&inst->maSound);
            }
        }
    }
    return 1.0f;
}

static float maGetTrackPosition(AudioSystem* audio, int32_t soundOrInstance) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;

    if (soundOrInstance >= SOUND_INSTANCE_ID_BASE) {
        SoundInstance* inst = findInstanceById(ma, soundOrInstance);
        if (inst != nullptr) {
            float cursor;
            ma_result result = ma_sound_get_cursor_in_seconds(&inst->maSound, &cursor);
            if (result == MA_SUCCESS) return cursor;
        }
    } else {
        repeat(MAX_SOUND_INSTANCES, i) {
            SoundInstance* inst = &ma->instances[i];
            if (inst->active && inst->soundIndex == soundOrInstance) {
                float cursor;
                ma_result result = ma_sound_get_cursor_in_seconds(&inst->maSound, &cursor);
                if (result == MA_SUCCESS) return cursor;
            }
        }
    }
    return 0.0f;
}

static void seekInstanceSeconds(SoundInstance* inst, float positionSeconds) {
    if (positionSeconds < 0.0f) positionSeconds = 0.0f;
    ma_uint32 sampleRate = 44100;
    if (ma_sound_get_data_format(&inst->maSound, nullptr, nullptr, &sampleRate, nullptr, 0) != MA_SUCCESS || sampleRate == 0) {
        sampleRate = 44100;
    }
    ma_sound_seek_to_pcm_frame(&inst->maSound, (ma_uint64) (positionSeconds * (float) sampleRate));
}

static void maSetTrackPosition(AudioSystem* audio, int32_t soundOrInstance, float positionSeconds) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;

    if (soundOrInstance >= SOUND_INSTANCE_ID_BASE) {
        SoundInstance* inst = findInstanceById(ma, soundOrInstance);
        if (inst != nullptr) {
            seekInstanceSeconds(inst, positionSeconds);
        }
    } else {
        repeat(MAX_SOUND_INSTANCES, i) {
            SoundInstance* inst = &ma->instances[i];
            if (inst->active && inst->soundIndex == soundOrInstance) {
                seekInstanceSeconds(inst, positionSeconds);
            }
        }
    }
}

// Total length of a loaded sound. Works on both SOND index and active instance ids.
// Uses miniaudio's ma_sound_get_length_in_seconds, which reads the decoded duration from the underlying data source (works for fully-decoded sounds AND streaming sounds).
static float maGetSoundLength(AudioSystem* audio, int32_t soundOrInstance) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;

    SoundInstance* match = nullptr;
    if (soundOrInstance >= SOUND_INSTANCE_ID_BASE) {
        match = findInstanceById(ma, soundOrInstance);
    } else {
        repeat(MAX_SOUND_INSTANCES, i) {
            SoundInstance* inst = &ma->instances[i];
            if (inst->active && inst->soundIndex == soundOrInstance) {
                match = inst;
                break;
            }
        }
    }
    if (match != nullptr) {
        float seconds = 0.0f;
        if (ma_sound_get_length_in_seconds(&match->maSound, &seconds) != MA_SUCCESS) return 0.0f;
        return seconds;
    }

    // No active instance: GMS audio_sound_length(soundIndex) must still return the asset's duration.
    if (soundOrInstance >= SOUND_INSTANCE_ID_BASE || soundOrInstance >= AUDIO_STREAM_INDEX_BASE)
        return 0.0f;

    DataWin* dw = ma->base.audioGroups[0];
    if (dw == nullptr || 0 > soundOrInstance || (uint32_t) soundOrInstance >= dw->sond.count)
        return 0.0f;

    Sound* sound = &dw->sond.sounds[soundOrInstance];

    bool isRegular = (sound->flags & AUDIO_ENTRY_FLAG_REGULAR) == AUDIO_ENTRY_FLAG_REGULAR;
    bool isEmbedded = (sound->flags & AUDIO_ENTRY_FLAG_IS_EMBEDDED) != 0;
    bool isCompressed = (sound->flags & AUDIO_ENTRY_FLAG_IS_COMPRESSED) != 0;
    bool inAudo = !isRegular || isEmbedded || isCompressed;
    ma_decoder decoder;
    ma_result decResult;
    if (inAudo) {
        int32_t groupIdx = sound->audioGroup;
        if (groupIdx < 0 || groupIdx >= (int32_t) arrlen(ma->base.audioGroups) ||
            ma->base.audioGroups[groupIdx] == nullptr) return 0.0f;
        DataWin* groupDw = ma->base.audioGroups[groupIdx];
        if (0 > sound->audioFile || (uint32_t) sound->audioFile >= groupDw->audo.count) return 0.0f;
        AudioEntry* entry = &groupDw->audo.entries[sound->audioFile];
        if (entry->data == nullptr || entry->dataSize == 0) return 0.0f;
        ma_decoder_config decoderConfig = ma_decoder_config_init_default();
        decResult = ma_decoder_init_memory(entry->data, entry->dataSize, &decoderConfig, &decoder);
    } else {
        char* path = resolveExternalPath(ma, sound);
        if (path == nullptr) return 0.0f;
        ma_decoder_config decoderConfig = ma_decoder_config_init_default();
        decResult = ma_decoder_init_file(path, &decoderConfig, &decoder);
        free(path);
    }
    if (decResult != MA_SUCCESS) return 0.0f;

    ma_uint64 frames = 0;
    float seconds = 0.0f;
    if (ma_decoder_get_length_in_pcm_frames(&decoder, &frames) == MA_SUCCESS) {
        ma_uint32 sampleRate = decoder.outputSampleRate;
        if (sampleRate > 0) seconds = (float) frames / (float) sampleRate;
    }
    ma_decoder_uninit(&decoder);
    return seconds;
}

static void maSetMasterGain(AudioSystem* audio, float gain) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;
    ma_engine_set_volume(&ma->engine, gain);
}

static void maSetChannelCount(MAYBE_UNUSED AudioSystem* audio, MAYBE_UNUSED int32_t count) {
    // miniaudio handles channel management internally, this is a no-op
}

static void setAudioGroupSlot(AudioSystem* audio, int32_t groupIndex, DataWin* dw) {
    while (arrlen(audio->audioGroups) <= groupIndex) {
        arrput(audio->audioGroups, nullptr);
    }
    if (audio->audioGroups[groupIndex] != nullptr && groupIndex > 0) {
        DataWin_free(audio->audioGroups[groupIndex]);
    }
    audio->audioGroups[groupIndex] = dw;
}

static void maGroupLoad(AudioSystem* audio, int32_t groupIndex) {
    if (groupIndex > 0 && audio->dw->agrp.count > (uint32_t) groupIndex) {
        AudioGroup* audioGroupEntry = &audio->dw->agrp.audioGroups[groupIndex];

        char* buf;
        if (audioGroupEntry->path == nullptr) {
            int sz = snprintf(nullptr, 0, "audiogroup%d.dat", groupIndex);
            buf = safeMalloc(sz + 1);
            snprintf(buf, sz + 1, "audiogroup%d.dat", groupIndex);
        } else {
            size_t length = strlen(audioGroupEntry->path);
            buf = safeMalloc(length + 1);
            memcpy(buf, audioGroupEntry->path, length);
            buf[length] = '\0';
        }

        // The original runner does not care if the file doesn't exist (this may happen if someone uses "audio_group_load" on a non-existent group)
        FileSystem* fileSystem = ((MaAudioSystem*)audio)->fileSystem;
        if (!fileSystem->vtable->fileExists(fileSystem, buf)) {
            AUDIO_LOGW("Audio: Wanted to load Audio Group %d ('%s'), but it does not exist!", groupIndex, buf);
            free(buf);
            DataWin* emptyDw = safeCalloc(1, sizeof(DataWin));
            setAudioGroupSlot(audio, groupIndex, emptyDw);
            return;
        }

        char* resolved = fileSystem->vtable->resolvePath(fileSystem, buf);
        DataWinParserOptions options = {0};
        options.parseAudo = true;
        DataWin* audioGroup = DataWin_parse(resolved, options);
        if (audioGroup == nullptr) {
            AUDIO_LOGE("Audio: Failed to parse Audio Group %d at '%s'", groupIndex, resolved ? resolved : buf);
            free(resolved);
            free(buf);
            DataWin* emptyDw = safeCalloc(1, sizeof(DataWin));
            setAudioGroupSlot(audio, groupIndex, emptyDw);
            return;
        }
        AUDIO_LOGI("Audio: Loaded Audio Group %d from '%s' (%u entries)", groupIndex, resolved, audioGroup->audo.count);
        free(resolved);
        free(buf);
        setAudioGroupSlot(audio, groupIndex, audioGroup);
    } else {
        AUDIO_LOGW("Audio: Wanted to load Audio Group %d, but it does not exist in AGRP (count=%u)!",
                   groupIndex, audio->dw->agrp.count);
    }
}

static bool maGroupIsLoaded(AudioSystem* audio, int32_t groupIndex) {
    return groupIndex >= 0 &&
           groupIndex < (int32_t) arrlen(audio->audioGroups) &&
           audio->audioGroups[groupIndex] != nullptr;
}

// ===[ Audio Streams ]===

static int32_t maCreateStream(AudioSystem* audio, const char* filename) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;

    // Find a free stream slot
    int32_t freeSlot = -1;
    repeat(MAX_AUDIO_STREAMS, i) {
        if (!ma->streams[i].active) {
            freeSlot = (int32_t) i;
            break;
        }
    }

    if (0 > freeSlot) {
        fprintf(stderr, "Audio: No free stream slots for '%s'\n", filename);
        return -1;
    }

    char* resolved = ma->fileSystem->vtable->resolvePath(ma->fileSystem, filename);
    if (resolved == nullptr) {
        fprintf(stderr, "Audio: Could not resolve path for stream '%s'\n", filename);
        return -1;
    }

    ma->streams[freeSlot].active = true;
    ma->streams[freeSlot].filePath = resolved;
    ma->streams[freeSlot].initialGain = 1.0f;
    ma->streams[freeSlot].initialPitch = 1.0f;

    int32_t streamIndex = AUDIO_STREAM_INDEX_BASE + freeSlot;
    fprintf(stderr, "Audio: Created stream %d for '%s' -> '%s'\n", streamIndex, filename, resolved);
    return streamIndex;
}

static bool maDestroyStream(AudioSystem* audio, int32_t streamIndex) {
    MaAudioSystem* ma = (MaAudioSystem*) audio;

    int32_t slotIndex = streamIndex - AUDIO_STREAM_INDEX_BASE;
    if (0 > slotIndex || slotIndex >= MAX_AUDIO_STREAMS) {
        fprintf(stderr, "Audio: Invalid stream index %d for destroy\n", streamIndex);
        return false;
    }

    AudioStreamEntry* entry = &ma->streams[slotIndex];
    if (!entry->active) return false;

    // Stop all sound instances that were playing this stream
    repeat(MAX_SOUND_INSTANCES, i) {
        SoundInstance* inst = &ma->instances[i];
        if (inst->active && inst->soundIndex == streamIndex) {
            ma_sound_stop(&inst->maSound);
            ma_sound_uninit(&inst->maSound);
            if (inst->ownsDecoder) {
                ma_decoder_uninit(&inst->decoder);
            }
            inst->active = false;
        }
    }

    free(entry->filePath);
    entry->filePath = nullptr;
    entry->active = false;
    fprintf(stderr, "Audio: Destroyed stream %d\n", streamIndex);
    return true;
}

// ===[ Vtable ]===

static AudioSystemVtable maAudioSystemVtable;

// ===[ Lifecycle ]===

MaAudioSystem* MaAudioSystem_create(DataWin* dataWin) {
    MaAudioSystem* ma = safeCalloc(1, sizeof(MaAudioSystem));
    ma->base.dw = dataWin;
    maAudioSystemVtable.init = maInit;
    maAudioSystemVtable.destroy = maDestroy;
    maAudioSystemVtable.update = maUpdate;
    maAudioSystemVtable.playSound = maPlaySound;
    maAudioSystemVtable.stopSound = maStopSound;
    maAudioSystemVtable.stopAll = maStopAll;
    maAudioSystemVtable.isPlaying = maIsPlaying;
    maAudioSystemVtable.pauseSound = maPauseSound;
    maAudioSystemVtable.resumeSound = maResumeSound;
    maAudioSystemVtable.pauseAll = maPauseAll;
    maAudioSystemVtable.resumeAll = maResumeAll;
    maAudioSystemVtable.suspend = maSuspend;
    maAudioSystemVtable.resume = maResume;
    maAudioSystemVtable.setSoundGain = maSetSoundGain;
    maAudioSystemVtable.getSoundGain = maGetSoundGain;
    maAudioSystemVtable.setSoundPitch = maSetSoundPitch;
    maAudioSystemVtable.getSoundPitch = maGetSoundPitch;
    maAudioSystemVtable.getTrackPosition = maGetTrackPosition;
    maAudioSystemVtable.setTrackPosition = maSetTrackPosition;
    maAudioSystemVtable.getSoundLength = maGetSoundLength;
    maAudioSystemVtable.setMasterGain = maSetMasterGain;
    maAudioSystemVtable.setChannelCount = maSetChannelCount;
    maAudioSystemVtable.groupLoad = maGroupLoad;
    maAudioSystemVtable.groupIsLoaded = maGroupIsLoaded;
    maAudioSystemVtable.createStream = maCreateStream;
    maAudioSystemVtable.destroyStream = maDestroyStream;
    ma->base.vtable = &maAudioSystemVtable;
    return ma;
}
