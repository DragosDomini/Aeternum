#include "wad_loader.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <android/log.h>

#define LOG_TAG "ButterscotchWAD"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static uint32_t read_u32_le(const uint8_t* p) {
    return (uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24);
}

static int32_t read_i32_le(const uint8_t* p) {
    return (int32_t)read_u32_le(p);
}

static uint16_t read_u16_le(const uint8_t* p) {
    return (uint16_t)p[0] | ((uint16_t)p[1] << 8);
}

const BSWadChunk* bs_wad_find_chunk(const BSWadFile* wad, const char* chunk_name) {
    if (!wad || !wad->is_loaded) return NULL;
    for (uint32_t i = 0; i < wad->chunk_count; ++i) {
        if (strncmp(wad->chunks[i].name, chunk_name, 4) == 0) {
            return &wad->chunks[i];
        }
    }
    return NULL;
}

const char* bs_wad_get_string(const BSWadFile* wad, uint32_t offset) {
    if (!wad || !wad->raw_data || offset >= wad->file_size) {
        return "";
    }
    // In GM WAD STRG chunks, offset points to string length (uint32) followed by UTF-8 chars
    if (offset + 4 <= wad->file_size) {
        uint32_t len = read_u32_le(wad->raw_data + offset);
        if (offset + 4 + len <= wad->file_size) {
            return (const char*)(wad->raw_data + offset + 4);
        }
    }
    return (const char*)(wad->raw_data + offset);
}

static void parse_gen8(BSWadFile* wad, const BSWadChunk* chunk) {
    if (!wad || !chunk || chunk->size < 68) return;
    const uint8_t* p = wad->raw_data + chunk->offset;

    wad->gen8.disable_debug = p[0];
    wad->gen8.format_id = p[1];
    wad->bytecode_version = p[1];
    wad->gen8.unknown = read_u16_le(p + 2);
    wad->gen8.filename_offset = read_u32_le(p + 4);
    wad->gen8.config_offset = read_u32_le(p + 8);
    wad->gen8.last_obj_offset = read_u32_le(p + 12);
    wad->gen8.last_tile_offset = read_u32_le(p + 16);
    wad->gen8.game_id = read_u32_le(p + 20);
    wad->gen8.directx_flags = read_u32_le(p + 24);
    wad->gen8.game_name_offset = read_u32_le(p + 28);
    wad->gen8.major = read_u32_le(p + 32);
    wad->gen8.minor = read_u32_le(p + 36);
    wad->gen8.release = read_u32_le(p + 40);
    wad->gen8.build = read_u32_le(p + 44);
    wad->gen8.default_width = read_u32_le(p + 48);
    wad->gen8.default_height = read_u32_le(p + 52);
    wad->gen8.info_flags = read_u32_le(p + 56);

    const char* gname = bs_wad_get_string(wad, wad->gen8.game_name_offset);
    if (gname && gname[0] != '\0') {
        strncpy(wad->game_name, gname, sizeof(wad->game_name) - 1);
        wad->game_name[sizeof(wad->game_name) - 1] = '\0';
    } else {
        snprintf(wad->game_name, sizeof(wad->game_name), "GMGame_%08X", wad->gen8.game_id);
    }

    // Room count is located towards the end of GEN8
    if (chunk->size >= 80) {
        // Read room list pointer offset / count
        wad->gen8.room_count = read_u32_le(p + 68);
    } else {
        wad->gen8.room_count = 1;
    }
    wad->gen8.room_speed = 30; // Standard GameMaker default

    LOGI("GEN8 Parsed: Game='%s', GameID=%u, BytecodeVersion=%u, Resolution=%ux%u, Rooms=%u",
         wad->game_name, wad->gen8.game_id, wad->bytecode_version,
         wad->gen8.default_width, wad->gen8.default_height, wad->gen8.room_count);
}

static void parse_sprites(BSWadFile* wad, const BSWadChunk* chunk) {
    if (!wad || !chunk || chunk->size < 4) return;
    const uint8_t* p = wad->raw_data + chunk->offset;
    uint32_t count = read_u32_le(p);

    if (count > MAX_SPRITES) count = MAX_SPRITES;
    wad->sprite_count = count;
    wad->sprites = (BSSpriteDef*)calloc(count, sizeof(BSSpriteDef));
    if (!wad->sprites) return;

    for (uint32_t i = 0; i < count; ++i) {
        uint32_t ptr_offset = chunk->offset + 4 + (i * 4);
        if (ptr_offset + 4 > chunk->offset + chunk->size) break;
        uint32_t sprt_offset = read_u32_le(wad->raw_data + ptr_offset);

        if (sprt_offset + 44 <= wad->file_size) {
            const uint8_t* sp = wad->raw_data + sprt_offset;
            uint32_t name_off = read_u32_le(sp);
            const char* sname = bs_wad_get_string(wad, name_off);
            if (sname) {
                strncpy(wad->sprites[i].name, sname, sizeof(wad->sprites[i].name) - 1);
            }
            wad->sprites[i].width = read_u32_le(sp + 4);
            wad->sprites[i].height = read_u32_le(sp + 8);
            wad->sprites[i].origin_x = read_i32_le(sp + 32);
            wad->sprites[i].origin_y = read_i32_le(sp + 36);
            wad->sprites[i].subimage_count = read_u32_le(sp + 40);
        }
    }
    LOGI("Parsed %u sprites from SPRT chunk", wad->sprite_count);
}

static void parse_objects(BSWadFile* wad, const BSWadChunk* chunk) {
    if (!wad || !chunk || chunk->size < 4) return;
    const uint8_t* p = wad->raw_data + chunk->offset;
    uint32_t count = read_u32_le(p);

    if (count > MAX_OBJECTS) count = MAX_OBJECTS;
    wad->object_count = count;
    wad->objects = (BSObjectDef*)calloc(count, sizeof(BSObjectDef));
    if (!wad->objects) return;

    for (uint32_t i = 0; i < count; ++i) {
        uint32_t ptr_offset = chunk->offset + 4 + (i * 4);
        if (ptr_offset + 4 > chunk->offset + chunk->size) break;
        uint32_t obj_offset = read_u32_le(wad->raw_data + ptr_offset);

        if (obj_offset + 36 <= wad->file_size) {
            const uint8_t* op = wad->raw_data + obj_offset;
            uint32_t name_off = read_u32_le(op);
            const char* oname = bs_wad_get_string(wad, name_off);
            if (oname) {
                strncpy(wad->objects[i].name, oname, sizeof(wad->objects[i].name) - 1);
            }
            wad->objects[i].sprite_index = read_i32_le(op + 4);
            wad->objects[i].solid = (read_u32_le(op + 8) != 0);
            wad->objects[i].visible = (read_u32_le(op + 12) != 0);
            wad->objects[i].depth = read_i32_le(op + 16);
            wad->objects[i].persistent = (read_u32_le(op + 20) != 0);
            wad->objects[i].parent_index = read_i32_le(op + 24);
            wad->objects[i].mask_index = read_i32_le(op + 28);
        }
    }
    LOGI("Parsed %u objects from OBJT chunk", wad->object_count);
}

static void parse_rooms(BSWadFile* wad, const BSWadChunk* chunk) {
    if (!wad || !chunk || chunk->size < 4) return;
    const uint8_t* p = wad->raw_data + chunk->offset;
    uint32_t count = read_u32_le(p);

    if (count > MAX_ROOMS) count = MAX_ROOMS;
    wad->room_count = count;
    wad->rooms = (BSRoomDef*)calloc(count, sizeof(BSRoomDef));
    if (!wad->rooms) return;

    for (uint32_t i = 0; i < count; ++i) {
        uint32_t ptr_offset = chunk->offset + 4 + (i * 4);
        if (ptr_offset + 4 > chunk->offset + chunk->size) break;
        uint32_t room_offset = read_u32_le(wad->raw_data + ptr_offset);

        if (room_offset + 40 <= wad->file_size) {
            const uint8_t* rp = wad->raw_data + room_offset;
            uint32_t name_off = read_u32_le(rp);
            const char* rname = bs_wad_get_string(wad, name_off);
            if (rname) {
                strncpy(wad->rooms[i].name, rname, sizeof(wad->rooms[i].name) - 1);
            }
            wad->rooms[i].width = read_u32_le(rp + 8);
            wad->rooms[i].height = read_u32_le(rp + 12);
            wad->rooms[i].speed = read_u32_le(rp + 16);
            wad->rooms[i].persistent = (read_u32_le(rp + 20) != 0);
            wad->rooms[i].background_color = read_u32_le(rp + 24);
            wad->rooms[i].draw_background_color = (read_u32_le(rp + 28) != 0);

            // Instances pointer offset
            uint32_t inst_ptr_offset = read_u32_le(rp + 36);
            if (inst_ptr_offset > 0 && inst_ptr_offset + 4 <= wad->file_size) {
                uint32_t inst_count = read_u32_le(wad->raw_data + inst_ptr_offset);
                if (inst_count > MAX_ROOM_INSTANCES) inst_count = MAX_ROOM_INSTANCES;
                wad->rooms[i].instance_count = inst_count;
                wad->rooms[i].instances = (BSRoomInstanceDef*)calloc(inst_count, sizeof(BSRoomInstanceDef));

                for (uint32_t j = 0; j < inst_count; ++j) {
                    uint32_t inst_off = inst_ptr_offset + 4 + (j * 32);
                    if (inst_off + 32 <= wad->file_size) {
                        const uint8_t* ip = wad->raw_data + inst_off;
                        wad->rooms[i].instances[j].x = read_i32_le(ip);
                        wad->rooms[i].instances[j].y = read_i32_le(ip + 4);
                        wad->rooms[i].instances[j].object_index = read_i32_le(ip + 8);
                        wad->rooms[i].instances[j].id = read_i32_le(ip + 12);
                    }
                }
            }
        }
    }
    LOGI("Parsed %u rooms from ROOM chunk", wad->room_count);
}

static void parse_codes(BSWadFile* wad, const BSWadChunk* chunk) {
    if (!wad || !chunk || chunk->size < 4) return;
    const uint8_t* p = wad->raw_data + chunk->offset;
    uint32_t count = read_u32_le(p);

    if (count > MAX_CODES) count = MAX_CODES;
    wad->code_count = count;
    wad->codes = (BSCodeDef*)calloc(count, sizeof(BSCodeDef));
    if (!wad->codes) return;

    for (uint32_t i = 0; i < count; ++i) {
        uint32_t ptr_offset = chunk->offset + 4 + (i * 4);
        if (ptr_offset + 4 > chunk->offset + chunk->size) break;
        uint32_t code_offset = read_u32_le(wad->raw_data + ptr_offset);

        if (code_offset + 12 <= wad->file_size) {
            const uint8_t* cp = wad->raw_data + code_offset;
            uint32_t name_off = read_u32_le(cp);
            const char* cname = bs_wad_get_string(wad, name_off);
            if (cname) {
                strncpy(wad->codes[i].name, cname, sizeof(wad->codes[i].name) - 1);
            }
            wad->codes[i].code_length = read_u32_le(cp + 4);
            wad->codes[i].code_offset = code_offset + 12;
        }
    }
    LOGI("Parsed %u bytecode blocks from CODE chunk", wad->code_count);
}

bool bs_wad_open(BSWadFile* wad, const char* file_path) {
    if (!wad || !file_path) return false;
    memset(wad, 0, sizeof(BSWadFile));

    char resolved_path[1024];
    strncpy(resolved_path, file_path, sizeof(resolved_path) - 1);
    resolved_path[sizeof(resolved_path) - 1] = '\0';

    FILE* f = fopen(resolved_path, "rb");
    if (!f) {
        // Try searching inside directory if path was a directory or staged root
        const char* candidates[] = { "data.win", "game.unx", "game.droid", "game.ios" };
        for (int i = 0; i < 4; ++i) {
            snprintf(resolved_path, sizeof(resolved_path), "%s/%s", file_path, candidates[i]);
            f = fopen(resolved_path, "rb");
            if (f) {
                LOGI("Discovered GameMaker data container: %s", resolved_path);
                break;
            }
        }
    }

    if (!f) {
        LOGE("Failed to open WAD file: %s", file_path);
        return false;
    }

    fseek(f, 0, SEEK_END);
    long size = ftell(f);
    fseek(f, 0, SEEK_SET);

    if (size < 16) {
        LOGE("WAD file is too small (%ld bytes)", size);
        fclose(f);
        return false;
    }

    wad->raw_data = (uint8_t*)malloc(size);
    if (!wad->raw_data) {
        LOGE("Out of memory allocating %ld bytes for WAD", size);
        fclose(f);
        return false;
    }

    size_t read_bytes = fread(wad->raw_data, 1, size, f);
    fclose(f);

    if (read_bytes != (size_t)size) {
        LOGE("Short read: requested %ld, got %zu", size, read_bytes);
        free(wad->raw_data);
        wad->raw_data = NULL;
        return false;
    }

    wad->file_size = (size_t)size;

    // Verify FORM header
    if (memcmp(wad->raw_data, "FORM", 4) != 0) {
        LOGE("Invalid WAD container: missing 'FORM' signature");
        free(wad->raw_data);
        wad->raw_data = NULL;
        return false;
    }

    uint32_t form_size = read_u32_le(wad->raw_data + 4);
    LOGI("Valid GameMaker FORM container verified (content size=%u, total=%ld)", form_size, size);

    // Scan chunks
    size_t offset = 8;
    wad->chunk_count = 0;
    while (offset + 8 <= wad->file_size && offset < form_size + 8 && wad->chunk_count < MAX_CHUNKS) {
        char chunk_id[5] = {0};
        memcpy(chunk_id, wad->raw_data + offset, 4);
        uint32_t chunk_len = read_u32_le(wad->raw_data + offset + 4);

        memcpy(wad->chunks[wad->chunk_count].name, chunk_id, 4);
        wad->chunks[wad->chunk_count].name[4] = '\0';
        wad->chunks[wad->chunk_count].offset = (uint32_t)(offset + 8);
        wad->chunks[wad->chunk_count].size = chunk_len;

        LOGI("Found WAD chunk: [%s] offset=%u, size=%u",
             wad->chunks[wad->chunk_count].name,
             wad->chunks[wad->chunk_count].offset,
             wad->chunks[wad->chunk_count].size);

        wad->chunk_count++;
        offset += 8 + chunk_len;
    }

    // Set loaded flag so lookup helpers function
    wad->is_loaded = true;

    // Parse STRG first so string offsets can be resolved
    const BSWadChunk* strg_chunk = bs_wad_find_chunk(wad, "STRG");
    if (strg_chunk) {
        wad->string_chunk_offset = strg_chunk->offset;
        wad->string_count = read_u32_le(wad->raw_data + strg_chunk->offset);
        LOGI("Found STRG chunk with %u strings", wad->string_count);
    }

    // Parse GEN8
    const BSWadChunk* gen8_chunk = bs_wad_find_chunk(wad, "GEN8");
    if (gen8_chunk) {
        parse_gen8(wad, gen8_chunk);
    }

    // Parse SPRT
    const BSWadChunk* sprt_chunk = bs_wad_find_chunk(wad, "SPRT");
    if (sprt_chunk) {
        parse_sprites(wad, sprt_chunk);
    }

    // Parse OBJT
    const BSWadChunk* objt_chunk = bs_wad_find_chunk(wad, "OBJT");
    if (objt_chunk) {
        parse_objects(wad, objt_chunk);
    }

    // Parse ROOM
    const BSWadChunk* room_chunk = bs_wad_find_chunk(wad, "ROOM");
    if (room_chunk) {
        parse_rooms(wad, room_chunk);
    }

    // Parse CODE
    const BSWadChunk* code_chunk = bs_wad_find_chunk(wad, "CODE");
    if (code_chunk) {
        parse_codes(wad, code_chunk);
    }

    return true;
}

void bs_wad_close(BSWadFile* wad) {
    if (!wad) return;

    if (wad->sprites) {
        free(wad->sprites);
        wad->sprites = NULL;
    }

    if (wad->objects) {
        free(wad->objects);
        wad->objects = NULL;
    }

    if (wad->rooms) {
        for (uint32_t i = 0; i < wad->room_count; ++i) {
            if (wad->rooms[i].instances) {
                free(wad->rooms[i].instances);
                wad->rooms[i].instances = NULL;
            }
        }
        free(wad->rooms);
        wad->rooms = NULL;
    }

    if (wad->codes) {
        free(wad->codes);
        wad->codes = NULL;
    }

    if (wad->raw_data) {
        free(wad->raw_data);
        wad->raw_data = NULL;
    }

    wad->is_loaded = false;
    wad->file_size = 0;
    wad->chunk_count = 0;
    LOGI("BSWadFile closed and memory freed");
}
