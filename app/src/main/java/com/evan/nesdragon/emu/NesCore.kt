package com.evan.nesdragon.emu

object NesButtons {
    const val A      = 1 shl 0
    const val B      = 1 shl 1
    const val SELECT = 1 shl 2
    const val START  = 1 shl 3
    const val UP     = 1 shl 4
    const val DOWN   = 1 shl 5
    const val LEFT   = 1 shl 6
    const val RIGHT  = 1 shl 7
}

class NesCore {
    companion object {
        const val SCREEN_WIDTH = 256
        const val SCREEN_HEIGHT = 240
        const val AUDIO_SAMPLE_RATE = 44100
        const val SAMPLES_PER_FRAME = AUDIO_SAMPLE_RATE / 60
        private const val CPU_CLOCK_HZ = 1789773.0
    }

    private val nesPalette = intArrayOf(
        0xFF666666.toInt(), 0xFF002A88.toInt(), 0xFF1412A7.toInt(), 0xFF3B00A4.toInt(),
        0xFF5C007E.toInt(), 0xFF6E0040.toInt(), 0xFF6C0600.toInt(), 0xFF561D00.toInt(),
        0xFF333500.toInt(), 0xFF0B4800.toInt(), 0xFF005200.toInt(), 0xFF004F08.toInt(),
        0xFF00404D.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt(),
        0xFFADADAD.toInt(), 0xFF155FD9.toInt(), 0xFF4240FF.toInt(), 0xFF7527FE.toInt(),
        0xFFA01ACC.toInt(), 0xFFB71E7B.toInt(), 0xFFB53120.toInt(), 0xFF994E00.toInt(),
        0xFF6B6D00.toInt(), 0xFF388700.toInt(), 0xFF0C9300.toInt(), 0xFF008F32.toInt(),
        0xFF007C8D.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt(),
        0xFFFFFEFF.toInt(), 0xFF64B0FF.toInt(), 0xFF9290FF.toInt(), 0xFFC676FF.toInt(),
        0xFFF36AFF.toInt(), 0xFFFE6ECC.toInt(), 0xFFFE8170.toInt(), 0xFFEA9E22.toInt(),
        0xFFBCBE00.toInt(), 0xFF88D800.toInt(), 0xFF5CE430.toInt(), 0xFF45E082.toInt(),
        0xFF48CDDE.toInt(), 0xFF4F4F4F.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt(),
        0xFFFFFEFF.toInt(), 0xFFC0DFFF.toInt(), 0xFFD3D2FF.toInt(), 0xFFE8C8FF.toInt(),
        0xFFFB2C2FF.toInt(), 0xFFFFC4EA.toInt(), 0xFFFFCCC5.toInt(), 0xFFF7D8A5.toInt(),
        0xFFE4E594.toInt(), 0xFFCFEF96.toInt(), 0xFFBDF4AB.toInt(), 0xFFB3F3CC.toInt(),
        0xFFB5EBF2.toInt(), 0xFFB8B8B8.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt()
    )

    private val dutyTables = arrayOf(
        intArrayOf(0, 1, 0, 0, 0, 0, 0, 0),
        intArrayOf(0, 1, 1, 0, 0, 0, 0, 0),
        intArrayOf(0, 1, 1, 1, 1, 0, 0, 0),
        intArrayOf(1, 0, 0, 1, 1, 1, 1, 1)
    )

    private val triangleWave = intArrayOf(
        15, 14, 13, 12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2, 1, 0,
        0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15
    )

    private val noisePeriodTable = intArrayOf(
        4, 8, 16, 32, 64, 96, 128, 160, 202, 254, 380, 508, 762, 1016, 2034, 4068
    )

    private val lengthCounterTable = intArrayOf(
        10, 254, 20, 2, 40, 4, 80, 6, 160, 8, 60, 10, 14, 12, 26, 14,
        12, 16, 24, 18, 48, 20, 96, 22, 192, 24, 72, 26, 16, 28, 32, 30
    )

    private enum class MirrorMode {
        HORIZONTAL, VERTICAL, SINGLE_SCREEN_LOW, SINGLE_SCREEN_HIGH
    }

    private inner class PulseChannel {
        var enabled = false
        var duty = 0
        var lengthHalt = false
        var constantVolume = false
        var volumeOrEnv = 0
        var timerPeriod = 0
        var lengthCounter = 0
        var phase = 0.0

        fun writeReg(regOffset: Int, value: Int) {
            when (regOffset) {
                0 -> {
                    duty = (value ushr 6) and 0x03
                    lengthHalt = (value and 0x20) != 0
                    constantVolume = (value and 0x10) != 0
                    volumeOrEnv = value and 0x0F
                }
                2 -> timerPeriod = (timerPeriod and 0x0700) or (value and 0xFF)
                3 -> {
                    timerPeriod = (timerPeriod and 0x00FF) or ((value and 0x07) shl 8)
                    val lenIdx = (value ushr 3) and 0x1F
                    if (enabled) lengthCounter = lengthCounterTable[lenIdx]
                }
            }
        }

        fun sample(): Double {
            if (!enabled || lengthCounter <= 0 || timerPeriod < 8) return 0.0
            val freq = CPU_CLOCK_HZ / (16.0 * (timerPeriod + 1))
            if (freq <= 0.0 || freq > AUDIO_SAMPLE_RATE * 0.5) return 0.0
            phase += freq / AUDIO_SAMPLE_RATE
            if (phase >= 1.0) phase -= 1.0
            val step = (phase * 8.0).toInt() and 0x07
            return if (dutyTables[duty][step] != 0) volumeOrEnv / 15.0 else 0.0
        }
    }

    private inner class TriangleChannel {
        var enabled = false
        var lengthHalt = false
        var linearCounterReloadVal = 0
        var linearCounter = 0
        var timerPeriod = 0
        var lengthCounter = 0
        var phase = 0.0

        fun writeReg(regOffset: Int, value: Int) {
            when (regOffset) {
                0 -> {
                    lengthHalt = (value and 0x80) != 0
                    linearCounterReloadVal = value and 0x7F
                }
                2 -> timerPeriod = (timerPeriod and 0x0700) or (value and 0xFF)
                3 -> {
                    timerPeriod = (timerPeriod and 0x00FF) or ((value and 0x07) shl 8)
                    val lenIdx = (value ushr 3) and 0x1F
                    if (enabled) lengthCounter = lengthCounterTable[lenIdx]
                    linearCounter = linearCounterReloadVal
                }
            }
        }

        fun sample(): Double {
            if (!enabled || lengthCounter <= 0 || linearCounter <= 0 || timerPeriod < 2) return 0.0
            val freq = CPU_CLOCK_HZ / (32.0 * (timerPeriod + 1))
            if (freq <= 0.0 || freq > AUDIO_SAMPLE_RATE * 0.5) return 0.0
            phase += freq / AUDIO_SAMPLE_RATE
            if (phase >= 1.0) phase -= 1.0
            val idx = (phase * 32.0).toInt() and 0x1F
            return triangleWave[idx] / 15.0
        }
    }

    private inner class NoiseChannel {
        var enabled = false
        var lengthHalt = false
        var constantVolume = false
        var volumeOrEnv = 0
        var modeShort = false
        var periodIndex = 0
        var lengthCounter = 0
        var lfsr = 1
        var phase = 0.0

        fun writeReg(regOffset: Int, value: Int) {
            when (regOffset) {
                0 -> {
                    lengthHalt = (value and 0x20) != 0
                    constantVolume = (value and 0x10) != 0
                    volumeOrEnv = value and 0x0F
                }
                2 -> {
                    modeShort = (value and 0x80) != 0
                    periodIndex = value and 0x0F
                }
                3 -> {
                    val lenIdx = (value ushr 3) and 0x1F
                    if (enabled) lengthCounter = lengthCounterTable[lenIdx]
                }
            }
        }

        fun sample(): Double {
            if (!enabled || lengthCounter <= 0) return 0.0
            val timerPeriod = noisePeriodTable[periodIndex.coerceIn(0, 15)]
            val freq = CPU_CLOCK_HZ / timerPeriod
            phase += freq / AUDIO_SAMPLE_RATE
            while (phase >= 1.0) {
                phase -= 1.0
                val tapBit = if (modeShort) ((lfsr ushr 6) and 0x01) else ((lfsr ushr 1) and 0x01)
                val feedback = (lfsr and 0x01) xor tapBit
                lfsr = (lfsr ushr 1) or (feedback shl 14)
            }
            val bitOut = if ((lfsr and 0x01) == 0) 1.0 else 0.0
            return bitOut * (volumeOrEnv / 15.0)
        }
    }

    private var prgRom = ByteArray(0)
    private var chrRom = ByteArray(0x2000)
    private val prgRam = ByteArray(0x2000)
    private var mapperId = 0
    private var mirrorMode = MirrorMode.HORIZONTAL
    var isRomLoaded = false
        private set

    private var mmc1Shift = 0x10
    private var mmc1Control = 0x0C
    private var mmc1Chr0 = 0
    private var mmc1Chr1 = 0
    private var mmc1PrgBank = 0

    private var mmc3BankSelect = 0
    private val mmc3Regs = IntArray(8)
    private var mmc3IrqLatch = 0
    private var mmc3IrqCounter = 0
    private var mmc3IrqReload = false
    private var mmc3IrqEnabled = false
    private var mmc3IrqPending = false

    private val ram = ByteArray(0x0800)
    private var a = 0
    private var x = 0
    private var y = 0
    private var sp = 0xFD
    private var pc = 0
    private var status = 0x24

    private val vram = ByteArray(0x0800)
    private val paletteRam = ByteArray(0x20)
    private val oam = ByteArray(0x100)
    private var ppuCtrl = 0
    private var ppuMask = 0
    private var ppuStatus = 0
    private var oamAddr = 0
    private var ppuVramAddr = 0
    private var ppuTempAddr = 0
    private var fineXScroll = 0
    private var scrollX = 0
    private var scrollY = 0
    private var writeLatch = false
    private var ppuDataBuffer = 0
    private var scanline = 0
    private var nmiPending = false

    private val pulse1 = PulseChannel()
    private val pulse2 = PulseChannel()
    private val triangle = TriangleChannel()
    private val noise = NoiseChannel()
    private var apuStatusReg = 0

    private var controllerLatch = 0
    private var controllerShift = 0
    private var buttonMask = 0

    val frameBuffer = IntArray(SCREEN_WIDTH * SCREEN_HEIGHT) { 0xFF000000.toInt() }
    val audioBuffer = ShortArray(SAMPLES_PER_FRAME)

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

        mirrorMode = if ((flags6 and 0x01) != 0) MirrorMode.VERTICAL else MirrorMode.HORIZONTAL
        val hasTrainer = (flags6 and 0x04) != 0
        mapperId = (flags7 and 0xF0) or ((flags6 and 0xF0) ushr 4)

        if (prgBanks == 0) return false

        var offset = 16 + if (hasTrainer) 512 else 0
        val prgSize = prgBanks * 0x4000
        if (offset + prgSize > bytes.size) return false

        prgRom = bytes.copyOfRange(offset, offset + prgSize)
        offset += prgSize

        chrRom = if (chrBanks > 0) {
            val chrSize = chrBanks * 0x2000
            if (offset + chrSize <= bytes.size) {
                bytes.copyOfRange(offset, offset + chrSize)
            } else {
                ByteArray(chrSize)
            }
        } else {
            ByteArray(0x2000)
        }

        isRomLoaded = true
        reset()
        return true
    }

    fun reset() {
        ram.fill(0)
        prgRam.fill(0)
        vram.fill(0)
        paletteRam.fill(0)
        oam.fill(0)
        frameBuffer.fill(0xFF000000.toInt())
        audioBuffer.fill(0)

        mmc1Shift = 0x10
        mmc1Control = 0x0C
        mmc1Chr0 = 0
        mmc1Chr1 = 0
        mmc1PrgBank = 0

        mmc3BankSelect = 0
        mmc3Regs.fill(0)
        mmc3IrqLatch = 0
        mmc3IrqCounter = 0
        mmc3IrqReload = false
        mmc3IrqEnabled = false
        mmc3IrqPending = false

        a = 0
        x = 0
        y = 0
        sp = 0xFD
        status = 0x24
        ppuCtrl = 0
        ppuMask = 0
        ppuStatus = 0
        oamAddr = 0
        ppuVramAddr = 0
        ppuTempAddr = 0
        fineXScroll = 0
        scrollX = 0
        scrollY = 0
        writeLatch = false
        ppuDataBuffer = 0
        scanline = 0
        nmiPending = false
        controllerLatch = 0
        controllerShift = 0

        pulse1.enabled = false
        pulse2.enabled = false
        triangle.enabled = false
        noise.enabled = false
        noise.lfsr = 1
        apuStatusReg = 0

        pc = readCpu16(0xFFFC)
    }

    fun setButtons(mask: Int) {
        buttonMask = mask
    }

    fun exportStateBytes(): ByteArray {
        val cpuInts = intArrayOf(
            a, x, y, sp, pc, status,
            if (nmiPending) 1 else 0,
            controllerLatch, controllerShift
        )
        val ppuInts = intArrayOf(
            ppuCtrl, ppuMask, ppuStatus, oamAddr, ppuVramAddr, ppuTempAddr,
            fineXScroll, scrollX, scrollY, if (writeLatch) 1 else 0,
            ppuDataBuffer, scanline
        )
        val mapperInts = intArrayOf(
            mapperId, mirrorMode.ordinal,
            mmc1Shift, mmc1Control, mmc1Chr0, mmc1Chr1, mmc1PrgBank,
            mmc3BankSelect,
            mmc3Regs[0], mmc3Regs[1], mmc3Regs[2], mmc3Regs[3],
            mmc3Regs[4], mmc3Regs[5], mmc3Regs[6], mmc3Regs[7],
            mmc3IrqLatch, mmc3IrqCounter,
            if (mmc3IrqReload) 1 else 0,
            if (mmc3IrqEnabled) 1 else 0,
            if (mmc3IrqPending) 1 else 0
        )
        return SaveStateManager.encodeState(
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

    fun importStateBytes(bytes: ByteArray): Boolean {
        val decoded = SaveStateManager.decodeState(bytes) ?: return false
        if (decoded.ram.size != ram.size ||
            decoded.prgRam.size != prgRam.size ||
            decoded.vram.size != vram.size ||
            decoded.paletteRam.size != paletteRam.size ||
            decoded.oam.size != oam.size ||
            decoded.chrRom.size != chrRom.size
        ) {
            return false
        }

        System.arraycopy(decoded.ram, 0, ram, 0, ram.size)
        System.arraycopy(decoded.prgRam, 0, prgRam, 0, prgRam.size)
        System.arraycopy(decoded.vram, 0, vram, 0, vram.size)
        System.arraycopy(decoded.paletteRam, 0, paletteRam, 0, paletteRam.size)
        System.arraycopy(decoded.oam, 0, oam, 0, oam.size)
        System.arraycopy(decoded.chrRom, 0, chrRom, 0, chrRom.size)

        if (decoded.cpuInts.size >= 9) {
            a = decoded.cpuInts[0]
            x = decoded.cpuInts[1]
            y = decoded.cpuInts[2]
            sp = decoded.cpuInts[3]
            pc = decoded.cpuInts[4]
            status = decoded.cpuInts[5]
            nmiPending = decoded.cpuInts[6] != 0
            controllerLatch = decoded.cpuInts[7]
            controllerShift = decoded.cpuInts[8]
        }
        if (decoded.ppuInts.size >= 12) {
            ppuCtrl = decoded.ppuInts[0]
            ppuMask = decoded.ppuInts[1]
            ppuStatus = decoded.ppuInts[2]
            oamAddr = decoded.ppuInts[3]
            ppuVramAddr = decoded.ppuInts[4]
            ppuTempAddr = decoded.ppuInts[5]
            fineXScroll = decoded.ppuInts[6]
            scrollX = decoded.ppuInts[7]
            scrollY = decoded.ppuInts[8]
            writeLatch = decoded.ppuInts[9] != 0
            ppuDataBuffer = decoded.ppuInts[10]
            scanline = decoded.ppuInts[11]
        }
        if (decoded.mapperInts.size >= 21) {
            mapperId = decoded.mapperInts[0]
            mirrorMode = MirrorMode.entries.getOrElse(decoded.mapperInts[1]) { MirrorMode.HORIZONTAL }
            mmc1Shift = decoded.mapperInts[2]
            mmc1Control = decoded.mapperInts[3]
            mmc1Chr0 = decoded.mapperInts[4]
            mmc1Chr1 = decoded.mapperInts[5]
            mmc1PrgBank = decoded.mapperInts[6]
            mmc3BankSelect = decoded.mapperInts[7]
            for (i in 0 until 8) mmc3Regs[i] = decoded.mapperInts[8 + i]
            mmc3IrqLatch = decoded.mapperInts[16]
            mmc3IrqCounter = decoded.mapperInts[17]
            mmc3IrqReload = decoded.mapperInts[18] != 0
            mmc3IrqEnabled = decoded.mapperInts[19] != 0
            mmc3IrqPending = decoded.mapperInts[20] != 0
        }
        return true
    }

    fun stepFrame() {
        if (!isRomLoaded) {
            audioBuffer.fill(0)
            return
        }

        for (line in 0 until 262) {
            scanline = line
            if (line == 0) {
                ppuStatus = ppuStatus and 0x1F
            }

            if (line in 0 until SCREEN_HEIGHT) {
                if (mapperId == 4) {
                    clockMmc3ScanlineCounter()
                }
                renderScanline(line)
                stepCpuCycles(114)
            } else if (line == 241) {
                ppuStatus = ppuStatus or 0x80
                if ((ppuCtrl and 0x80) != 0) {
                    nmiPending = true
                }
                stepCpuCycles(114)
            } else {
                stepCpuCycles(114)
            }
        }

        synthesizeAudioFrame()
    }

    private fun synthesizeAudioFrame() {
        for (i in 0 until SAMPLES_PER_FRAME) {
            val p1 = pulse1.sample()
            val p2 = pulse2.sample()
            val tri = triangle.sample()
            val ns = noise.sample()

            val mixed = ((p1 * 0.28) + (p2 * 0.28) + (tri * 0.26) + (ns * 0.18)).coerceIn(-1.0, 1.0)
            audioBuffer[i] = (mixed * Short.MAX_VALUE).toInt().toShort()
        }
    }

    private fun clockMmc3ScanlineCounter() {
        val renderingEnabled = (ppuMask and 0x18) != 0
        if (!renderingEnabled) return

        if (mmc3IrqCounter == 0 || mmc3IrqReload) {
            mmc3IrqCounter = mmc3IrqLatch
            mmc3IrqReload = false
        } else {
            mmc3IrqCounter--
        }

        if (mmc3IrqCounter == 0 && mmc3IrqEnabled) {
            mmc3IrqPending = true
        }
    }

    private fun stepCpuCycles(targetCycles: Int) {
        var cycles = 0
        while (cycles < targetCycles) {
            if (nmiPending) {
                nmiPending = false
                triggerInterrupt(0xFFFA)
                cycles += 7
                continue
            }
            if (mmc3IrqPending && (status and 0x04) == 0) {
                mmc3IrqPending = false
                triggerInterrupt(0xFFFE)
                cycles += 7
                continue
            }
            cycles += executeInstruction()
        }
    }

    private fun triggerInterrupt(vectorAddr: Int) {
        push16(pc)
        push8((status or 0x20) and 0xEF)
        status = status or 0x04
        pc = readCpu16(vectorAddr)
    }

    private fun readCpu8(addr: Int): Int {
        val a16 = addr and 0xFFFF
        return when {
            a16 < 0x2000 -> ram[a16 and 0x07FF].toInt() and 0xFF
            a16 < 0x4000 -> readPpuRegister(0x2000 + (a16 and 0x07))
            a16 == 0x4015 -> {
                var s = 0
                if (pulse1.lengthCounter > 0) s = s or 0x01
                if (pulse2.lengthCounter > 0) s = s or 0x02
                if (triangle.lengthCounter > 0) s = s or 0x04
                if (noise.lengthCounter > 0) s = s or 0x08
                s
            }
            a16 == 0x4016 -> {
                val bit = if ((controllerLatch and 0x01) != 0) {
                    buttonMask and 0x01
                } else {
                    val v = controllerShift and 0x01
                    controllerShift = controllerShift ushr 1
                    v
                }
                bit or 0x40
            }
            a16 < 0x4020 -> 0
            a16 in 0x6000..0x7FFF -> prgRam[a16 - 0x6000].toInt() and 0xFF
            a16 >= 0x8000 -> readPrg(a16)
            else -> 0
        }
    }

    private fun writeCpu8(addr: Int, value: Int) {
        val a16 = addr and 0xFFFF
        val v = value and 0xFF
        when {
            a16 < 0x2000 -> ram[a16 and 0x07FF] = v.toByte()
            a16 < 0x4000 -> writePpuRegister(0x2000 + (a16 and 0x07), v)
            a16 in 0x4000..0x4003 -> pulse1.writeReg(a16 - 0x4000, v)
            a16 in 0x4004..0x4007 -> pulse2.writeReg(a16 - 0x4004, v)
            a16 in 0x4008..0x400B -> triangle.writeReg(a16 - 0x4008, v)
            a16 in 0x400C..0x400F -> noise.writeReg(a16 - 0x400C, v)
            a16 == 0x4014 -> {
                val base = v shl 8
                for (i in 0 until 256) {
                    oam[(oamAddr + i) and 0xFF] = readCpu8(base + i).toByte()
                }
            }
            a16 == 0x4015 -> {
                apuStatusReg = v
                pulse1.enabled = (v and 0x01) != 0
                pulse2.enabled = (v and 0x02) != 0
                triangle.enabled = (v and 0x04) != 0
                noise.enabled = (v and 0x08) != 0
                if (!pulse1.enabled) pulse1.lengthCounter = 0
                if (!pulse2.enabled) pulse2.lengthCounter = 0
                if (!triangle.enabled) triangle.lengthCounter = 0
                if (!noise.enabled) noise.lengthCounter = 0
            }
            a16 == 0x4016 -> {
                val prevLatch = controllerLatch
                controllerLatch = v and 0x01
                if (prevLatch != 0 && controllerLatch == 0) {
                    controllerShift = buttonMask
                }
            }
            a16 in 0x6000..0x7FFF -> prgRam[a16 - 0x6000] = v.toByte()
            a16 >= 0x8000 -> writeMapperRegister(a16, v)
        }
    }

    private fun readCpu16(addr: Int): Int {
        val lo = readCpu8(addr)
        val hi = readCpu8((addr + 1) and 0xFFFF)
        return (hi shl 8) or lo
    }

    private fun readPrgBank16K(bankIndex: Int, offsetInBank: Int): Int {
        if (prgRom.isEmpty()) return 0
        val totalBanks = (prgRom.size / 0x4000).coerceAtLeast(1)
        val safeBank = ((bankIndex % totalBanks) + totalBanks) % totalBanks
        val idx = (safeBank * 0x4000) + (offsetInBank and 0x3FFF)
        return prgRom[idx % prgRom.size].toInt() and 0xFF
    }

    private fun readPrgBank8K(bankIndex: Int, offsetInBank: Int): Int {
        if (prgRom.isEmpty()) return 0
        val totalBanks = (prgRom.size / 0x2000).coerceAtLeast(1)
        val safeBank = ((bankIndex % totalBanks) + totalBanks) % totalBanks
        val idx = (safeBank * 0x2000) + (offsetInBank and 0x1FFF)
        return prgRom[idx % prgRom.size].toInt() and 0xFF
    }

    private fun readPrg(addr: Int): Int {
        return when (mapperId) {
            1 -> {
                val prgMode = (mmc1Control ushr 2) and 0x03
                val lastBank = ((prgRom.size / 0x4000) - 1).coerceAtLeast(0)
                when (prgMode) {
                    0, 1 -> {
                        val bank32 = mmc1PrgBank ushr 1
                        val fullAddr = (bank32 * 0x8000) + (addr - 0x8000)
                        prgRom.getOrElse(fullAddr % prgRom.size) { 0 }.toInt() and 0xFF
                    }
                    2 -> {
                        if (addr < 0xC000) readPrgBank16K(0, addr - 0x8000)
                        else readPrgBank16K(mmc1PrgBank, addr - 0xC000)
                    }
                    else -> {
                        if (addr < 0xC000) readPrgBank16K(mmc1PrgBank, addr - 0x8000)
                        else readPrgBank16K(lastBank, addr - 0xC000)
                    }
                }
            }
            4 -> {
                val total8KBanks = (prgRom.size / 0x2000).coerceAtLeast(1)
                val secondLast = (total8KBanks - 2).coerceAtLeast(0)
                val last = (total8KBanks - 1).coerceAtLeast(0)
                val prgSwap = (mmc3BankSelect and 0x40) != 0

                when {
                    addr < 0xA000 -> {
                        val bank = if (!prgSwap) mmc3Regs[6] else secondLast
                        readPrgBank8K(bank, addr - 0x8000)
                    }
                    addr < 0xC000 -> readPrgBank8K(mmc3Regs[7], addr - 0xA000)
                    addr < 0xE000 -> {
                        val bank = if (!prgSwap) secondLast else mmc3Regs[6]
                        readPrgBank8K(bank, addr - 0xC000)
                    }
                    else -> readPrgBank8K(last, addr - 0xE000)
                }
            }
            else -> {
                if (prgRom.isEmpty()) 0
                else prgRom[(addr - 0x8000) % prgRom.size].toInt() and 0xFF
            }
        }
    }

    private fun readChr(addr: Int): Int {
        if (chrRom.isEmpty()) return 0
        val a13 = addr and 0x1FFF
        return when (mapperId) {
            1 -> {
                val chrMode = (mmc1Control and 0x10) != 0
                if (!chrMode) {
                    val bank8 = mmc1Chr0 ushr 1
                    val idx = (bank8 * 0x2000) + a13
                    chrRom[idx % chrRom.size].toInt() and 0xFF
                } else {
                    val bank4 = if (a13 < 0x1000) mmc1Chr0 else mmc1Chr1
                    val idx = (bank4 * 0x1000) + (a13 and 0x0FFF)
                    chrRom[idx % chrRom.size].toInt() and 0xFF
                }
            }
            4 -> {
                val chrSwap = (mmc3BankSelect and 0x80) != 0
                val bank1K = if (!chrSwap) {
                    when {
                        a13 < 0x0800 -> (mmc3Regs[0] and 0xFE) + ((a13 ushr 10) and 0x01)
                        a13 < 0x1000 -> (mmc3Regs[1] and 0xFE) + ((a13 ushr 10) and 0x01)
                        a13 < 0x1400 -> mmc3Regs[2]
                        a13 < 0x1800 -> mmc3Regs[3]
                        a13 < 0x1C00 -> mmc3Regs[4]
                        else -> mmc3Regs[5]
                    }
                } else {
                    when {
                        a13 < 0x0400 -> mmc3Regs[2]
                        a13 < 0x0800 -> mmc3Regs[3]
                        a13 < 0x0C00 -> mmc3Regs[4]
                        a13 < 0x1000 -> mmc3Regs[5]
                        a13 < 0x1800 -> (mmc3Regs[0] and 0xFE) + ((a13 ushr 10) and 0x01)
                        else -> (mmc3Regs[1] and 0xFE) + ((a13 ushr 10) and 0x01)
                    }
                }
                val idx = (bank1K * 0x0400) + (a13 and 0x03FF)
                chrRom[idx % chrRom.size].toInt() and 0xFF
            }
            else -> chrRom[a13 % chrRom.size].toInt() and 0xFF
        }
    }

    private fun writeChr(addr: Int, value: Int) {
        if (chrRom.isEmpty()) return
        val a13 = addr and 0x1FFF
        val idx = when (mapperId) {
            1 -> {
                val chrMode = (mmc1Control and 0x10) != 0
                if (!chrMode) {
                    val bank8 = mmc1Chr0 ushr 1
                    ((bank8 * 0x2000) + a13) % chrRom.size
                } else {
                    val bank4 = if (a13 < 0x1000) mmc1Chr0 else mmc1Chr1
                    ((bank4 * 0x1000) + (a13 and 0x0FFF)) % chrRom.size
                }
            }
            4 -> {
                val chrSwap = (mmc3BankSelect and 0x80) != 0
                val bank1K = if (!chrSwap) {
                    when {
                        a13 < 0x0800 -> (mmc3Regs[0] and 0xFE) + ((a13 ushr 10) and 0x01)
                        a13 < 0x1000 -> (mmc3Regs[1] and 0xFE) + ((a13 ushr 10) and 0x01)
                        a13 < 0x1400 -> mmc3Regs[2]
                        a13 < 0x1800 -> mmc3Regs[3]
                        a13 < 0x1C00 -> mmc3Regs[4]
                        else -> mmc3Regs[5]
                    }
                } else {
                    when {
                        a13 < 0x0400 -> mmc3Regs[2]
                        a13 < 0x0800 -> mmc3Regs[3]
                        a13 < 0x0C00 -> mmc3Regs[4]
                        a13 < 0x1000 -> mmc3Regs[5]
                        a13 < 0x1800 -> (mmc3Regs[0] and 0xFE) + ((a13 ushr 10) and 0x01)
                        else -> (mmc3Regs[1] and 0xFE) + ((a13 ushr 10) and 0x01)
                    }
                }
                ((bank1K * 0x0400) + (a13 and 0x03FF)) % chrRom.size
            }
            else -> a13 % chrRom.size
        }
        chrRom[idx] = value.toByte()
    }

    private fun writeMapperRegister(addr: Int, value: Int) {
        when (mapperId) {
            1 -> writeMmc1(addr, value)
            4 -> writeMmc3(addr, value)
        }
    }

    private fun writeMmc1(addr: Int, value: Int) {
        if ((value and 0x80) != 0) {
            mmc1Shift = 0x10
            mmc1Control = mmc1Control or 0x0C
            return
        }

        val bit = value and 0x01
        val completed = (mmc1Shift and 0x01) != 0
        mmc1Shift = (mmc1Shift ushr 1) or (bit shl 4)

        if (completed) {
            val regData = mmc1Shift and 0x1F
            mmc1Shift = 0x10
            when (addr) {
                in 0x8000..0x9FFF -> {
                    mmc1Control = regData
                    mirrorMode = when (regData and 0x03) {
                        0 -> MirrorMode.SINGLE_SCREEN_LOW
                        1 -> MirrorMode.SINGLE_SCREEN_HIGH
                        2 -> MirrorMode.VERTICAL
                        else -> MirrorMode.HORIZONTAL
                    }
                }
                in 0xA000..0xBFFF -> mmc1Chr0 = regData
                in 0xC000..0xDFFF -> mmc1Chr1 = regData
                in 0xE000..0xFFFF -> mmc1PrgBank = regData and 0x0F
            }
        }
    }

    private fun writeMmc3(addr: Int, value: Int) {
        val even = (addr and 0x01) == 0
        when (addr) {
            in 0x8000..0x9FFF -> {
                if (even) {
                    mmc3BankSelect = value
                } else {
                    val regIdx = mmc3BankSelect and 0x07
                    mmc3Regs[regIdx] = value
                }
            }
            in 0xA000..0xBFFF -> {
                if (even) {
                    mirrorMode = if ((value and 0x01) != 0) {
                        MirrorMode.HORIZONTAL
                    } else {
                        MirrorMode.VERTICAL
                    }
                }
            }
            in 0xC000..0xDFFF -> {
                if (even) {
                    mmc3IrqLatch = value
                } else {
                    mmc3IrqReload = true
                }
            }
            in 0xE000..0xFFFF -> {
                if (even) {
                    mmc3IrqEnabled = false
                    mmc3IrqPending = false
                } else {
                    mmc3IrqEnabled = true
                }
            }
        }
    }

    private fun readPpuRegister(reg: Int): Int {
        return when (reg) {
            0x2002 -> {
                val res = (ppuStatus and 0xE0) or (ppuDataBuffer and 0x1F)
                ppuStatus = ppuStatus and 0x7F
                writeLatch = false
                res
            }
            0x2004 -> oam[oamAddr].toInt() and 0xFF
            0x2007 -> {
                val addr = ppuVramAddr and 0x3FFF
                val data = if (addr >= 0x3F00) {
                    readPpuMem(addr)
                } else {
                    val buffered = ppuDataBuffer
                    ppuDataBuffer = readPpuMem(addr)
                    buffered
                }
                ppuVramAddr = (ppuVramAddr + if ((ppuCtrl and 0x04) != 0) 32 else 1) and 0x7FFF
                data
            }
            else -> 0
        }
    }

    private fun writePpuRegister(reg: Int, value: Int) {
        when (reg) {
            0x2000 -> {
                ppuCtrl = value
                ppuTempAddr = (ppuTempAddr and 0xF3FF) or ((value and 0x03) shl 10)
            }
            0x2001 -> ppuMask = value
            0x2003 -> oamAddr = value
            0x2004 -> {
                oam[oamAddr] = value.toByte()
                oamAddr = (oamAddr + 1) and 0xFF
            }
            0x2005 -> {
                if (!writeLatch) {
                    scrollX = value
                    fineXScroll = value and 0x07
                    ppuTempAddr = (ppuTempAddr and 0xFFE0) or ((value ushr 3) and 0x1F)
                    writeLatch = true
                } else {
                    scrollY = value
                    ppuTempAddr = (ppuTempAddr and 0x8C1F) or
                        ((value and 0x07) shl 12) or
                        (((value ushr 3) and 0x1F) shl 5)
                    writeLatch = false
                }
            }
            0x2006 -> {
                if (!writeLatch) {
                    ppuTempAddr = (ppuTempAddr and 0x00FF) or ((value and 0x3F) shl 8)
                    writeLatch = true
                } else {
                    ppuTempAddr = (ppuTempAddr and 0xFF00) or value
                    ppuVramAddr = ppuTempAddr
                    writeLatch = false
                }
            }
            0x2007 -> {
                writePpuMem(ppuVramAddr and 0x3FFF, value)
                ppuVramAddr = (ppuVramAddr + if ((ppuCtrl and 0x04) != 0) 32 else 1) and 0x7FFF
            }
        }
    }

    private fun mirrorNametable(addr: Int): Int {
        val offset = (addr - 0x2000) and 0x0FFF
        val table = offset / 0x0400
        val inner = offset % 0x0400
        val mappedTable = when (mirrorMode) {
            MirrorMode.HORIZONTAL -> (table ushr 1) and 0x01
            MirrorMode.VERTICAL -> table and 0x01
            MirrorMode.SINGLE_SCREEN_LOW -> 0
            MirrorMode.SINGLE_SCREEN_HIGH -> 1
        }
        return (mappedTable * 0x0400) + inner
    }

    private fun readPpuMem(addr: Int): Int {
        val a14 = addr and 0x3FFF
        return when {
            a14 < 0x2000 -> readChr(a14)
            a14 < 0x3F00 -> vram[mirrorNametable(a14)].toInt() and 0xFF
            else -> {
                var palAddr = a14 and 0x1F
                if (palAddr == 0x10 || palAddr == 0x14 || palAddr == 0x18 || palAddr == 0x1C) {
                    palAddr -= 0x10
                }
                paletteRam[palAddr].toInt() and 0x3F
            }
        }
    }

    private fun writePpuMem(addr: Int, value: Int) {
        val a14 = addr and 0x3FFF
        when {
            a14 < 0x2000 -> writeChr(a14, value)
            a14 < 0x3F00 -> vram[mirrorNametable(a14)] = value.toByte()
            else -> {
                var palAddr = a14 and 0x1F
                if (palAddr == 0x10 || palAddr == 0x14 || palAddr == 0x18 || palAddr == 0x1C) {
                    palAddr -= 0x10
                }
                paletteRam[palAddr] = (value and 0x3F).toByte()
            }
        }
    }

    private fun renderScanline(yLine: Int) {
        val bgPatternBase = if ((ppuCtrl and 0x10) != 0) 0x1000 else 0x0000
        val sprPatternBase = if ((ppuCtrl and 0x08) != 0) 0x1000 else 0x0000
        val baseNametable = (ppuCtrl and 0x03) shl 10
        val universalBgColor = nesPalette[paletteRam[0].toInt() and 0x3F]

        val rowStart = yLine * SCREEN_WIDTH
        if ((ppuMask and 0x08) == 0) {
            for (xCol in 0 until SCREEN_WIDTH) {
                frameBuffer[rowStart + xCol] = universalBgColor
            }
        } else {
            val scrolledY = (yLine + scrollY) % 240
            val coarseY = scrolledY / 8
            val fineY = scrolledY % 8

            for (xCol in 0 until SCREEN_WIDTH) {
                val scrolledX = (xCol + scrollX) and 0xFF
                val coarseX = scrolledX / 8
                val fineX = scrolledX % 8

                val ntAddr = 0x2000 + baseNametable + (coarseY * 32) + coarseX
                val tileIndex = readPpuMem(ntAddr)

                val attrAddr = 0x2000 + baseNametable + 0x03C0 + ((coarseY / 4) * 8) + (coarseX / 4)
                val attrByte = readPpuMem(attrAddr)
                val shift = (((coarseY % 4) / 2) shl 1) + ((coarseX % 4) / 2)
                val paletteIdx = (attrByte ushr shift) and 0x03

                val tileAddr = bgPatternBase + (tileIndex * 16) + fineY
                val loBit = (readPpuMem(tileAddr) ushr (7 - fineX)) and 0x01
                val hiBit = (readPpuMem(tileAddr + 8) ushr (7 - fineX)) and 0x01
                val colorId = (hiBit shl 1) or loBit

                val rgb = if (colorId == 0) {
                    universalBgColor
                } else {
                    val palEntry = readPpuMem(0x3F00 + (paletteIdx * 4) + colorId)
                    nesPalette[palEntry and 0x3F]
                }
                frameBuffer[rowStart + xCol] = rgb
            }
        }

        if ((ppuMask and 0x10) != 0) {
            for (i in 0 until 64) {
                val idx = i * 4
                val sprY = (oam[idx].toInt() and 0xFF) + 1
                if (yLine < sprY || yLine >= sprY + 8) continue

                val tileIdx = oam[idx + 1].toInt() and 0xFF
                val attr = oam[idx + 2].toInt() and 0xFF
                val sprX = oam[idx + 3].toInt() and 0xFF

                val palIdx = attr and 0x03
                val behindBg = (attr and 0x20) != 0
                val flipH = (attr and 0x40) != 0
                val flipV = (attr and 0x80) != 0

                val rowInTile = if (flipV) 7 - (yLine - sprY) else (yLine - sprY)
                val tileAddr = sprPatternBase + (tileIdx * 16) + rowInTile
                val plane0 = readPpuMem(tileAddr)
                val plane1 = readPpuMem(tileAddr + 8)

                for (px in 0 until 8) {
                    val targetX = sprX + px
                    if (targetX >= SCREEN_WIDTH) continue
                    val bitPos = if (flipH) px else (7 - px)
                    val colorId = (((plane1 ushr bitPos) and 0x01) shl 1) or ((plane0 ushr bitPos) and 0x01)
                    if (colorId == 0) continue

                    if (i == 0 && (ppuMask and 0x08) != 0 && frameBuffer[rowStart + targetX] != universalBgColor) {
                        ppuStatus = ppuStatus or 0x40
                    }

                    if (!behindBg || frameBuffer[rowStart + targetX] == universalBgColor) {
                        val palEntry = readPpuMem(0x3F10 + (palIdx * 4) + colorId)
                        frameBuffer[rowStart + targetX] = nesPalette[palEntry and 0x3F]
                    }
                }
            }
        }
    }

    private fun push8(val8: Int) {
        ram[0x0100 + sp] = (val8 and 0xFF).toByte()
        sp = (sp - 1) and 0xFF
    }

    private fun pop8(): Int {
        sp = (sp + 1) and 0xFF
        return ram[0x0100 + sp].toInt() and 0xFF
    }

    private fun push16(val16: Int) {
        push8((val16 ushr 8) and 0xFF)
        push8(val16 and 0xFF)
    }

    private fun pop16(): Int {
        val lo = pop8()
        val hi = pop8()
        return (hi shl 8) or lo
    }

    private fun setZN(value: Int) {
        val v = value and 0xFF
        status = if (v == 0) status or 0x02 else status and 0xFD
        status = if ((v and 0x80) != 0) status or 0x80 else status and 0x7F
    }

    private fun carry(): Int = status and 0x01
    private fun setCarry(c: Boolean) {
        status = if (c) status or 0x01 else status and 0xFE
    }

    private fun fetch8(): Int {
        val v = readCpu8(pc)
        pc = (pc + 1) and 0xFFFF
        return v
    }

    private fun fetch16(): Int {
        val lo = fetch8()
        val hi = fetch8()
        return (hi shl 8) or lo
    }

    private fun addrZp(): Int = fetch8()
    private fun addrZpX(): Int = (fetch8() + x) and 0xFF
    private fun addrZpY(): Int = (fetch8() + y) and 0xFF
    private fun addrAbs(): Int = fetch16()
    private fun addrAbsX(): Int = (fetch16() + x) and 0xFFFF
    private fun addrAbsY(): Int = (fetch16() + y) and 0xFFFF
    private fun addrIndX(): Int {
        val ptr = (fetch8() + x) and 0xFF
        val lo = readCpu8(ptr)
        val hi = readCpu8((ptr + 1) and 0xFF)
        return (hi shl 8) or lo
    }
    private fun addrIndY(): Int {
        val ptr = fetch8()
        val lo = readCpu8(ptr)
        val hi = readCpu8((ptr + 1) and 0xFF)
        return (((hi shl 8) or lo) + y) and 0xFFFF
    }

    private fun adc(value: Int) {
        val sum = a + value + carry()
        setCarry(sum > 0xFF)
        val overflow = ((a xor sum) and (value xor sum) and 0x80) != 0
        status = if (overflow) status or 0x40 else status and 0xBF
        a = sum and 0xFF
        setZN(a)
    }

    private fun sbc(value: Int) {
        adc(value xor 0xFF)
    }

    private fun cmp(regVal: Int, memVal: Int) {
        setCarry(regVal >= memVal)
        setZN((regVal - memVal) and 0xFF)
    }

    private fun branch(cond: Boolean): Int {
        val offset = fetch8().toByte().toInt()
        if (cond) {
            pc = (pc + offset) and 0xFFFF
            return 3
        }
        return 2
    }

    private fun executeInstruction(): Int {
        val op = fetch8()
        return when (op) {
            0xEA -> 2
            0xA9 -> { a = fetch8(); setZN(a); 2 }
            0xA5 -> { a = readCpu8(addrZp()); setZN(a); 3 }
            0xB5 -> { a = readCpu8(addrZpX()); setZN(a); 4 }
            0xAD -> { a = readCpu8(addrAbs()); setZN(a); 4 }
            0xBD -> { a = readCpu8(addrAbsX()); setZN(a); 4 }
            0xB9 -> { a = readCpu8(addrAbsY()); setZN(a); 4 }
            0xA1 -> { a = readCpu8(addrIndX()); setZN(a); 6 }
            0xB1 -> { a = readCpu8(addrIndY()); setZN(a); 5 }

            0xA2 -> { x = fetch8(); setZN(x); 2 }
            0xA6 -> { x = readCpu8(addrZp()); setZN(x); 3 }
            0xB6 -> { x = readCpu8(addrZpY()); setZN(x); 4 }
            0xAE -> { x = readCpu8(addrAbs()); setZN(x); 4 }
            0xBE -> { x = readCpu8(addrAbsY()); setZN(x); 4 }

            0xA0 -> { y = fetch8(); setZN(y); 2 }
            0xA4 -> { y = readCpu8(addrZp()); setZN(y); 3 }
            0xB4 -> { y = readCpu8(addrZpX()); setZN(y); 4 }
            0xAC -> { y = readCpu8(addrAbs()); setZN(y); 4 }
            0xBC -> { y = readCpu8(addrAbsX()); setZN(y); 4 }

            0x85 -> { writeCpu8(addrZp(), a); 3 }
            0x95 -> { writeCpu8(addrZpX(), a); 4 }
            0x8D -> { writeCpu8(addrAbs(), a); 4 }
            0x9D -> { writeCpu8(addrAbsX(), a); 5 }
            0x99 -> { writeCpu8(addrAbsY(), a); 5 }
            0x81 -> { writeCpu8(addrIndX(), a); 6 }
            0x91 -> { writeCpu8(addrIndY(), a); 6 }

            0x86 -> { writeCpu8(addrZp(), x); 3 }
            0x96 -> { writeCpu8(addrZpY(), x); 4 }
            0x8E -> { writeCpu8(addrAbs(), x); 4 }
            0x84 -> { writeCpu8(addrZp(), y); 3 }
            0x94 -> { writeCpu8(addrZpX(), y); 4 }
            0x8C -> { writeCpu8(addrAbs(), y); 4 }

            0xAA -> { x = a; setZN(x); 2 }
            0xA8 -> { y = a; setZN(y); 2 }
            0x8A -> { a = x; setZN(a); 2 }
            0x98 -> { a = y; setZN(a); 2 }
            0xBA -> { x = sp; setZN(x); 2 }
            0x9A -> { sp = x; 2 }
            0x48 -> { push8(a); 3 }
            0x68 -> { a = pop8(); setZN(a); 4 }
            0x08 -> { push8(status or 0x30); 3 }
            0x28 -> { status = (pop8() and 0xCF) or 0x20; 4 }

            0x69 -> { adc(fetch8()); 2 }
            0x65 -> { adc(readCpu8(addrZp())); 3 }
            0x75 -> { adc(readCpu8(addrZpX())); 4 }
            0x6D -> { adc(readCpu8(addrAbs())); 4 }
            0x7D -> { adc(readCpu8(addrAbsX())); 4 }
            0x79 -> { adc(readCpu8(addrAbsY())); 4 }
            0x61 -> { adc(readCpu8(addrIndX())); 6 }
            0x71 -> { adc(readCpu8(addrIndY())); 5 }

            0xE9 -> { sbc(fetch8()); 2 }
            0xE5 -> { sbc(readCpu8(addrZp())); 3 }
            0xF5 -> { sbc(readCpu8(addrZpX())); 4 }
            0xED -> { sbc(readCpu8(addrAbs())); 4 }
            0xFD -> { sbc(readCpu8(addrAbsX())); 4 }
            0xF9 -> { sbc(readCpu8(addrAbsY())); 4 }
            0xE1 -> { sbc(readCpu8(addrIndX())); 6 }
            0xF1 -> { sbc(readCpu8(addrIndY())); 5 }

            0x29 -> { a = a and fetch8(); setZN(a); 2 }
            0x25 -> { a = a and readCpu8(addrZp()); setZN(a); 3 }
            0x2D -> { a = a and readCpu8(addrAbs()); setZN(a); 4 }
            0x09 -> { a = a or fetch8(); setZN(a); 2 }
            0x05 -> { a = a or readCpu8(addrZp()); setZN(a); 3 }
            0x0D -> { a = a or readCpu8(addrAbs()); setZN(a); 4 }
            0x49 -> { a = a xor fetch8(); setZN(a); 2 }
            0x45 -> { a = a xor readCpu8(addrZp()); setZN(a); 3 }
            0x4D -> { a = a xor readCpu8(addrAbs()); setZN(a); 4 }

            0xC9 -> { cmp(a, fetch8()); 2 }
            0xC5 -> { cmp(a, readCpu8(addrZp())); 3 }
            0xCD -> { cmp(a, readCpu8(addrAbs())); 4 }
            0xE0 -> { cmp(x, fetch8()); 2 }
            0xE4 -> { cmp(x, readCpu8(addrZp())); 3 }
            0xEC -> { cmp(x, readCpu8(addrAbs())); 4 }
            0xC0 -> { cmp(y, fetch8()); 2 }
            0xC4 -> { cmp(y, readCpu8(addrZp())); 3 }
            0xCC -> { cmp(y, readCpu8(addrAbs())); 4 }

            0xE6 -> { val addr = addrZp(); val v = (readCpu8(addr) + 1) and 0xFF; writeCpu8(addr, v); setZN(v); 5 }
            0xEE -> { val addr = addrAbs(); val v = (readCpu8(addr) + 1) and 0xFF; writeCpu8(addr, v); setZN(v); 6 }
            0xC6 -> { val addr = addrZp(); val v = (readCpu8(addr) - 1) and 0xFF; writeCpu8(addr, v); setZN(v); 5 }
            0xCE -> { val addr = addrAbs(); val v = (readCpu8(addr) - 1) and 0xFF; writeCpu8(addr, v); setZN(v); 6 }
            0xE8 -> { x = (x + 1) and 0xFF; setZN(x); 2 }
            0xC8 -> { y = (y + 1) and 0xFF; setZN(y); 2 }
            0xCA -> { x = (x - 1) and 0xFF; setZN(x); 2 }
            0x88 -> { y = (y - 1) and 0xFF; setZN(y); 2 }

            0x0A -> { setCarry((a and 0x80) != 0); a = (a shl 1) and 0xFF; setZN(a); 2 }
            0x4A -> { setCarry((a and 0x01) != 0); a = a ushr 1; setZN(a); 2 }

            0x18 -> { setCarry(false); 2 }
            0x38 -> { setCarry(true); 2 }
            0x58 -> { status = status and 0xFB; 2 }
            0x78 -> { status = status or 0x04; 2 }
            0xD8 -> { status = status and 0xF7; 2 }
            0xF8 -> { status = status or 0x08; 2 }
            0xB8 -> { status = status and 0xBF; 2 }

            0x10 -> branch((status and 0x80) == 0)
            0x30 -> branch((status and 0x80) != 0)
            0x50 -> branch((status and 0x40) == 0)
            0x70 -> branch((status and 0x40) != 0)
            0x90 -> branch((status and 0x01) == 0)
            0xB0 -> branch((status and 0x01) != 0)
            0xD0 -> branch((status and 0x02) == 0)
            0xF0 -> branch((status and 0x02) != 0)

            0x4C -> { pc = fetch16(); 3 }
            0x6C -> {
                val ptr = fetch16()
                val lo = readCpu8(ptr)
                val hiAddr = (ptr and 0xFF00) or ((ptr + 1) and 0x00FF)
                val hi = readCpu8(hiAddr)
                pc = (hi shl 8) or lo
                5
            }
            0x20 -> {
                val target = fetch16()
                push16((pc - 1) and 0xFFFF)
                pc = target
                6
            }
            0x60 -> {
                pc = (pop16() + 1) and 0xFFFF
                6
            }
            0x40 -> {
                status = (pop8() and 0xCF) or 0x20
                pc = pop16()
                6
            }

            else -> 2
        }
    }
}
