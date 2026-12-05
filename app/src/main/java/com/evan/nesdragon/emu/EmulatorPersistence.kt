package com.evan.nesdragon.emu

import android.content.Context
import android.view.KeyEvent
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

class ControllerMapper(context: Context) {
    private val prefs = context.getSharedPreferences("nes_dragon_keymap", Context.MODE_PRIVATE)

    private val defaultBindings: Map<Int, Int> = mapOf(
        KeyEvent.KEYCODE_BUTTON_A to NesButtons.A,
        KeyEvent.KEYCODE_DPAD_CENTER to NesButtons.A,
        KeyEvent.KEYCODE_BUTTON_B to NesButtons.B,
        KeyEvent.KEYCODE_BUTTON_X to NesButtons.B,
        KeyEvent.KEYCODE_BUTTON_Y to NesButtons.A,
        KeyEvent.KEYCODE_BUTTON_L1 to NesButtons.B,
        KeyEvent.KEYCODE_BUTTON_R1 to NesButtons.A,
        KeyEvent.KEYCODE_BUTTON_SELECT to NesButtons.SELECT,
        KeyEvent.KEYCODE_BUTTON_START to NesButtons.START,
        KeyEvent.KEYCODE_MENU to NesButtons.START,
        KeyEvent.KEYCODE_DPAD_UP to NesButtons.UP,
        KeyEvent.KEYCODE_DPAD_DOWN to NesButtons.DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT to NesButtons.LEFT,
        KeyEvent.KEYCODE_DPAD_RIGHT to NesButtons.RIGHT
    )

    private val reverseKeyCodes: MutableMap<Int, Int> = mutableMapOf(
        NesButtons.A to KeyEvent.KEYCODE_BUTTON_A,
        NesButtons.B to KeyEvent.KEYCODE_BUTTON_B,
        NesButtons.SELECT to KeyEvent.KEYCODE_BUTTON_SELECT,
        NesButtons.START to KeyEvent.KEYCODE_BUTTON_START,
        NesButtons.UP to KeyEvent.KEYCODE_DPAD_UP,
        NesButtons.DOWN to KeyEvent.KEYCODE_DPAD_DOWN,
        NesButtons.LEFT to KeyEvent.KEYCODE_DPAD_LEFT,
        NesButtons.RIGHT to KeyEvent.KEYCODE_DPAD_RIGHT
    )

    init {
        loadSavedBindings()
    }

    private fun loadSavedBindings() {
        val nesButtons = listOf(
            NesButtons.UP, NesButtons.DOWN, NesButtons.LEFT, NesButtons.RIGHT,
            NesButtons.A, NesButtons.B, NesButtons.SELECT, NesButtons.START
        )
        for (btn in nesButtons) {
            val defaultKey = defaultKeyForNesButton(btn)
            val boundKey = prefs.getInt("nes_btn_$btn", defaultKey)
            reverseKeyCodes[btn] = boundKey
        }
    }

    private fun defaultKeyForNesButton(nesButton: Int): Int = when (nesButton) {
        NesButtons.A -> KeyEvent.KEYCODE_BUTTON_A
        NesButtons.B -> KeyEvent.KEYCODE_BUTTON_B
        NesButtons.SELECT -> KeyEvent.KEYCODE_BUTTON_SELECT
        NesButtons.START -> KeyEvent.KEYCODE_BUTTON_START
        NesButtons.UP -> KeyEvent.KEYCODE_DPAD_UP
        NesButtons.DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
        NesButtons.LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
        NesButtons.RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
        else -> KeyEvent.KEYCODE_BUTTON_A
    }

    fun getBoundKeyCode(nesButton: Int): Int =
        reverseKeyCodes[nesButton] ?: defaultKeyForNesButton(nesButton)

    fun bindKeyCode(nesButton: Int, androidKeyCode: Int) {
        reverseKeyCodes[nesButton] = androidKeyCode
        prefs.edit().putInt("nes_btn_$nesButton", androidKeyCode).apply()
    }

    fun resetDefaults() {
        prefs.edit().clear().apply()
        loadSavedBindings()
    }

    fun mapKeyEventToNesButton(keyCode: Int): Int {
        for ((nesBtn, boundKey) in reverseKeyCodes) {
            if (boundKey == keyCode) return nesBtn
        }
        return defaultBindings[keyCode] ?: 0
    }

    companion object {
        fun keyCodeLabel(keyCode: Int): String = when (keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> "LUNA A"
            KeyEvent.KEYCODE_BUTTON_B -> "LUNA B"
            KeyEvent.KEYCODE_BUTTON_X -> "LUNA X"
            KeyEvent.KEYCODE_BUTTON_Y -> "LUNA Y"
            KeyEvent.KEYCODE_BUTTON_L1 -> "LUNA LB"
            KeyEvent.KEYCODE_BUTTON_R1 -> "LUNA RB"
            KeyEvent.KEYCODE_BUTTON_L2 -> "LUNA LT"
            KeyEvent.KEYCODE_BUTTON_R2 -> "LUNA RT"
            KeyEvent.KEYCODE_BUTTON_START -> "LUNA MENU"
            KeyEvent.KEYCODE_BUTTON_SELECT -> "LUNA ACTION"
            KeyEvent.KEYCODE_DPAD_UP -> "D-PAD UP"
            KeyEvent.KEYCODE_DPAD_DOWN -> "D-PAD DOWN"
            KeyEvent.KEYCODE_DPAD_LEFT -> "D-PAD LEFT"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "D-PAD RIGHT"
            KeyEvent.KEYCODE_DPAD_CENTER -> "CENTER"
            else -> KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_")
        }
    }
}

object SaveStateManager {
    private fun stateFile(context: Context, romTitle: String, slot: Int): File {
        val dir = File(context.filesDir, "saves").apply { mkdirs() }
        val safeName = romTitle.lowercase().replace(Regex("[^a-z0-9_-]+"), "_")
        return File(dir, "${safeName}_slot$slot.ndr")
    }

    fun saveState(context: Context, romTitle: String, slot: Int, stateBytes: ByteArray): Boolean {
        return runCatching {
            stateFile(context, romTitle, slot).writeBytes(stateBytes)
            true
        }.getOrDefault(false)
    }

    fun loadState(context: Context, romTitle: String, slot: Int): ByteArray? {
        val file = stateFile(context, romTitle, slot)
        if (!file.exists()) return null
        return runCatching { file.readBytes() }.getOrNull()
    }

    fun hasSaveState(context: Context, romTitle: String, slot: Int): Boolean =
        stateFile(context, romTitle, slot).exists()

    fun encodeState(
        ram: ByteArray,
        prgRam: ByteArray,
        vram: ByteArray,
        paletteRam: ByteArray,
        oam: ByteArray,
        chrRom: ByteArray,
        cpuInts: IntArray,
        ppuInts: IntArray,
        mapperInts: IntArray
    ): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { dos ->
            dos.writeInt(0x4E445231)
            dos.writeInt(ram.size); dos.write(ram)
            dos.writeInt(prgRam.size); dos.write(prgRam)
            dos.writeInt(vram.size); dos.write(vram)
            dos.writeInt(paletteRam.size); dos.write(paletteRam)
            dos.writeInt(oam.size); dos.write(oam)
            dos.writeInt(chrRom.size); dos.write(chrRom)

            dos.writeInt(cpuInts.size)
            cpuInts.forEach { dos.writeInt(it) }

            dos.writeInt(ppuInts.size)
            ppuInts.forEach { dos.writeInt(it) }

            dos.writeInt(mapperInts.size)
            mapperInts.forEach { dos.writeInt(it) }
        }
        return out.toByteArray()
    }

    data class DecodedState(
        val ram: ByteArray,
        val prgRam: ByteArray,
        val vram: ByteArray,
        val paletteRam: ByteArray,
        val oam: ByteArray,
        val chrRom: ByteArray,
        val cpuInts: IntArray,
        val ppuInts: IntArray,
        val mapperInts: IntArray
    )

    fun decodeState(bytes: ByteArray): DecodedState? {
        return runCatching {
            DataInputStream(ByteArrayInputStream(bytes)).use { dis ->
                val magic = dis.readInt()
                if (magic != 0x4E445231) return null

                val ram = ByteArray(dis.readInt()).also { dis.readFully(it) }
                val prgRam = ByteArray(dis.readInt()).also { dis.readFully(it) }
                val vram = ByteArray(dis.readInt()).also { dis.readFully(it) }
                val paletteRam = ByteArray(dis.readInt()).also { dis.readFully(it) }
                val oam = ByteArray(dis.readInt()).also { dis.readFully(it) }
                val chrRom = ByteArray(dis.readInt()).also { dis.readFully(it) }

                val cpuInts = IntArray(dis.readInt()) { dis.readInt() }
                val ppuInts = IntArray(dis.readInt()) { dis.readInt() }
                val mapperInts = IntArray(dis.readInt()) { dis.readInt() }

                DecodedState(
                    ram = ram,
                    prgRam = prgRam,
                    vram = vram,
                    paletteRam = paletteRam,
                    oam = oam,
                    chrRom = chrRom,
                    cpuInts = cpuInts,
                    ppuInts = ppuInts,
                    mapperInts = mapperInts
                )
            }
        }.getOrNull()
    }
}
