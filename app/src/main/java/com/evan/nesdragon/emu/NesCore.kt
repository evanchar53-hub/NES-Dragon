package com.evan.nesdragon.emu

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object NesButtons {
    const val A = 1 shl 0
    const val B = 1 shl 1
    const val SELECT = 1 shl 2
    const val START = 1 shl 3
    const val UP = 1 shl 4
    const val DOWN = 1 shl 5
    const val LEFT = 1 shl 6
    const val RIGHT = 1 shl 7
}

class NesCore {

    companion object {
        const val SCREEN_WIDTH = 256
        const val SCREEN_HEIGHT = 240
        const val AUDIO_SAMPLE_RATE = 44100
        const val SAMPLES_PER_FRAME = AUDIO_SAMPLE_RATE / 60

        private const val STATE_MAGIC = 0x4E455344 // "NESD"
        private const val STATE_VERSION = 1

        private val NES_PALETTE = intArrayOf(
            0xFF666666.toInt(), 0xFF002A88.toInt(), 0xFF1412A7.toInt(), 0xFF3B00A4.toInt(),
            0xFF5C007E.toInt(), 0xFF6E0040.toInt(), 0xFF6C0600.toInt(), 0xFF561D00.toInt(),
            0xFF333500.toInt(), 0xFF0B4800.toInt(), 0xFF005200.toInt(), 0xFF004F08.toInt(),
            0xFF00404D.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt(),
            0xFFADADAD.toInt(), 0xFF155FD9.toInt(), 0xFF4240FF.toInt(), 0xFF7527FE.toInt(),
            0xFFA01ACC.toInt(), 0xFFB71E7B.toInt(), 0xFFB53120.toInt(), 0xFF994E00.toInt(),
            0xFF6B6D00.toInt(), 0xFF388700.toInt(), 0xFF0C9300.toInt(), 0xFF008F32.toInt(),
            0xFF007C8D.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt(),
            0xFFFFFFFF.toInt(), 0xFF64B0FF.toInt(), 0xFF9290FF.toInt(), 0xFFC676FF.toInt(),
            0xFFF36AFF.toInt(), 0xFFFE6ECC.toInt(), 0xFFFE8170.toInt(), 0xFFEA9E22.toInt(),
            0xFFBCBE00.toInt(), 0xFF88D800.toInt(), 0xFF5CE430.toInt(), 0xFF45E082.toInt(),
            0xFF48CDDE.toInt(), 0xFF4F4F4F.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt(),
            0xFFC0DFFF.toInt(), 0xFFA6D2FF.toInt(), 0xFFB8C6FF.toInt(), 0xFFD0B8FF.toInt(),
            0xFFE6B2FF.toInt(), 0xFFF4B4EC.toInt(), 0xFFF6BEB8.toInt(), 0xFFECD096.toInt(),
            0xFFD6DE7B.toInt(), 0xFFBCE878.toInt(), 0xFFA6EE95.toInt(), 0xFF9CECC0.toInt(),
            0xFFA0E4E8.toInt(), 0xFFA0A0A0.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt()
        )

        private val LENGTH_TABLE = intArrayOf(
            10, 254, 20, 2, 40, 4, 80, 6, 160, 8, 60, 10, 14, 12, 26, 14,
            12, 16, 24, 18, 48, 20, 96, 22, 192, 24, 72, 26, 16, 28, 32, 30
        )
    }

    val frameBuffer = IntArray(SCREEN_WIDTH * SCREEN_HEIGHT) { 0xFF000000.toInt() }
    val audioBuffer = ShortArray(SAMPLES_PER_FRAME)

    private var romLoaded = false
    private var prgRom = ByteArray(0)
    private var chrRom = ByteArray(8192)
    private var chrIsRam = false
    private var mapperId = 0
    private var mirrorMode = 0 // 0 = horizontal, 1 = vertical, 2 = single0, 3 = single1, 4 = four

    // 6502 CPU registers & RAM
    private val ram = ByteArray(0x0800)
    private val prgRam = ByteArray(0x2000)
    private var pc = 0x8000
    private var sp = 0xFD
    private var a = 0
    private var x = 0
    private var y = 0
    private var status = 0x24
    private var cpuCycles = 0
    private var nmiPending = false
    private var irqPending = false

    // Controllers
    private var controller1State = 0
    private var controller1Shift = 0
    private var controllerStrobe = false

    // PPU state
    private val vram = ByteArray(0x1000)
    private val paletteRam = ByteArray(32)
    private val oam = ByteArray(256)
    private var oamAddr = 0

    private var ppuCtrl = 0
    private var ppuMask = 0
    private var ppuStatus = 0
    private var vramAddr = 0
    private var tempAddr = 0
    private var fineX = 0
    private var writeToggle = false
    private var ppuDataBuffer = 0

    private var scanline = 0
    private var cycle = 0
    private var frameCounter = 0

    // Mapper 1 (MMC1) state
    private var mmc1ShiftReg = 0x10
    private var mmc1ShiftCount = 0
    private var mmc1Control = 0x0C
    private var mmc1ChrBank0 = 0
    private var mmc1ChrBank1 = 0
    private var mmc1PrgBank = 0

    // Mapper 3 (CNROM) state
    private var cnromChrBank = 0

    // Mapper 4 (MMC3) state
    private var mmc3BankSelect = 0
    private val mmc3Banks = IntArray(8)
    private var mmc3Mirroring = 0
    private var mmc3PrgRamProtect = 0x80
    private var mmc3IrqLatch = 0
    private var mmc3IrqCounter = 0
    private var mmc3IrqReload = false
    private var mmc3IrqEnabled = false
    private var prevA12 = 0

    // Mapper 64 (Tengen RAMBO-1) state
    private var ramboBankSelect = 0
    private val ramboRegs = IntArray(16)
    private var ramboIrqLatch = 0
    private var ramboIrqCounter = 0
    private var ramboIrqReload = false
    private var ramboIrqEnabled = false
    private var ramboIrqCycleMode = false

    // APU state (Pulse 1, Pulse 2, Triangle, Noise)
    private val apuRegs = ByteArray(24)
    private var pulse1Phase = 0.0
    private var pulse2Phase = 0.0
    private var triPhase = 0.0
    private var noiseLfsr = 0x7FFF
    private var noisePhase = 0.0
    private var noiseSample = 0.0

    private var pulse1Len = 0
    private var pulse2Len = 0
    private var triLen = 0
    private var noiseLen = 0
    private var triLinearCounter = 0
    private var triLinearReload = false
    private var pulse1EnvDiv = 0
    private var pulse1EnvDecay = 15
    private var pulse1EnvStart = false
    private var pulse2EnvDiv = 0
    private var pulse2EnvDecay = 15
    private var pulse2EnvStart = false
    private var noiseEnvDiv = 0
    private var noiseEnvDecay = 15
    private var noiseEnvStart = false
    private var apuQuarterFrameAcc = 0

    fun loadRom(bytes: ByteArray): Boolean {
        if (bytes.size < 16) return false
        if (bytes[0] != 'N'.code.toByte() ||
            bytes[1] != 'E'.code.toByte() ||
            bytes[2] != 'S'.code.toByte() ||
            bytes[3] != 0x1A.toByte()
        ) {
            return false
        }

        val prgBanks = bytes[4].toInt() and 0xFF
        val chrBanks = bytes[5].toInt() and 0xFF
        val flags6 = bytes[6].toInt() and 0xFF
        val flags7 = bytes[7].toInt() and 0xFF

        val hasTrainer = (flags6 and 0x04) != 0
        val fourScreen = (flags6 and 0x08) != 0
        mirrorMode = if (fourScreen) 4 else if ((flags6 and 0x01) != 0) 1 else 0
        mapperId = (flags7 and 0xF0) or ((flags6 ushr 4) and 0x0F)

        val prgSize = prgBanks * 16384
        val chrSize = chrBanks * 8192
        val headerAndTrainer = 16 + if (hasTrainer) 512 else 0

        if (prgSize == 0 || bytes.size < headerAndTrainer + prgSize) return false

        prgRom = bytes.copyOfRange(headerAndTrainer, headerAndTrainer + prgSize)
        if (chrSize > 0 && bytes.size >= headerAndTrainer + prgSize + chrSize) {
            chrRom = bytes.copyOfRange(headerAndTrainer + prgSize, headerAndTrainer + prgSize + chrSize)
            chrIsRam = false
        } else {
            chrRom = ByteArray(8192)
            chrIsRam = true
        }

        resetState()
        romLoaded = true
        return true
    }

    fun setButtons(mask: Int) {
        controller1State = mask
    }

    fun stepFrame() {
        if (!romLoaded) {
            frameBuffer.fill(0xFF000000.toInt())
            audioBuffer.fill(0)
            return
        }

        val sampleStepCycles = (29780.0 / SAMPLES_PER_FRAME).coerceAtLeast(1.0)
        var audioAcc = 0.0
        var sampleIdx = 0

        for (line in 0 until 262) {
            scanline = line

            if (scanline == 241) {
                ppuStatus = ppuStatus or 0x80
                if ((ppuCtrl and 0x80) != 0) {
                    nmiPending = true
                }
            } else if (scanline == 261) {
                ppuStatus = ppuStatus and 0x1F
                if (renderingEnabled()) {
                    vramAddr = tempAddr
                }
            }

            if (mapperId == 4 && renderingEnabled() && scanline in 0..239) {
                clockMmc3ScanlineCounter()
            }
            if (mapperId == 64 && renderingEnabled() && !ramboIrqCycleMode && scanline in 0..239) {
                clockRamboScanlineCounter()
            }

            val lineCycles = if (scanline % 3 == 0) 114 else 113
            for (c in 0 until lineCycles) {
                cycle = c
                stepCpuInstruction()

                audioAcc += 1.0
                while (audioAcc >= sampleStepCycles && sampleIdx < SAMPLES_PER_FRAME) {
                    audioAcc -= sampleStepCycles
                    audioBuffer[sampleIdx++] = renderAudioSample()
                }
            }

            if (scanline in 0..239) {
                renderScanline(scanline)
                if (renderingEnabled()) {
                    vramAddr = (vramAddr and 0xFBE0) or (tempAddr and 0x041F)
                }
            }

            apuQuarterFrameAcc += 4
            if (apuQuarterFrameAcc >= 262) {
                apuQuarterFrameAcc -= 262
                clockApuQuarterFrame()
                if ((scanline and 0x01) == 0) {
                    clockApuHalfFrame()
                }
            }
        }

        while (sampleIdx < SAMPLES_PER_FRAME) {
            audioBuffer[sampleIdx++] = renderAudioSample()
        }

        frameCounter++
    }

    private fun renderingEnabled(): Boolean = (ppuMask and 0x18) != 0

    private fun resetState() {
        ram.fill(0)
        prgRam.fill(0)
        vram.fill(0)
        paletteRam.fill(0)
        oam.fill(0)
        apuRegs.fill(0)

        oamAddr = 0
        ppuCtrl = 0
        ppuMask = 0
        ppuStatus = 0
        vramAddr = 0
        tempAddr = 0
        fineX = 0
        writeToggle = false
        ppuDataBuffer = 0
        scanline = 0
        cycle = 0
        nmiPending = false
        irqPending = false

        mmc1ShiftReg = 0x10
        mmc1ShiftCount = 0
        mmc1Control = 0x0C
        mmc1ChrBank0 = 0
        mmc1ChrBank1 = 0
        mmc1PrgBank = 0

        cnromChrBank = 0

        mmc3BankSelect = 0
        mmc3Banks.fill(0)
        val num8kBanks = max(1, prgRom.size / 8192)
        mmc3Banks[6] = 0
        mmc3Banks[7] = max(0, num8kBanks - 2)
        mmc3Mirroring = 0
        mmc3PrgRamProtect = 0x80
        mmc3IrqLatch = 0
        mmc3IrqCounter = 0
        mmc3IrqReload = false
        mmc3IrqEnabled = false
        prevA12 = 0

        ramboBankSelect = 0
        ramboRegs.fill(0)
        ramboIrqLatch = 0
        ramboIrqCounter = 0
        ramboIrqReload = false
        ramboIrqEnabled = false
        ramboIrqCycleMode = false

        pulse1Len = 0
        pulse2Len = 0
        triLen = 0
        noiseLen = 0
        triLinearCounter = 0
        triLinearReload = false
        pulse1EnvDiv = 0
        pulse1EnvDecay = 15
        pulse1EnvStart = false
        pulse2EnvDiv = 0
        pulse2EnvDecay = 15
        pulse2EnvStart = false
        noiseEnvDiv = 0
        noiseEnvDecay = 15
        noiseEnvStart = false
        apuQuarterFrameAcc = 0

        sp = 0xFD
        a = 0
        x = 0
        y = 0
        status = 0x24
        pc = readCpu16(0xFFFC)
    }

    private fun readCpu(addr: Int): Int {
        val a16 = addr and 0xFFFF
        return when {
            a16 < 0x2000 -> ram[a16 and 0x07FF].toInt() and 0xFF
            a16 < 0x4000 -> readPpuRegister(0x2000 + (a16 and 0x07))
            a16 == 0x4015 -> readApuStatus()
            a16 == 0x4016 -> readController1()
            a16 == 0x4017 -> 0
            a16 in 0x6000..0x7FFF -> prgRam[a16 - 0x6000].toInt() and 0xFF
            a16 >= 0x8000 -> readPrg(a16)
            else -> 0
        }
    }

    private fun writeCpu(addr: Int, value: Int) {
        val a16 = addr and 0xFFFF
        val v = value and 0xFF
        when {
            a16 < 0x2000 -> ram[a16 and 0x07FF] = v.toByte()
            a16 < 0x4000 -> writePpuRegister(0x2000 + (a16 and 0x07), v)
            a16 == 0x4014 -> performOamDma(v)
            a16 in 0x4000..0x4017 -> {
                if (a16 == 0x4016) {
                    val strobe = (v and 0x01) != 0
                    if (controllerStrobe && !strobe) {
                        controller1Shift = controller1State
                    }
                    controllerStrobe = strobe
                } else {
                    apuRegs[a16 - 0x4000] = v.toByte()
                    when (a16) {
                        0x4003 -> {
                            pulse1Phase = 0.0
                            pulse1EnvStart = true
                            if ((apuRegs[0x15].toInt() and 0x01) != 0) {
                                pulse1Len = LENGTH_TABLE[(v ushr 3) and 0x1F]
                            }
                        }
                        0x4007 -> {
                            pulse2Phase = 0.0
                            pulse2EnvStart = true
                            if ((apuRegs[0x15].toInt() and 0x02) != 0) {
                                pulse2Len = LENGTH_TABLE[(v ushr 3) and 0x1F]
                            }
                        }
                        0x4008 -> {
                            triLinearCounter = v and 0x7F
                        }
                        0x400B -> {
                            triPhase = 0.0
                            triLinearReload = true
                            if ((apuRegs[0x15].toInt() and 0x04) != 0) {
                                triLen = LENGTH_TABLE[(v ushr 3) and 0x1F]
                            }
                        }
                        0x400F -> {
                            noiseEnvStart = true
                            if ((apuRegs[0x15].toInt() and 0x08) != 0) {
                                noiseLen = LENGTH_TABLE[(v ushr 3) and 0x1F]
                            }
                        }
                        0x4015 -> {
                            if ((v and 0x01) == 0) pulse1Len = 0
                            if ((v and 0x02) == 0) pulse2Len = 0
                            if ((v and 0x04) == 0) triLen = 0
                            if ((v and 0x08) == 0) noiseLen = 0
                        }
                    }
                }
            }
            a16 in 0x6000..0x7FFF -> {
                if (mapperId != 4 || (mmc3PrgRamProtect and 0x80) != 0) {
                    prgRam[a16 - 0x6000] = v.toByte()
                }
            }
            a16 >= 0x8000 -> writeMapper(a16, v)
        }
    }

    private fun readCpu16(addr: Int): Int {
        val lo = readCpu(addr)
        val hi = readCpu((addr + 1) and 0xFFFF)
        return (hi shl 8) or lo
    }

    private fun readController1(): Int {
        if (controllerStrobe) {
            return (controller1State and 0x01) or 0x40
        }
        val bit = controller1Shift and 0x01
        controller1Shift = controller1Shift ushr 1
        return bit or 0x40
    }

    private fun performOamDma(page: Int) {
        val base = page shl 8
        for (i in 0 until 256) {
            oam[(oamAddr + i) and 0xFF] = readCpu(base + i).toByte()
        }
        cpuCycles += 513
    }

    private fun readPrg(addr: Int): Int {
        if (prgRom.isEmpty()) return 0
        val offset = when (mapperId) {
            0, 3 -> {
                if (prgRom.size <= 16384) {
                    (addr - 0x8000) and 0x3FFF
                } else {
                    (addr - 0x8000) and 0x7FFF
                }
            }
            1 -> mapMmc1PrgOffset(addr)
            4 -> mapMmc3PrgOffset(addr)
            64 -> mapRamboPrgOffset(addr)
            else -> (addr - 0x8000) % prgRom.size
        }
        return prgRom[Math.floorMod(offset, prgRom.size)].toInt() and 0xFF
    }

    private fun mapMmc1PrgOffset(addr: Int): Int {
        val bankSize = 16384
        val totalBanks = max(1, prgRom.size / bankSize)
        val mode = (mmc1Control ushr 2) and 0x03
        val bank = mmc1PrgBank and 0x0F
        return when (mode) {
            0, 1 -> {
                val b32 = ((bank ushr 1) % max(1, totalBanks / 2)) * 2
                b32 * bankSize + (addr - 0x8000)
            }
            2 -> {
                if (addr < 0xC000) {
                    (addr - 0x8000)
                } else {
                    ((bank % totalBanks) * bankSize) + (addr - 0xC000)
                }
            }
            else -> {
                if (addr < 0xC000) {
                    ((bank % totalBanks) * bankSize) + (addr - 0x8000)
                } else {
                    ((totalBanks - 1) * bankSize) + (addr - 0xC000)
                }
            }
        }
    }

    private fun mapMmc3PrgOffset(addr: Int): Int {
        val bankSize = 8192
        val totalBanks = max(1, prgRom.size / bankSize)
        val prgMode = (mmc3BankSelect ushr 6) and 0x01
        val slot = (addr - 0x8000) ushr 13
        val within = addr and 0x1FFF
        val bank = when (slot) {
            0 -> if (prgMode == 0) mmc3Banks[6] else totalBanks - 2
            1 -> mmc3Banks[7]
            2 -> if (prgMode == 0) totalBanks - 2 else mmc3Banks[6]
            else -> totalBanks - 1
        }
        return Math.floorMod(bank, totalBanks) * bankSize + within
    }

    private fun mapRamboPrgOffset(addr: Int): Int {
        val bankSize = 8192
        val totalBanks = max(1, prgRom.size / bankSize)
        val prgMode = (ramboBankSelect ushr 6) and 0x01
        val slot = (addr - 0x8000) ushr 13
        val within = addr and 0x1FFF
        val bank = if (prgMode == 0) {
            when (slot) {
                0 -> ramboRegs[6]
                1 -> ramboRegs[7]
                2 -> ramboRegs[15]
                else -> totalBanks - 1
            }
        } else {
            when (slot) {
                0 -> ramboRegs[15]
                1 -> ramboRegs[6]
                2 -> ramboRegs[7]
                else -> totalBanks - 1
            }
        }
        return Math.floorMod(bank, totalBanks) * bankSize + within
    }

    private fun writeMapper(addr: Int, value: Int) {
        when (mapperId) {
            1 -> writeMmc1(addr, value)
            3 -> cnromChrBank = value and 0x03
            4 -> writeMmc3(addr, value)
            64 -> writeRambo(addr, value)
        }
    }

    private fun writeMmc1(addr: Int, value: Int) {
        if ((value and 0x80) != 0) {
            mmc1ShiftReg = 0x10
            mmc1ShiftCount = 0
            mmc1Control = mmc1Control or 0x0C
            return
        }
        val bit = value and 0x01
        mmc1ShiftReg = (mmc1ShiftReg ushr 1) or (bit shl 4)
        mmc1ShiftCount++
        if (mmc1ShiftCount == 5) {
            val data = mmc1ShiftReg and 0x1F
            when ((addr ushr 13) and 0x03) {
                0 -> {
                    mmc1Control = data
                    mirrorMode = when (data and 0x03) {
                        0 -> 2
                        1 -> 3
                        2 -> 1
                        else -> 0
                    }
                }
                1 -> mmc1ChrBank0 = data
                2 -> mmc1ChrBank1 = data
                3 -> mmc1PrgBank = data
            }
            mmc1ShiftReg = 0x10
            mmc1ShiftCount = 0
        }
    }

    private fun writeMmc3(addr: Int, value: Int) {
        when (addr and 0xE001) {
            0x8000 -> mmc3BankSelect = value
            0x8001 -> mmc3Banks[mmc3BankSelect and 0x07] = value
            0xA000 -> {
                mmc3Mirroring = value and 0x01
                if (mirrorMode != 4) {
                    mirrorMode = if ((value and 0x01) != 0) 0 else 1
                }
            }
            0xA001 -> mmc3PrgRamProtect = value
            0xC000 -> mmc3IrqLatch = value
            0xC001 -> mmc3IrqReload = true
            0xE000 -> {
                mmc3IrqEnabled = false
                irqPending = false
            }
            0xE001 -> mmc3IrqEnabled = true
        }
    }

    private fun writeRambo(addr: Int, value: Int) {
        when (addr and 0xE001) {
            0x8000 -> ramboBankSelect = value
            0x8001 -> ramboRegs[ramboBankSelect and 0x0F] = value
            0xA000 -> {
                if (mirrorMode != 4) {
                    mirrorMode = if ((value and 0x01) != 0) 0 else 1
                }
            }
            0xC000 -> ramboIrqLatch = value
            0xC001 -> {
                ramboIrqCycleMode = (value and 0x01) != 0
                ramboIrqReload = true
            }
            0xE000 -> {
                ramboIrqEnabled = false
                irqPending = false
            }
            0xE001 -> ramboIrqEnabled = true
        }
    }

    private fun clockMmc3ScanlineCounter() {
        if (mmc3IrqCounter == 0 || mmc3IrqReload) {
            mmc3IrqCounter = mmc3IrqLatch
            mmc3IrqReload = false
        } else {
            mmc3IrqCounter--
        }
        if (mmc3IrqCounter == 0 && mmc3IrqEnabled) {
            irqPending = true
        }
    }

    private fun clockRamboScanlineCounter() {
        if (ramboIrqCounter == 0 || ramboIrqReload) {
            ramboIrqCounter = ramboIrqLatch
            ramboIrqReload = false
        } else {
            ramboIrqCounter--
        }
        if (ramboIrqCounter == 0 && ramboIrqEnabled) {
            irqPending = true
        }
    }

    private fun mapChrAddress(addr: Int): Int {
        val a14 = addr and 0x3FFF
        if (a14 < 0x2000) {
            if (chrRom.isEmpty()) return 0
            return when (mapperId) {
                1 -> mapMmc1ChrOffset(a14)
                3 -> {
                    val total8k = max(1, chrRom.size / 8192)
                    val bank = Math.floorMod(cnromChrBank, total8k)
                    (bank * 8192 + a14) % chrRom.size
                }
                4 -> mapMmc3ChrOffset(a14)
                64 -> mapRamboChrOffset(a14)
                else -> a14 % chrRom.size
            }
        }
        return a14
    }

    private fun mapMmc1ChrOffset(addr: Int): Int {
        val chrMode = (mmc1Control ushr 4) and 0x01
        return if (chrMode == 0) {
            val bank4k = mmc1ChrBank0 and 0x1E
            val base = (bank4k * 1024) % max(1, chrRom.size)
            (base + (addr and 0x0FFF)) % chrRom.size
        } else {
            val bank = if (addr < 0x1000) mmc1ChrBank0 else mmc1ChrBank1
            val base = (bank * 4096) % max(1, chrRom.size)
            (base + (addr and 0x0FFF)) % chrRom.size
        }
    }

    private fun mapMmc3ChrOffset(addr: Int): Int {
        val total1k = max(1, chrRom.size / 1024)
        val chrInv = ((mmc3BankSelect ushr 7) and 0x01) != 0
        val idx = addr ushr 10
        val mappedIdx = if (chrInv) idx xor 0x04 else idx
        val bank1k = when (mappedIdx) {
            0 -> mmc3Banks[0] and 0xFE
            1 -> (mmc3Banks[0] and 0xFE) or 0x01
            2 -> mmc3Banks[1] and 0xFE
            3 -> (mmc3Banks[1] and 0xFE) or 0x01
            4 -> mmc3Banks[2]
            5 -> mmc3Banks[3]
            6 -> mmc3Banks[4]
            else -> mmc3Banks[5]
        }
        return Math.floorMod(bank1k, total1k) * 1024 + (addr and 0x03FF)
    }

    private fun mapRamboChrOffset(addr: Int): Int {
        val total1k = max(1, chrRom.size / 1024)
        val chrInv = ((ramboBankSelect ushr 7) and 0x01) != 0
        val full1kMode = ((ramboBankSelect ushr 5) and 0x01) != 0
        val idx = addr ushr 10
        val mappedIdx = if (chrInv) idx xor 0x04 else idx
        val bank1k = if (full1kMode) {
            when (mappedIdx) {
                0 -> ramboRegs[0]
                1 -> ramboRegs[8]
                2 -> ramboRegs[1]
                3 -> ramboRegs[9]
                4 -> ramboRegs[2]
                5 -> ramboRegs[3]
                6 -> ramboRegs[4]
                else -> ramboRegs[5]
            }
        } else {
            when (mappedIdx) {
                0 -> ramboRegs[0] and 0xFE
                1 -> (ramboRegs[0] and 0xFE) or 0x01
                2 -> ramboRegs[1] and 0xFE
                3 -> (ramboRegs[1] and 0xFE) or 0x01
                4 -> ramboRegs[2]
                5 -> ramboRegs[3]
                6 -> ramboRegs[4]
                else -> ramboRegs[5]
            }
        }
        return Math.floorMod(bank1k, total1k) * 1024 + (addr and 0x03FF)
    }

    private fun mirrorNametableAddr(addr: Int): Int {
        val index = (addr - 0x2000) and 0x0FFF
        val table = index ushr 10
        val offset = index and 0x03FF
        val mappedTable = when (mirrorMode) {
            0 -> if (table < 2) 0 else 1
            1 -> table and 0x01
            2 -> 0
            3 -> 1
            else -> table and 0x03
        }
        return (mappedTable * 1024) + offset
    }

    private fun readPpuMem(addr: Int): Int {
        val a14 = addr and 0x3FFF
        if (mapperId == 4) {
            val a12 = (a14 ushr 12) and 0x01
            prevA12 = a12
        }
        return when {
            a14 < 0x2000 -> chrRom[mapChrAddress(a14)].toInt() and 0xFF
            a14 < 0x3F00 -> vram[mirrorNametableAddr(a14)].toInt() and 0xFF
            else -> {
                var palIdx = a14 and 0x1F
                if (palIdx == 0x10 || palIdx == 0x14 || palIdx == 0x18 || palIdx == 0x1C) {
                    palIdx -= 0x10
                }
                paletteRam[palIdx].toInt() and 0x3F
            }
        }
    }

    private fun writePpuMem(addr: Int, value: Int) {
        val a14 = addr and 0x3FFF
        val v = value and 0xFF
        when {
            a14 < 0x2000 -> {
                if (chrIsRam && chrRom.isNotEmpty()) {
                    chrRom[mapChrAddress(a14)] = v.toByte()
                }
            }
            a14 < 0x3F00 -> vram[mirrorNametableAddr(a14)] = v.toByte()
            else -> {
                var palIdx = a14 and 0x1F
                if (palIdx == 0x10 || palIdx == 0x14 || palIdx == 0x18 || palIdx == 0x1C) {
                    palIdx -= 0x10
                }
                paletteRam[palIdx] = (v and 0x3F).toByte()
            }
        }
    }

    private fun readPpuRegister(reg: Int): Int {
        return when (reg) {
            0x2002 -> {
                val res = ppuStatus
                ppuStatus = ppuStatus and 0x7F
                writeToggle = false
                res
            }
            0x2004 -> oam[oamAddr].toInt() and 0xFF
            0x2007 -> {
                val addr = vramAddr and 0x3FFF
                val ret = if (addr >= 0x3F00) {
                    ppuDataBuffer = readPpuMem(addr - 0x1000)
                    readPpuMem(addr)
                } else {
                    val temp = ppuDataBuffer
                    ppuDataBuffer = readPpuMem(addr)
                    temp
                }
                vramAddr = (vramAddr + if ((ppuCtrl and 0x04) != 0) 32 else 1) and 0x7FFF
                ret
            }
            else -> 0
        }
    }

    private fun writePpuRegister(reg: Int, value: Int) {
        when (reg) {
            0x2000 -> {
                ppuCtrl = value
                tempAddr = (tempAddr and 0xF3FF) or ((value and 0x03) shl 10)
            }
            0x2001 -> ppuMask = value
            0x2003 -> oamAddr = value
            0x2004 -> {
                oam[oamAddr] = value.toByte()
                oamAddr = (oamAddr + 1) and 0xFF
            }
            0x2005 -> {
                if (!writeToggle) {
                    fineX = value and 0x07
                    tempAddr = (tempAddr and 0xFFE0) or ((value ushr 3) and 0x1F)
                    writeToggle = true
                } else {
                    tempAddr = (tempAddr and 0x8C1F) or
                        ((value and 0x07) shl 12) or
                        (((value ushr 3) and 0x1F) shl 5)
                    writeToggle = false
                }
            }
            0x2006 -> {
                if (!writeToggle) {
                    tempAddr = (tempAddr and 0x00FF) or ((value and 0x3F) shl 8)
                    writeToggle = true
                } else {
                    tempAddr = (tempAddr and 0x7F00) or (value and 0xFF)
                    vramAddr = tempAddr
                    writeToggle = false
                }
            }
            0x2007 -> {
                writePpuMem(vramAddr, value)
                vramAddr = (vramAddr + if ((ppuCtrl and 0x04) != 0) 32 else 1) and 0x7FFF
            }
        }
    }

    private fun paletteColor(index: Int): Int {
        val idx = paletteRam[index and 0x1F].toInt() and 0x3F
        return NES_PALETTE[idx]
    }

    private fun renderScanline(yLine: Int) {
        val rowOffset = yLine * SCREEN_WIDTH
        val bgEnabled = (ppuMask and 0x08) != 0
        val sprEnabled = (ppuMask and 0x10) != 0
        val backdropColor = paletteColor(0)

        if (!bgEnabled && !sprEnabled) {
            frameBuffer.fill(backdropColor, rowOffset, rowOffset + SCREEN_WIDTH)
            return
        }

        val bgOpaque = BooleanArray(SCREEN_WIDTH)
        val bgPatternBase = if ((ppuCtrl and 0x10) != 0) 0x1000 else 0x0000
        val baseNametable = (vramAddr ushr 10) and 0x03
        val scrollX = ((vramAddr and 0x1F) shl 3) or fineX
        val scrollY = (((vramAddr ushr 5) and 0x1F) shl 3) or ((vramAddr ushr 12) and 0x07)

        for (xPos in 0 until SCREEN_WIDTH) {
            if (!bgEnabled) {
                frameBuffer[rowOffset + xPos] = backdropColor
                continue
            }

            val worldX = scrollX + xPos
            val worldY = scrollY + yLine
            val ntX = (worldX / 256) and 0x01
            val ntY = (worldY / 240) and 0x01
            val ntIndex = (baseNametable xor (ntX or (ntY shl 1))) and 0x03
            val ntBase = 0x2000 + ntIndex * 0x0400

            val tileX = (worldX % 256) / 8
            val tileY = (worldY % 240) / 8
            val fineTileX = (worldX % 256) % 8
            val fineTileY = (worldY % 240) % 8

            val tileId = readPpuMem(ntBase + tileY * 32 + tileX)
            val attrByte = readPpuMem(ntBase + 0x03C0 + (tileY / 4) * 8 + (tileX / 4))
            val attrShift = (((tileY % 4) / 2) shl 2) or (((tileX % 4) / 2) shl 1)
            val paletteIdx = (attrByte ushr attrShift) and 0x03

            val plane0 = readPpuMem(bgPatternBase + tileId * 16 + fineTileY)
            val plane1 = readPpuMem(bgPatternBase + tileId * 16 + 8 + fineTileY)
            val bitPos = 7 - fineTileX
            val colorBit = (((plane1 ushr bitPos) and 0x01) shl 1) or ((plane0 ushr bitPos) and 0x01)

            if (colorBit == 0) {
                frameBuffer[rowOffset + xPos] = backdropColor
            } else {
                bgOpaque[xPos] = true
                frameBuffer[rowOffset + xPos] = paletteColor(paletteIdx * 4 + colorBit)
            }
        }

        if (!sprEnabled) return

        val tallSprites = (ppuCtrl and 0x20) != 0
        val sprHeight = if (tallSprites) 16 else 8
        val sprPatternBase = if ((ppuCtrl and 0x08) != 0) 0x1000 else 0x0000

        for (i in 63 downTo 0) {
            val base = i * 4
            val sprY = (oam[base].toInt() and 0xFF) + 1
            if (yLine !in sprY until (sprY + sprHeight)) continue

            val tileRaw = oam[base + 1].toInt() and 0xFF
            val attr = oam[base + 2].toInt() and 0xFF
            val sprX = oam[base + 3].toInt() and 0xFF

            val palIndex = 0x10 + ((attr and 0x03) * 4)
            val behindBg = (attr and 0x20) != 0
            val flipH = (attr and 0x40) != 0
            val flipV = (attr and 0x80) != 0

            var rowInSpr = yLine - sprY
            if (flipV) rowInSpr = (sprHeight - 1) - rowInSpr

            val (patternAddr, rowInTile) = if (tallSprites) {
                val table = (tileRaw and 0x01) shl 12
                val topTile = tileRaw and 0xFE
                if (rowInSpr < 8) {
                    (table + topTile * 16) to rowInSpr
                } else {
                    (table + (topTile + 1) * 16) to (rowInSpr - 8)
                }
            } else {
                (sprPatternBase + tileRaw * 16) to rowInSpr
            }

            val lo = readPpuMem(patternAddr + rowInTile)
            val hi = readPpuMem(patternAddr + 8 + rowInTile)

            for (col in 0 until 8) {
                val px = sprX + col
                if (px !in 0 until SCREEN_WIDTH) continue
                val bit = if (flipH) col else (7 - col)
                val colorBit = (((hi ushr bit) and 0x01) shl 1) or ((lo ushr bit) and 0x01)
                if (colorBit == 0) continue

                if (i == 0 && bgOpaque[px] && px < 255) {
                    ppuStatus = ppuStatus or 0x40
                }

                if (!behindBg || !bgOpaque[px]) {
                    frameBuffer[rowOffset + px] = paletteColor(palIndex + colorBit)
                }
            }
        }
    }

    private fun clockApuQuarterFrame() {
        val r0 = apuRegs[0].toInt() and 0xFF
        if (pulse1EnvStart) {
            pulse1EnvStart = false
            pulse1EnvDecay = 15
            pulse1EnvDiv = r0 and 0x0F
        } else if (pulse1EnvDiv > 0) {
            pulse1EnvDiv--
        } else {
            pulse1EnvDiv = r0 and 0x0F
            if (pulse1EnvDecay > 0) pulse1EnvDecay--
            else if ((r0 and 0x20) != 0) pulse1EnvDecay = 15
        }

        val r4 = apuRegs[4].toInt() and 0xFF
        if (pulse2EnvStart) {
            pulse2EnvStart = false
            pulse2EnvDecay = 15
            pulse2EnvDiv = r4 and 0x0F
        } else if (pulse2EnvDiv > 0) {
            pulse2EnvDiv--
        } else {
            pulse2EnvDiv = r4 and 0x0F
            if (pulse2EnvDecay > 0) pulse2EnvDecay--
            else if ((r4 and 0x20) != 0) pulse2EnvDecay = 15
        }

        val r12 = apuRegs[12].toInt() and 0xFF
        if (noiseEnvStart) {
            noiseEnvStart = false
            noiseEnvDecay = 15
            noiseEnvDiv = r12 and 0x0F
        } else if (noiseEnvDiv > 0) {
            noiseEnvDiv--
        } else {
            noiseEnvDiv = r12 and 0x0F
            if (noiseEnvDecay > 0) noiseEnvDecay--
            else if ((r12 and 0x20) != 0) noiseEnvDecay = 15
        }

        val r8 = apuRegs[8].toInt() and 0xFF
        if (triLinearReload) {
            triLinearCounter = r8 and 0x7F
        } else if (triLinearCounter > 0) {
            triLinearCounter--
        }
        if ((r8 and 0x80) == 0) {
            triLinearReload = false
        }
    }

    private fun clockApuHalfFrame() {
        if ((apuRegs[0].toInt() and 0x20) == 0 && pulse1Len > 0) pulse1Len--
        if ((apuRegs[4].toInt() and 0x20) == 0 && pulse2Len > 0) pulse2Len--
        if ((apuRegs[8].toInt() and 0x80) == 0 && triLen > 0) triLen--
        if ((apuRegs[12].toInt() and 0x20) == 0 && noiseLen > 0) noiseLen--
    }

    private fun renderAudioSample(): Short {
        val enabled = apuRegs[0x15].toInt() and 0xFF
        var mix = 0.0

        if ((enabled and 0x01) != 0 && pulse1Len > 0) {
            val reg0 = apuRegs[0].toInt() and 0xFF
            val timer = ((apuRegs[3].toInt() and 0x07) shl 8) or (apuRegs[2].toInt() and 0xFF)
            val volRaw = if ((reg0 and 0x10) != 0) (reg0 and 0x0F) else pulse1EnvDecay
            if (timer >= 8 && volRaw > 0) {
                val freq = 1789773.0 / (16.0 * (timer + 1))
                val duty = when ((reg0 ushr 6) and 0x03) {
                    0 -> 0.125
                    1 -> 0.25
                    2 -> 0.5
                    else -> 0.75
                }
                val vol = volRaw / 15.0
                pulse1Phase = (pulse1Phase + freq / AUDIO_SAMPLE_RATE) % 1.0
                mix += (if (pulse1Phase < duty) 0.22 else -0.22) * vol
            }
        }

        if ((enabled and 0x02) != 0 && pulse2Len > 0) {
            val reg4 = apuRegs[4].toInt() and 0xFF
            val timer = ((apuRegs[7].toInt() and 0x07) shl 8) or (apuRegs[6].toInt() and 0xFF)
            val volRaw = if ((reg4 and 0x10) != 0) (reg4 and 0x0F) else pulse2EnvDecay
            if (timer >= 8 && volRaw > 0) {
                val freq = 1789773.0 / (16.0 * (timer + 1))
                val duty = when ((reg4 ushr 6) and 0x03) {
                    0 -> 0.125
                    1 -> 0.25
                    2 -> 0.5
                    else -> 0.75
                }
                val vol = volRaw / 15.0
                pulse2Phase = (pulse2Phase + freq / AUDIO_SAMPLE_RATE) % 1.0
                mix += (if (pulse2Phase < duty) 0.22 else -0.22) * vol
            }
        }

        if ((enabled and 0x04) != 0 && triLen > 0 && triLinearCounter > 0) {
            val timer = ((apuRegs[11].toInt() and 0x07) shl 8) or (apuRegs[10].toInt() and 0xFF)
            if (timer >= 2) {
                val freq = 1789773.0 / (32.0 * (timer + 1))
                if (freq < AUDIO_SAMPLE_RATE * 0.45) {
                    triPhase = (triPhase + freq / AUDIO_SAMPLE_RATE) % 1.0
                    val triWave = 1.0 - 4.0 * abs(triPhase - 0.5)
                    mix += triWave * 0.20
                }
            }
        }

        if ((enabled and 0x08) != 0 && noiseLen > 0) {
            val reg12 = apuRegs[12].toInt() and 0xFF
            val volRaw = if ((reg12 and 0x10) != 0) (reg12 and 0x0F) else noiseEnvDecay
            if (volRaw > 0) {
                val periodIdx = apuRegs[14].toInt() and 0x0F
                val modeShort = (apuRegs[14].toInt() and 0x80) != 0
                val vol = volRaw / 15.0
                val rate = max(120.0, 22000.0 / (periodIdx + 1))
                noisePhase += rate / AUDIO_SAMPLE_RATE
                while (noisePhase >= 1.0) {
                    noisePhase -= 1.0
                    val tapBit = if (modeShort) 6 else 1
                    val feedback = (noiseLfsr and 0x01) xor ((noiseLfsr ushr tapBit) and 0x01)
                    noiseLfsr = (noiseLfsr ushr 1) or (feedback shl 14)
                    noiseSample = if ((noiseLfsr and 0x01) == 0) 0.14 else -0.14
                }
                mix += noiseSample * vol
            }
        }

        val clamped = max(-1.0, min(1.0, mix))
        return (clamped * 22000.0).toInt().toShort()
    }

    private fun readApuStatus(): Int {
        var s = apuRegs[0x15].toInt() and 0x1F
        if (pulse1Len > 0) s = s or 0x01
        if (pulse2Len > 0) s = s or 0x02
        if (triLen > 0) s = s or 0x04
        if (noiseLen > 0) s = s or 0x08
        return s
    }

    private fun stepCpuInstruction() {
        if (nmiPending) {
            nmiPending = false
            push16(pc)
            push((status and 0xEF) or 0x20)
            status = status or 0x04
            pc = readCpu16(0xFFFA)
            cpuCycles += 7
            return
        }
        if (irqPending && (status and 0x04) == 0) {
            irqPending = false
            push16(pc)
            push((status and 0xEF) or 0x20)
            status = status or 0x04
            pc = readCpu16(0xFFFE)
            cpuCycles += 7
            return
        }

        val opcode = readCpu(pc++)
        executeOpcode(opcode)
    }

    private fun push(v: Int) {
        ram[0x0100 or (sp and 0xFF)] = (v and 0xFF).toByte()
        sp = (sp - 1) and 0xFF
    }

    private fun pop(): Int {
        sp = (sp + 1) and 0xFF
        return ram[0x0100 or sp].toInt() and 0xFF
    }

    private fun push16(v: Int) {
        push((v ushr 8) and 0xFF)
        push(v and 0xFF)
    }

    private fun pop16(): Int {
        val lo = pop()
        val hi = pop()
        return (hi shl 8) or lo
    }

    private fun setZN(v: Int) {
        val byteVal = v and 0xFF
        status = if (byteVal == 0) status or 0x02 else status and 0xFD
        status = if ((byteVal and 0x80) != 0) status or 0x80 else status and 0x7F
    }

    private fun setFlag(mask: Int, enabled: Boolean) {
        status = if (enabled) status or mask else status and mask.inv()
    }

    private fun getFlag(mask: Int): Boolean = (status and mask) != 0

    private fun imm(): Int = readCpu(pc++)
    private fun zp(): Int = readCpu(pc++) and 0xFF
    private fun zpx(): Int = (readCpu(pc++) + x) and 0xFF
    private fun zpy(): Int = (readCpu(pc++) + y) and 0xFF
    private fun abs(): Int {
        val addr = readCpu16(pc)
        pc = (pc + 2) and 0xFFFF
        return addr
    }
    private fun absx(): Int = (abs() + x) and 0xFFFF
    private fun absy(): Int = (abs() + y) and 0xFFFF
    private fun indx(): Int {
        val base = (readCpu(pc++) + x) and 0xFF
        val lo = ram[base].toInt() and 0xFF
        val hi = ram[(base + 1) and 0xFF].toInt() and 0xFF
        return (hi shl 8) or lo
    }
    private fun indy(): Int {
        val base = readCpu(pc++) and 0xFF
        val lo = ram[base].toInt() and 0xFF
        val hi = ram[(base + 1) and 0xFF].toInt() and 0xFF
        return (((hi shl 8) or lo) + y) and 0xFFFF
    }

    private fun branch(cond: Boolean) {
        val offset = imm().toByte().toInt()
        if (cond) {
            pc = (pc + offset) and 0xFFFF
            cpuCycles++
        }
    }

    private fun adc(valByte: Int) {
        val carry = if (getFlag(0x01)) 1 else 0
        val sum = a + valByte + carry
        val overflow = ((a xor sum) and (valByte xor sum) and 0x80) != 0
        setFlag(0x01, sum > 0xFF)
        setFlag(0x40, overflow)
        a = sum and 0xFF
        setZN(a)
    }

    private fun sbc(valByte: Int) {
        adc(valByte xor 0xFF)
    }

    private fun cmp(reg: Int, valByte: Int) {
        val diff = reg - valByte
        setFlag(0x01, reg >= valByte)
        setZN(diff)
    }

    private fun aslVal(v: Int): Int {
        setFlag(0x01, (v and 0x80) != 0)
        val res = (v shl 1) and 0xFF
        setZN(res)
        return res
    }

    private fun lsrVal(v: Int): Int {
        setFlag(0x01, (v and 0x01) != 0)
        val res = (v ushr 1) and 0xFF
        setZN(res)
        return res
    }

    private fun rolVal(v: Int): Int {
        val cIn = if (getFlag(0x01)) 1 else 0
        setFlag(0x01, (v and 0x80) != 0)
        val res = ((v shl 1) or cIn) and 0xFF
        setZN(res)
        return res
    }

    private fun rorVal(v: Int): Int {
        val cIn = if (getFlag(0x01)) 0x80 else 0
        setFlag(0x01, (v and 0x01) != 0)
        val res = ((v ushr 1) or cIn) and 0xFF
        setZN(res)
        return res
    }

    private fun executeOpcode(op: Int) {
        cpuCycles += 2
        when (op) {
            0xA9 -> { a = imm(); setZN(a) }
            0xA5 -> { a = readCpu(zp()); setZN(a) }
            0xB5 -> { a = readCpu(zpx()); setZN(a) }
            0xAD -> { a = readCpu(abs()); setZN(a) }
            0xBD -> { a = readCpu(absx()); setZN(a) }
            0xB9 -> { a = readCpu(absy()); setZN(a) }
            0xA1 -> { a = readCpu(indx()); setZN(a) }
            0xB1 -> { a = readCpu(indy()); setZN(a) }

            0xA2 -> { x = imm(); setZN(x) }
            0xA6 -> { x = readCpu(zp()); setZN(x) }
            0xB6 -> { x = readCpu(zpy()); setZN(x) }
            0xAE -> { x = readCpu(abs()); setZN(x) }
            0xBE -> { x = readCpu(absy()); setZN(x) }

            0xA0 -> { y = imm(); setZN(y) }
            0xA4 -> { y = readCpu(zp()); setZN(y) }
            0xB4 -> { y = readCpu(zpx()); setZN(y) }
            0xAC -> { y = readCpu(abs()); setZN(y) }
            0xBC -> { y = readCpu(absx()); setZN(y) }

            0x85 -> writeCpu(zp(), a)
            0x95 -> writeCpu(zpx(), a)
            0x8D -> writeCpu(abs(), a)
            0x9D -> writeCpu(absx(), a)
            0x99 -> writeCpu(absy(), a)
            0x81 -> writeCpu(indx(), a)
            0x91 -> writeCpu(indy(), a)

            0x86 -> writeCpu(zp(), x)
            0x96 -> writeCpu(zpy(), x)
            0x8E -> writeCpu(abs(), x)
            0x84 -> writeCpu(zp(), y)
            0x94 -> writeCpu(zpx(), y)
            0x8C -> writeCpu(abs(), y)

            0xAA -> { x = a; setZN(x) }
            0xA8 -> { y = a; setZN(y) }
            0x8A -> { a = x; setZN(a) }
            0x98 -> { a = y; setZN(a) }
            0xBA -> { x = sp; setZN(x) }
            0x9A -> { sp = x }

            0x48 -> push(a)
            0x68 -> { a = pop(); setZN(a) }
            0x08 -> push(status or 0x30)
            0x28 -> status = (pop() and 0xEF) or 0x20

            0x69 -> adc(imm())
            0x65 -> adc(readCpu(zp()))
            0x75 -> adc(readCpu(zpx()))
            0x6D -> adc(readCpu(abs()))
            0x7D -> adc(readCpu(absx()))
            0x79 -> adc(readCpu(absy()))
            0x61 -> adc(readCpu(indx()))
            0x71 -> adc(readCpu(indy()))

            0xE9, 0xEB -> sbc(imm())
            0xE5 -> sbc(readCpu(zp()))
            0xF5 -> sbc(readCpu(zpx()))
            0xED -> sbc(readCpu(abs()))
            0xFD -> sbc(readCpu(absx()))
            0xF9 -> sbc(readCpu(absy()))
            0xE1 -> sbc(readCpu(indx()))
            0xF1 -> sbc(readCpu(indy()))

            0x29 -> { a = a and imm(); setZN(a) }
            0x25 -> { a = a and readCpu(zp()); setZN(a) }
            0x35 -> { a = a and readCpu(zpx()); setZN(a) }
            0x2D -> { a = a and readCpu(abs()); setZN(a) }
            0x3D -> { a = a and readCpu(absx()); setZN(a) }
            0x39 -> { a = a and readCpu(absy()); setZN(a) }
            0x21 -> { a = a and readCpu(indx()); setZN(a) }
            0x31 -> { a = a and readCpu(indy()); setZN(a) }

            0x09 -> { a = a or imm(); setZN(a) }
            0x05 -> { a = a or readCpu(zp()); setZN(a) }
            0x15 -> { a = a or readCpu(zpx()); setZN(a) }
            0x0D -> { a = a or readCpu(abs()); setZN(a) }
            0x1D -> { a = a or readCpu(absx()); setZN(a) }
            0x19 -> { a = a or readCpu(absy()); setZN(a) }
            0x01 -> { a = a or readCpu(indx()); setZN(a) }
            0x11 -> { a = a or readCpu(indy()); setZN(a) }

            0x49 -> { a = a xor imm(); setZN(a) }
            0x45 -> { a = a xor readCpu(zp()); setZN(a) }
            0x55 -> { a = a xor readCpu(zpx()); setZN(a) }
            0x4D -> { a = a xor readCpu(abs()); setZN(a) }
            0x5D -> { a = a xor readCpu(absx()); setZN(a) }
            0x59 -> { a = a xor readCpu(absy()); setZN(a) }
            0x41 -> { a = a xor readCpu(indx()); setZN(a) }
            0x51 -> { a = a xor readCpu(indy()); setZN(a) }

            0x24 -> {
                val v = readCpu(zp())
                setFlag(0x02, (a and v) == 0)
                setFlag(0x40, (v and 0x40) != 0)
                setFlag(0x80, (v and 0x80) != 0)
            }
            0x2C -> {
                val v = readCpu(abs())
                setFlag(0x02, (a and v) == 0)
                setFlag(0x40, (v and 0x40) != 0)
                setFlag(0x80, (v and 0x80) != 0)
            }

            0xC9 -> cmp(a, imm())
            0xC5 -> cmp(a, readCpu(zp()))
            0xD5 -> cmp(a, readCpu(zpx()))
            0xCD -> cmp(a, readCpu(abs()))
            0xDD -> cmp(a, readCpu(absx()))
            0xD9 -> cmp(a, readCpu(absy()))
            0xC1 -> cmp(a, readCpu(indx()))
            0xD1 -> cmp(a, readCpu(indy()))

            0xE0 -> cmp(x, imm())
            0xE4 -> cmp(x, readCpu(zp()))
            0xEC -> cmp(x, readCpu(abs()))

            0xC0 -> cmp(y, imm())
            0xC4 -> cmp(y, readCpu(zp()))
            0xCC -> cmp(y, readCpu(abs()))

            0xE6 -> { val addr = zp(); val v = (readCpu(addr) + 1) and 0xFF; writeCpu(addr, v); setZN(v) }
            0xF6 -> { val addr = zpx(); val v = (readCpu(addr) + 1) and 0xFF; writeCpu(addr, v); setZN(v) }
            0xEE -> { val addr = abs(); val v = (readCpu(addr) + 1) and 0xFF; writeCpu(addr, v); setZN(v) }
            0xFE -> { val addr = absx(); val v = (readCpu(addr) + 1) and 0xFF; writeCpu(addr, v); setZN(v) }

            0xC6 -> { val addr = zp(); val v = (readCpu(addr) - 1) and 0xFF; writeCpu(addr, v); setZN(v) }
            0xD6 -> { val addr = zpx(); val v = (readCpu(addr) - 1) and 0xFF; writeCpu(addr, v); setZN(v) }
            0xCE -> { val addr = abs(); val v = (readCpu(addr) - 1) and 0xFF; writeCpu(addr, v); setZN(v) }
            0xDE -> { val addr = absx(); val v = (readCpu(addr) - 1) and 0xFF; writeCpu(addr, v); setZN(v) }

            0xE8 -> { x = (x + 1) and 0xFF; setZN(x) }
            0xCA -> { x = (x - 1) and 0xFF; setZN(x) }
            0xC8 -> { y = (y + 1) and 0xFF; setZN(y) }
            0x88 -> { y = (y - 1) and 0xFF; setZN(y) }

            0x0A -> a = aslVal(a)
            0x06 -> { val addr = zp(); writeCpu(addr, aslVal(readCpu(addr))) }
            0x16 -> { val addr = zpx(); writeCpu(addr, aslVal(readCpu(addr))) }
            0x0E -> { val addr = abs(); writeCpu(addr, aslVal(readCpu(addr))) }
            0x1E -> { val addr = absx(); writeCpu(addr, aslVal(readCpu(addr))) }

            0x4A -> a = lsrVal(a)
            0x46 -> { val addr = zp(); writeCpu(addr, lsrVal(readCpu(addr))) }
            0x56 -> { val addr = zpx(); writeCpu(addr, lsrVal(readCpu(addr))) }
            0x4E -> { val addr = abs(); writeCpu(addr, lsrVal(readCpu(addr))) }
            0x5E -> { val addr = absx(); writeCpu(addr, lsrVal(readCpu(addr))) }

            0x2A -> a = rolVal(a)
            0x26 -> { val addr = zp(); writeCpu(addr, rolVal(readCpu(addr))) }
            0x36 -> { val addr = zpx(); writeCpu(addr, rolVal(readCpu(addr))) }
            0x2E -> { val addr = abs(); writeCpu(addr, rolVal(readCpu(addr))) }
            0x3E -> { val addr = absx(); writeCpu(addr, rolVal(readCpu(addr))) }

            0x6A -> a = rorVal(a)
            0x66 -> { val addr = zp(); writeCpu(addr, rorVal(readCpu(addr))) }
            0x76 -> { val addr = zpx(); writeCpu(addr, rorVal(readCpu(addr))) }
            0x6E -> { val addr = abs(); writeCpu(addr, rorVal(readCpu(addr))) }
            0x7E -> { val addr = absx(); writeCpu(addr, rorVal(readCpu(addr))) }

            0x90 -> branch(!getFlag(0x01))
            0xB0 -> branch(getFlag(0x01))
            0xF0 -> branch(getFlag(0x02))
            0xD0 -> branch(!getFlag(0x02))
            0x10 -> branch(!getFlag(0x80))
            0x30 -> branch(getFlag(0x80))
            0x50 -> branch(!getFlag(0x40))
            0x70 -> branch(getFlag(0x40))

            0x4C -> pc = abs()
            0x6C -> {
                val ptr = abs()
                val lo = readCpu(ptr)
                val hiAddr = (ptr and 0xFF00) or ((ptr + 1) and 0x00FF)
                val hi = readCpu(hiAddr)
                pc = (hi shl 8) or lo
            }
            0x20 -> {
                val target = abs()
                val ret = (pc - 1) and 0xFFFF
                push16(ret)
                pc = target
            }
            0x60 -> pc = (pop16() + 1) and 0xFFFF
            0x40 -> {
                status = (pop() and 0xEF) or 0x20
                pc = pop16()
            }
            0x00 -> {
                pc = (pc + 1) and 0xFFFF
                push16(pc)
                push(status or 0x30)
                status = status or 0x04
                pc = readCpu16(0xFFFE)
            }

            0x18 -> setFlag(0x01, false)
            0x38 -> setFlag(0x01, true)
            0x58 -> setFlag(0x04, false)
            0x78 -> setFlag(0x04, true)
            0xB8 -> setFlag(0x40, false)
            0xD8 -> setFlag(0x80, false)
            0xF8 -> setFlag(0x80, true)

            0xEA, 0x1A, 0x3A, 0x5A, 0x7A, 0xDA, 0xFA -> Unit
            0x80, 0x82, 0x89, 0xC2, 0xE2 -> { pc = (pc + 1) and 0xFFFF }
            0x04, 0x44, 0x64 -> { pc = (pc + 1) and 0xFFFF }
            0x14, 0x34, 0x54, 0x74, 0xD4, 0xF4 -> { pc = (pc + 1) and 0xFFFF }
            0x0C -> { pc = (pc + 2) and 0xFFFF }
            0x1C, 0x3C, 0x5C, 0x7C, 0xDC, 0xFC -> { pc = (pc + 2) and 0xFFFF }
            else -> Unit
        }
    }

    fun exportStateBytes(): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.writeInt(STATE_MAGIC)
            out.writeInt(STATE_VERSION)
            out.writeInt(mapperId)
            out.writeInt(mirrorMode)
            out.writeBoolean(chrIsRam)

            out.writeInt(pc)
            out.writeInt(sp)
            out.writeInt(a)
            out.writeInt(x)
            out.writeInt(y)
            out.writeInt(status)
            out.writeInt(cpuCycles)
            out.writeBoolean(nmiPending)
            out.writeBoolean(irqPending)

            out.writeInt(controller1State)
            out.writeInt(controller1Shift)
            out.writeBoolean(controllerStrobe)

            out.writeInt(oamAddr)
            out.writeInt(ppuCtrl)
            out.writeInt(ppuMask)
            out.writeInt(ppuStatus)
            out.writeInt(vramAddr)
            out.writeInt(tempAddr)
            out.writeInt(fineX)
            out.writeBoolean(writeToggle)
            out.writeInt(ppuDataBuffer)
            out.writeInt(scanline)
            out.writeInt(cycle)
            out.writeInt(frameCounter)

            out.writeInt(mmc1ShiftReg)
            out.writeInt(mmc1ShiftCount)
            out.writeInt(mmc1Control)
            out.writeInt(mmc1ChrBank0)
            out.writeInt(mmc1ChrBank1)
            out.writeInt(mmc1PrgBank)

            out.writeInt(cnromChrBank)

            out.writeInt(mmc3BankSelect)
            for (b in mmc3Banks) out.writeInt(b)
            out.writeInt(mmc3Mirroring)
            out.writeInt(mmc3PrgRamProtect)
            out.writeInt(mmc3IrqLatch)
            out.writeInt(mmc3IrqCounter)
            out.writeBoolean(mmc3IrqReload)
            out.writeBoolean(mmc3IrqEnabled)
            out.writeInt(prevA12)

            out.writeInt(ramboBankSelect)
            for (r in ramboRegs) out.writeInt(r)
            out.writeInt(ramboIrqLatch)
            out.writeInt(ramboIrqCounter)
            out.writeBoolean(ramboIrqReload)
            out.writeBoolean(ramboIrqEnabled)
            out.writeBoolean(ramboIrqCycleMode)

            out.write(ram)
            out.write(prgRam)
            out.write(vram)
            out.write(paletteRam)
            out.write(oam)
            out.write(apuRegs)

            out.writeInt(if (chrIsRam) chrRom.size else 0)
            if (chrIsRam) out.write(chrRom)
        }
        return baos.toByteArray()
    }

    fun importStateBytes(bytes: ByteArray): Boolean {
        if (!romLoaded || bytes.isEmpty()) return false
        return runCatching {
            DataInputStream(ByteArrayInputStream(bytes)).use { inp ->
                val magic = inp.readInt()
                val version = inp.readInt()
                if (magic != STATE_MAGIC || version != STATE_VERSION) return false

                val savedMapper = inp.readInt()
                if (savedMapper != mapperId) return false

                mirrorMode = inp.readInt()
                val savedChrRam = inp.readBoolean()

                pc = inp.readInt()
                sp = inp.readInt()
                a = inp.readInt()
                x = inp.readInt()
                y = inp.readInt()
                status = inp.readInt()
                cpuCycles = inp.readInt()
                nmiPending = inp.readBoolean()
                irqPending = inp.readBoolean()

                controller1State = inp.readInt()
                controller1Shift = inp.readInt()
                controllerStrobe = inp.readBoolean()

                oamAddr = inp.readInt()
                ppuCtrl = inp.readInt()
                ppuMask = inp.readInt()
                ppuStatus = inp.readInt()
                vramAddr = inp.readInt()
                tempAddr = inp.readInt()
                fineX = inp.readInt()
                writeToggle = inp.readBoolean()
                ppuDataBuffer = inp.readInt()
                scanline = inp.readInt()
                cycle = inp.readInt()
                frameCounter = inp.readInt()

                mmc1ShiftReg = inp.readInt()
                mmc1ShiftCount = inp.readInt()
                mmc1Control = inp.readInt()
                mmc1ChrBank0 = inp.readInt()
                mmc1ChrBank1 = inp.readInt()
                mmc1PrgBank = inp.readInt()

                cnromChrBank = inp.readInt()

                mmc3BankSelect = inp.readInt()
                for (i in mmc3Banks.indices) mmc3Banks[i] = inp.readInt()
                mmc3Mirroring = inp.readInt()
                mmc3PrgRamProtect = inp.readInt()
                mmc3IrqLatch = inp.readInt()
                mmc3IrqCounter = inp.readInt()
                mmc3IrqReload = inp.readBoolean()
                mmc3IrqEnabled = inp.readBoolean()
                prevA12 = inp.readInt()

                ramboBankSelect = inp.readInt()
                for (i in ramboRegs.indices) ramboRegs[i] = inp.readInt()
                ramboIrqLatch = inp.readInt()
                ramboIrqCounter = inp.readInt()
                ramboIrqReload = inp.readBoolean()
                ramboIrqEnabled = inp.readBoolean()
                ramboIrqCycleMode = inp.readBoolean()

                inp.readFully(ram)
                inp.readFully(prgRam)
                inp.readFully(vram)
                inp.readFully(paletteRam)
                inp.readFully(oam)
                inp.readFully(apuRegs)

                val chrLen = inp.readInt()
                if (chrLen > 0 && savedChrRam) {
                    val buf = ByteArray(chrLen)
                    inp.readFully(buf)
                    chrRom = buf
                    chrIsRam = true
                }
            }
            true
        }.getOrDefault(false)
    }
}
