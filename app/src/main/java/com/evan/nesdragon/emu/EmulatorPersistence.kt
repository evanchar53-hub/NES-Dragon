package com.evan.nesdragon.emu

import android.content.Context
import android.view.KeyEvent
import java.io.File

class ControllerMapper(context: Context) {

    private val prefs = context.getSharedPreferences("nes_dragon_controller_map", Context.MODE_PRIVATE)

    private val defaultBindings: Map<Int, Int> = mapOf(
        NesButtons.A to KeyEvent.KEYCODE_BUTTON_A,
        NesButtons.B to KeyEvent.KEYCODE_BUTTON_X,
        NesButtons.SELECT to KeyEvent.KEYCODE_BUTTON_SELECT,
        NesButtons.START to KeyEvent.KEYCODE_BUTTON_START,
        NesButtons.UP to KeyEvent.KEYCODE_DPAD_UP,
        NesButtons.DOWN to KeyEvent.KEYCODE_DPAD_DOWN,
        NesButtons.LEFT to KeyEvent.KEYCODE_DPAD_LEFT,
        NesButtons.RIGHT to KeyEvent.KEYCODE_DPAD_RIGHT
    )

    private val fallbackKeyToNesButton: Map<Int, Int> = mapOf(
        KeyEvent.KEYCODE_BUTTON_A to NesButtons.A,
        KeyEvent.KEYCODE_ENTER to NesButtons.A,
        KeyEvent.KEYCODE_DPAD_CENTER to NesButtons.A,
        KeyEvent.KEYCODE_BUTTON_X to NesButtons.B,
        KeyEvent.KEYCODE_BUTTON_Y to NesButtons.B,
        KeyEvent.KEYCODE_BUTTON_B to NesButtons.B,
        KeyEvent.KEYCODE_BUTTON_SELECT to NesButtons.SELECT,
        KeyEvent.KEYCODE_BUTTON_L1 to NesButtons.SELECT,
        KeyEvent.KEYCODE_BUTTON_START to NesButtons.START,
        KeyEvent.KEYCODE_BUTTON_R1 to NesButtons.START,
        KeyEvent.KEYCODE_DPAD_UP to NesButtons.UP,
        KeyEvent.KEYCODE_DPAD_DOWN to NesButtons.DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT to NesButtons.LEFT,
        KeyEvent.KEYCODE_DPAD_RIGHT to NesButtons.RIGHT
    )

    fun getBoundKeyCode(nesButton: Int): Int {
        val defaultCode = defaultBindings[nesButton] ?: KeyEvent.KEYCODE_UNKNOWN
        return prefs.getInt("btn_$nesButton", defaultCode)
    }

    fun bindKeyCode(nesButton: Int, androidKeyCode: Int) {
        if (androidKeyCode == KeyEvent.KEYCODE_UNKNOWN) return
        prefs.edit().putInt("btn_$nesButton", androidKeyCode).apply()
    }

    fun resetDefaults() {
        prefs.edit().clear().apply()
    }

    fun mapKeyEventToNesButton(keyCode: Int): Int {
        val orderedButtons = listOf(
            NesButtons.A,
            NesButtons.B,
            NesButtons.SELECT,
            NesButtons.START,
            NesButtons.UP,
            NesButtons.DOWN,
            NesButtons.LEFT,
            NesButtons.RIGHT
        )
        for (btn in orderedButtons) {
            if (getBoundKeyCode(btn) == keyCode) {
                return btn
            }
        }
        return fallbackKeyToNesButton[keyCode] ?: 0
    }

    companion object {
        fun keyCodeLabel(keyCode: Int): String {
            return when (keyCode) {
                KeyEvent.KEYCODE_BUTTON_A -> "BTN A"
                KeyEvent.KEYCODE_BUTTON_B -> "BTN B"
                KeyEvent.KEYCODE_BUTTON_X -> "BTN X"
                KeyEvent.KEYCODE_BUTTON_Y -> "BTN Y"
                KeyEvent.KEYCODE_BUTTON_L1 -> "LB / L1"
                KeyEvent.KEYCODE_BUTTON_R1 -> "RB / R1"
                KeyEvent.KEYCODE_BUTTON_L2 -> "LT / L2"
                KeyEvent.KEYCODE_BUTTON_R2 -> "RT / R2"
                KeyEvent.KEYCODE_BUTTON_THUMBL -> "L-STICK"
                KeyEvent.KEYCODE_BUTTON_THUMBR -> "R-STICK"
                KeyEvent.KEYCODE_BUTTON_START -> "MENU / START"
                KeyEvent.KEYCODE_BUTTON_SELECT -> "VIEW / SELECT"
                KeyEvent.KEYCODE_DPAD_UP -> "DPAD UP"
                KeyEvent.KEYCODE_DPAD_DOWN -> "DPAD DOWN"
                KeyEvent.KEYCODE_DPAD_LEFT -> "DPAD LEFT"
                KeyEvent.KEYCODE_DPAD_RIGHT -> "DPAD RIGHT"
                KeyEvent.KEYCODE_DPAD_CENTER -> "CENTER"
                KeyEvent.KEYCODE_ENTER -> "ENTER"
                else -> KeyEvent.keyCodeToString(keyCode)
                    .removePrefix("KEYCODE_")
                    .replace('_', ' ')
            }
        }
    }
}

object SaveStateManager {

    private fun slotFile(context: Context, romTitle: String, slot: Int): File {
        val safeName = romTitle
            .lowercase()
            .replace(Regex("[^a-z0-9._-]"), "_")
            .take(80)
        val dir = File(context.filesDir, "savestates")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return File(dir, "${safeName}_slot$slot.sav")
    }

    fun hasSaveState(context: Context, romTitle: String, slot: Int): Boolean {
        val file = slotFile(context, romTitle, slot)
        return file.exists() && file.length() > 0L
    }

    fun saveState(context: Context, romTitle: String, slot: Int, stateBytes: ByteArray): Boolean {
        if (stateBytes.isEmpty()) return false
        return runCatching {
            val target = slotFile(context, romTitle, slot)
            target.writeBytes(stateBytes)
            true
        }.getOrDefault(false)
    }

    fun loadState(context: Context, romTitle: String, slot: Int): ByteArray? {
        val target = slotFile(context, romTitle, slot)
        if (!target.exists() || target.length() == 0L) return null
        return runCatching {
            target.readBytes()
        }.getOrNull()
    }

    fun deleteState(context: Context, romTitle: String, slot: Int): Boolean {
        val target = slotFile(context, romTitle, slot)
        return !target.exists() || target.delete()
    }
}
