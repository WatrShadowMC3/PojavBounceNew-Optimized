/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Copyright (c) 2015 - 2026 CCBlueX
 *
 * LiquidBounce is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package net.ccbluex.liquidbounce.features.module.modules.render.music

import net.ccbluex.liquidbounce.utils.audio.android.NativeAudioOutput
import net.ccbluex.liquidbounce.utils.audio.parser.NativeAudioCodec
import net.ccbluex.liquidbounce.utils.audio.parser.NativeAudioParser
import net.ccbluex.liquidbounce.utils.audio.parser.PcmAudioParser
import net.ccbluex.liquidbounce.utils.client.logger
import java.io.File
import kotlin.concurrent.thread

/**
 * 本地音乐播放器，走移植过来的原生解码 + 原生输出。
 *
 * - 解码：`libliquidbounce_audiocodec.so`（FFmpeg，支持 mp3/flac/ogg/m4a/wav）
 * - 输出：`libliquidbounce_audioout.so`（AAudio，旧系统回退 OpenSL ES）
 *
 * 不用 Java 层 AudioTrack：上游实测在这个环境里会直接报错，所以必须走 native sink。
 */
object AndroidAudioPlayer {

    private var parser: PcmAudioParser? = null
    private var output: NativeAudioOutput? = null
    private var worker: Thread? = null

    @Volatile
    private var running = false

    @Volatile
    private var currentFile: File? = null

    var available: Boolean = false
        private set
    var playing: Boolean = false
        private set
    var durationMs: Long = 0L
        private set
    var positionMs: Long = 0L
        private set
    var error: String? = null
        private set
    var backend: String = ""
        private set
    var codec: String = ""
        private set

    /** 设备仍打开、只是暂停中，可以直接 resume；stop 之后就是 false。 */
    val canResume: Boolean
        get() = output != null && parser != null && !playing

    /** 探测原生库能否加载；只在第一次调用时真正尝试。 */
    fun init() {
        if (available) return
        available = runCatching {
            NativeAudioCodec.load(null) &&
                NativeAudioCodec.isLoaded()
        }.getOrElse { false }
        if (available) {
            codec = runCatching { NativeAudioCodec.version() }.getOrDefault("")
            logger.info("[Music] 解码器就绪: $codec")
        } else {
            error = runCatching { NativeAudioCodec.describeFailure() }.getOrNull()
                ?: "原生解码库不可用"
            logger.warn("[Music] 解码库不可用: $error")
        }
    }

    fun supportedFormats(): Array<String> =
        runCatching { NativeAudioCodec.formats() }.getOrDefault(emptyArray())

    fun play(file: File): Boolean {
        stop()
        init()
        if (!available) return false

        return try {
            // 先置 running，构造时的取消判定才不会立刻返回 true
            running = true
            val p = NativeAudioParser(file, 0L) { !running }
            val out = NativeAudioOutput.open(p.sampleRate, p.channels)
            out.start()

            parser = p
            output = out
            currentFile = file
            backend = out.backend()
            durationMs = if (p.sampleRate > 0 && p.totalSamples > 0) {
                p.totalSamples * 1000L / p.sampleRate
            } else 0L
            positionMs = 0L
            error = null
            playing = true

            worker = thread(isDaemon = true, name = "LiquidBounce-Music", priority = Thread.MIN_PRIORITY + 2) {
                pump(p, out)
            }
            true
        } catch (t: Throwable) {
            error = t.message?.take(120) ?: t.javaClass.simpleName
            logger.warn("[Music] 播放失败: $error")
            stop()
            false
        }
    }

    /** 解码 → 输出循环。 */
    private fun pump(p: PcmAudioParser, out: NativeAudioOutput) {
        try {
            while (running) {
                // 暂停时不要继续解码，否则进度条会飞、还会白烧 CPU
                if (!playing) {
                    Thread.sleep(20)
                    continue
                }
                val frame = p.readFrame() ?: break
                if (!writeFully(out, frame)) break
                positionMs = if (p.sampleRate > 0) {
                    p.positionSamples * 1000L / p.sampleRate
                } else 0L
            }
        } catch (t: Throwable) {
            if (running) {
                error = t.message?.take(120) ?: t.javaClass.simpleName
            }
        } finally {
            playing = false
            running = false
        }
    }

    /** 复用缓冲，避免每帧分配大数组触发 GC。 */
    private var pcmBuffer = ByteArray(0)

    /** short[] PCM16 → 小端字节流，分块写满设备缓冲。 */
    private fun writeFully(out: NativeAudioOutput, frame: ShortArray): Boolean {
        val need = frame.size * 2
        if (pcmBuffer.size < need) {
            pcmBuffer = ByteArray(need)
        }
        val bytes = pcmBuffer
        var i = 0
        for (s in frame) {
            val v = s.toInt()
            bytes[i++] = (v and 0xFF).toByte()
            bytes[i++] = ((v shr 8) and 0xFF).toByte()
        }
        if (!running) return false
        return out.write(bytes, 0, need)
    }

    fun pause() {
        output?.pause(true)
        playing = false
    }

    fun resume() {
        output?.pause(false)
        playing = true
    }

    fun stop() {
        running = false
        playing = false
        worker = null
        runCatching { parser?.close() }
        parser = null
        runCatching { output?.close() }
        output = null
        positionMs = 0L
        durationMs = 0L
    }

    fun tick() {
        // 进度由 pump 线程更新，这里只做异常态清理
        if (!playing && running && worker?.isAlive != true) {
            running = false
        }
    }

    fun currentName(): String? = currentFile?.nameWithoutExtension
}
