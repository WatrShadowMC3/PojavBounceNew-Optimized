/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Copyright (c) 2015 - 2026 CCBlueX
 *
 * LiquidBounce is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * LiquidBounce is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with LiquidBounce. If not, see <https://www.gnu.org/licenses/>.
 */
package net.ccbluex.liquidbounce.features.module.modules.render

import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.drawRoundedRect
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.utils.client.mc
import kotlin.math.roundToInt

/**
 * HUD Info — 左上角的 "Logo | FPS | Ping" 指示条（参考截图样式）。
 *
 * 圆角胶囊底 + 三段文本：客户端名、帧率、延迟。
 * 延迟取自玩家列表里自己的 latency（服务端报告值）。
 */
object ModuleHudInfo : ClientModule("HudInfo", ModuleCategories.RENDER, aliases = listOf("FPS Ping", "帧率延迟")) {

    private val posX by float("Pos X", 14f, 0f..1200f)
    private val posY by float("Pos Y", 48f, 0f..600f)
    private val paddingH by float("Padding H", 8f, 2f..20f)
    private val paddingV by float("Padding V", 5f, 1f..12f)
    private val radius by float("Radius", 3f, 0f..10f)
    private val textScale by float("Text Scale", 1.0f, 0.5f..1.5f)
    private val gap by float("Gap", 8f, 2f..20f)

    private val bg by color("Background", Color4b(20, 20, 26, 210))
    private val textMain by color("Text Main", Color4b(235, 235, 240, 255))
    private val textSub by color("Text Sub", Color4b(160, 160, 175, 255))

    private val showLogo by boolean("Show Logo", true)
    private val showFps by boolean("Show FPS", true)
    private val showPing by boolean("Show Ping", true)

    private val logoText by text("Logo Text", "Liquidbounce")
    private val showDot by boolean("Logo Dot", true)

    private val fpsGood by color("FPS Good", Color4b(90, 220, 130, 255))
    private val fpsWarn by color("FPS Warn", Color4b(230, 190, 80, 255))
    private val fpsBad by color("FPS Bad", Color4b(240, 90, 90, 255))

    private val pingGood by color("Ping Good", Color4b(90, 220, 130, 255))
    private val pingWarn by color("Ping Warn", Color4b(230, 190, 80, 255))
    private val pingBad by color("Ping Bad", Color4b(240, 90, 90, 255))

    private val fpsWarnAt by int("FPS Warn Below", 60, 10..120)
    private val fpsBadAt by int("FPS Bad Below", 30, 5..120)
    private val pingWarnAt by int("Ping Warn Above", 80, 10..500)
    private val pingBadAt by int("Ping Bad Above", 150, 10..500)

    private fun selfLatency(): Int? = runCatching {
        val conn = mc.connection ?: return null
        val selfName = mc.player?.gameProfile?.name
        conn.onlinePlayers
            .firstOrNull { it.profile.name == selfName }
            ?.latency
    }.getOrNull()

    private fun fpsColor(fps: Int) = when {
        fps >= fpsWarnAt -> fpsGood
        fps >= fpsBadAt -> fpsWarn
        else -> fpsBad
    }

    private fun pingColor(ping: Int) = when {
        ping < pingWarnAt -> pingGood
        ping < pingBadAt -> pingWarn
        else -> pingBad
    }

    private val overlayHandler = handler<OverlayRenderEvent> { event ->
        val ctx = event.context
        val font = mc.font
        val fps = try {
            mc.fps
        } catch (_: Throwable) {
            60
        }
        val ping = selfLatency()

        val scale = textScale.coerceIn(0.5f, 1.5f)

        val parts = buildList {
            if (showLogo) add(logoText to textMain)
            if (showFps) add("${fps} fps" to fpsColor(fps))
            if (showPing && ping != null) add("${ping} ms" to pingColor(ping))
        }
        if (parts.isEmpty()) return@handler

        // 原始（未缩放）字号下的度量，再乘 scale 得到实际占位。
        // FPS/Ping 数字是变长的，按最大位数量宽，数字变化时框不会忽宽忽窄或溢出。
        val lhScaled = font.lineHeight * scale
        val maxWidthFor = { text: String, min: String? ->
            val w = font.width(text)
            if (min != null) maxOf(w, font.width(min)) else w
        }
        val widths = parts.mapIndexed { index, (text, _) ->
            var w = when {
                text.endsWith(" fps") -> maxWidthFor(text, "888 fps")
                text.endsWith(" ms") -> maxWidthFor(text, "888 ms")
                else -> font.width(text)
            } * scale
            if (showLogo && text == logoText && showDot) w += lhScaled + 4f
            w
        }
        val gapPx = gap * scale
        val contentW = widths.sum() + gapPx * (parts.size - 1)
        val barH = lhScaled + paddingV * 2f
        val barW = contentW + paddingH * 2f

        val x = posX
        val y = posY

        ctx.drawRoundedRect(
            x, y, x + barW, y + barH,
            radius,
            fillColor = bg,
        )

        // 文本：垂直居中；每段先 translate 到段起点再 scale，避免文字跑出框
        var cx = x + paddingH
        for ((index, pair) in parts.withIndex()) {
            val (text, color) = pair

            // Logo 前的小圆点
            if (showLogo && text == logoText && showDot) {
                val dotR = (lhScaled / 3f).coerceAtLeast(2f)
                ctx.drawRoundedRect(
                    cx, y + barH / 2f - dotR / 2f,
                    cx + dotR, y + barH / 2f + dotR / 2f,
                    dotR / 2f,
                    fillColor = color,
                )
                cx += lhScaled + 4f
            }

            // 文本绘制在未缩放坐标系里做 scale，保证占位与字形一致
            val scaledLH = font.lineHeight * scale
            val baselineY = y + (barH - scaledLH) / 2f
            ctx.pose().pushMatrix()
            ctx.pose().translate(cx, baselineY)
            ctx.pose().scale(scale, scale)
            ctx.text(font, text, 0, 0, color.argb, false)
            ctx.pose().popMatrix()

            cx += widths[index] + gapPx
        }
    }
}
