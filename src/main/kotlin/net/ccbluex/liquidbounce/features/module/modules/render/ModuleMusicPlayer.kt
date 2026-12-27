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
package net.ccbluex.liquidbounce.features.module.modules.render

import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.render.music.AndroidAudioPlayer
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleDynamicIsland
import net.ccbluex.liquidbounce.render.clickgui.ClickGuiPalette
import net.ccbluex.liquidbounce.render.clickgui.GuiRender2D
import net.ccbluex.liquidbounce.utils.client.mc
import java.io.File

/**
 * 玻璃风格音乐播放器（截图顶部中间那块）。
 *
 * 扫描配置目录下的音频文件，用 Android MediaPlayer 播放。
 * 控制命令见 `CommandMusic`（`.music play/pause/next/prev/list`）。
 */
object ModuleMusicPlayer : ClientModule(
    "MusicPlayer",
    ModuleCategories.RENDER,
    aliases = listOf("Music", "GlassMusic"),
) {

    private val folder by text("Folder", "music")
    private val offsetX by float("X Offset", -1f, -1f..2000f)   // -1 = 水平居中
    private val offsetY by float("Y Offset", 8f, 0f..2000f)
    private val cardWidth by int("Width", 220, 140..500)
    private val showProgress by boolean("Show Progress", true)
    private val autoPlay by boolean("Auto Play", false)
    // 灵动岛开启时把音乐卡片贴到胶囊正下方，避免两者在屏幕顶部重叠
    private val dockToIsland by boolean("Dock To Island", true)

    private val tracks = mutableListOf<File>()
    private var index = -1
    private var lastScan = 0L

    private val supported = setOf("mp3", "flac", "ogg", "wav", "m4a", "aac")

    /** 相对游戏目录或绝对路径的扫描目录 */
    fun musicDir(): File {
        val f = File(folder)
        return if (f.isAbsolute) f else File(mc.gameDirectory, folder)
    }

    fun refresh() {
        val dir = musicDir()
        tracks.clear()
        if (dir.isDirectory) {
            dir.walkTopDown()
                .filter { it.isFile && it.extension.lowercase() in supported }
                .sortedBy { it.name }
                .forEach { tracks.add(it) }
        }
        lastScan = System.currentTimeMillis()
        if (index >= tracks.size) index = tracks.size - 1
    }

    fun trackCount(): Int = tracks.size

    fun trackNames(): List<String> = tracks.map { it.nameWithoutExtension }

    fun currentIndex(): Int = index

    fun playIndex(i: Int): Boolean {
        if (tracks.isEmpty()) refresh()
        if (tracks.isEmpty()) return false
        index = i.coerceIn(0, tracks.size - 1)
        return AndroidAudioPlayer.play(tracks[index])
    }

    fun toggle(): Boolean {
        return when {
            AndroidAudioPlayer.playing -> {
                AndroidAudioPlayer.pause()
                false
            }
            // 只有设备还开着（暂停中）才 resume；stop 之后必须重新解码播放
            AndroidAudioPlayer.canResume -> {
                AndroidAudioPlayer.resume()
                true
            }
            else -> playIndex(if (index < 0) 0 else index)
        }
    }

    fun next(): Boolean {
        if (tracks.isEmpty()) refresh()
        if (tracks.isEmpty()) return false
        return playIndex((index + 1) % tracks.size)
    }

    fun prev(): Boolean {
        if (tracks.isEmpty()) refresh()
        if (tracks.isEmpty()) return false
        return playIndex(if (index <= 0) tracks.size - 1 else index - 1)
    }

    override fun onEnabled() {
        AndroidAudioPlayer.init()
        refresh()
        if (autoPlay && !AndroidAudioPlayer.playing && tracks.isNotEmpty()) {
            playIndex((index + 1).coerceAtLeast(0))
        }
        super.onEnabled()
    }

    override fun onDisabled() {
        AndroidAudioPlayer.stop()
        super.onDisabled()
    }

    private val renderHandler = handler<OverlayRenderEvent> { event ->
        val ctx = event.context
        val font = mc.font

        // 不在渲染循环里扫描目录：歌曲多时会明显掉帧。需要重扫用 .music refresh
        AndroidAudioPlayer.tick()

        val title = AndroidAudioPlayer.currentName() ?: tracks.getOrNull(index)?.nameWithoutExtension ?: "未在播放"
        val subtitle = when {
            !AndroidAudioPlayer.available -> AndroidAudioPlayer.error ?: "音频不可用"
            AndroidAudioPlayer.playing -> "正在播放"
            AndroidAudioPlayer.positionMs > 0 -> "已暂停"
            else -> "点击 .music play 开始"
        }

        val padH = 10
        val padV = 8
        val cover = 28
        val w = cardWidth
        val progressH = if (showProgress) 6 else 0
        val h = padV * 2 + cover + if (showProgress) 6 + progressH else 0

        val screenW = ctx.guiWidth()
        var x = if (offsetX < 0f) (screenW - w) / 2f else offsetX
        var y = offsetY
        if (dockToIsland) {
            ModuleDynamicIsland.dockAnchor()?.let { (centerX, bottomY) ->
                val maxCardX = (screenW - w).coerceAtLeast(0).toFloat()
                x = (centerX - w / 2f).coerceIn(0f, maxCardX)
                y = bottomY + 6f
            }
        }

        GuiRender2D.fillRoundedRect(ctx, x.toInt(), y.toInt(), w, h, 6, 0x99000000.toInt())
        GuiRender2D.strokeRoundedRect(ctx, x.toInt(), y.toInt(), w, h, 6, 1, 0x2EFFFFFF)

        // 封面：强调色方块 + 圆角
        GuiRender2D.fillRoundedRect(ctx, (x + padH).toInt(), (y + padV).toInt(), cover, cover, 6, ClickGuiPalette.ACCENT)

        val textX = x + padH + cover + 8
        ctx.text(font, GuiRender2D.ellipsize(ctx, title, (w - (textX - x) - padH).toInt()), textX.toInt(), (y + padV + 2).toInt(), ClickGuiPalette.TEXT, false)
        ctx.text(font, GuiRender2D.ellipsize(ctx, subtitle, (w - (textX - x) - padH).toInt()), textX.toInt(), (y + padV + 4 + font.lineHeight).toInt(), ClickGuiPalette.TEXT_DIMMED, false)

        if (showProgress) {
            val barY = y + padV + cover + 6
            val barX = x + padH
            val barW = w - padH * 2
            GuiRender2D.fillRoundedRect(ctx, barX.toInt(), barY.toInt(), barW, progressH, progressH / 2, 0x40FFFFFF)

            val dur = AndroidAudioPlayer.durationMs
            if (dur > 0) {
                val ratio = (AndroidAudioPlayer.positionMs.toFloat() / dur).coerceIn(0f, 1f)
                val fillW = (barW * ratio).toInt()
                if (fillW > 0) {
                    GuiRender2D.fillRoundedRect(ctx, barX.toInt(), barY.toInt(), fillW, progressH, progressH / 2, ClickGuiPalette.ACCENT)
                }
            }
        }
    }
}
