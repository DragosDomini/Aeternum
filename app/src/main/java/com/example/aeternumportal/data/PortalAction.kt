package com.example.aeternumportal.data

import android.view.KeyEvent

enum class PortalAction(
    val id: String,
    val title: String,
    val description: String,
    val defaultKeyCode: Int
) {
    CONFIRM("action_confirm", "Confirm / Enter Portal", "Launch selected game or trigger primary action", KeyEvent.KEYCODE_BUTTON_A),
    BACK("action_back", "Back / Return / Cancel", "Close dialogs, return home, or exit back to Aeternum", KeyEvent.KEYCODE_BUTTON_B),
    INSPECT("action_inspect", "Inspect Game Card", "Open details dialog for the focused game", KeyEvent.KEYCODE_BUTTON_Y),
    LIBRARY_SHORTCUT("action_library", "Open Library", "Jump directly to the Steam Library tab", KeyEvent.KEYCODE_BUTTON_X),
    SETTINGS_SHORTCUT("action_settings", "Open Settings", "Jump directly to the Portal Settings tab", KeyEvent.KEYCODE_BUTTON_START),
    PREV_TAB("action_prev_tab", "Previous Tab (LB)", "Cycle left through console tabs", KeyEvent.KEYCODE_BUTTON_L1),
    NEXT_TAB("action_next_tab", "Next Tab (RB)", "Cycle right through console tabs", KeyEvent.KEYCODE_BUTTON_R1),
    JUMP_FIRST("action_jump_first", "Jump to First Game (LT)", "Quickly jump to the start of the hub carousel", KeyEvent.KEYCODE_BUTTON_L2),
    JUMP_LAST("action_jump_last", "Jump to Last Game (RT)", "Quickly jump to the end of the hub carousel", KeyEvent.KEYCODE_BUTTON_R2);

    companion object {
        fun fromKeyCode(keyCode: Int, customMap: Map<String, Int>): PortalAction? {
            // Check custom mappings first
            customMap.forEach { (actionId, mappedCode) ->
                if (mappedCode == keyCode) {
                    return entries.find { it.id == actionId }
                }
            }
            // Fall back to default keycodes
            return entries.find { it.defaultKeyCode == keyCode }
        }
    }
}
