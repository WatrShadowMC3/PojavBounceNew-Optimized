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

import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.render.hudlayout.HudBounds
import net.ccbluex.liquidbounce.render.hudlayout.HudElement
import net.ccbluex.liquidbounce.render.hudlayout.HudLayoutCache
import net.ccbluex.liquidbounce.render.hudlayout.HudLayoutStore
import net.ccbluex.liquidbounce.render.hudlayout.HudPlacement
import net.ccbluex.liquidbounce.render.withPush
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.ChatFormatting
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.numbers.StyledFormat
import net.minecraft.world.scores.DisplaySlot
import net.minecraft.world.scores.Objective
import net.minecraft.world.scores.PlayerScoreEntry
import net.minecraft.world.scores.PlayerTeam
import net.minecraft.world.scores.Scoreboard
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * 积分板美化（LiquidBounce HUD Scoreboard 风格）。
 *
 * 接管 `Hud.displayScoreboardSidebar`：原版积分板隐藏，按同样的数据/排序/宽度规则重新绘制成
 * 圆角双色面板：头部 68% 黑、主体 50% 黑、内边距与文字留白接近官方 HUD 的 Scoreboard 元素。
 * 文本内容、颜色代码、隐藏条目过滤与前 15 行限制都与原版一致。
 */
object ModuleScoreboard : ClientModule(
    "Scoreboard",
    ModuleCategories.RENDER,
    state = true,
    aliases = listOf("ScoreboardBeautify", "RoundedScoreboard"),
) {

    /** 圆角半径（GUI 像素）；0 = 直角 */
    val radius by int("Radius", 5, 0..12, "px")

    /** 面板左右内边距 */
    val padding by int("Padding", 6, 0..20, "px")

    /** 头部上下内边距 */
    val headerPadding by int("Header Padding", 4, 0..12, "px")

    /** 头部背景色（默认 black 68%） */
    private val headerColor by color("Header Color", Color4b(0, 0, 0, 173))

    /** 主体背景色（默认 black 50%） */
    private val bodyColor by color("Body Color", Color4b(0, 0, 0, 128))

    private val scoreDisplayOrder: Comparator<PlayerScoreEntry> =
        compareByDescending<PlayerScoreEntry> { it.value() }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.owner() }

    private data class Entry(
        val name: Component,
        val nameWidth: Int,
        val score: Component,
        val scoreWidth: Int,
    )

    private data class PanelContent(
        val title: Component,
        val entries: List<Entry>,
        val titleWidth: Int,
        val contentWidth: Int,
    )

    private var cachedObjective: Objective? = null
    private var cachedSignature = Long.MIN_VALUE
    private var cachedPanel: PanelContent? = null

    /**
     * 由 `MixinHud` 在 `displayScoreboardSidebar` 的 HEAD 调用；调用后原版绘制会被取消。
     */
    @JvmStatic
    fun renderScoreboard(context: GuiGraphicsExtractor, objective: Objective) {
        renderObjective(context, objective, HudLayoutStore.current()[HudElement.SCOREBOARD])
    }

    internal fun renderPreview(context: GuiGraphicsExtractor, placement: HudPlacement?): HudBounds {
        val scoreboard = mc.level?.scoreboard
        val team = mc.player?.let { scoreboard?.getPlayersTeam(it.scoreboardName) }
        val objective = team?.color?.orElse(null)?.displaySlot()?.let { scoreboard?.getDisplayObjective(it) }
            ?: scoreboard?.getDisplayObjective(DisplaySlot.SIDEBAR)
        if (objective != null) return renderObjective(context, objective, placement)

        val empty = Component.empty()
        val font = mc.font
        val title = Component.literal("积分板预览").withStyle(ChatFormatting.GREEN)
        val entries = listOf(
            previewEntry("地图：空岛", empty, font),
            previewEntry("玩家：11/12", empty, font),
            previewEntry("游戏将在 0:08 后开始", empty, font),
        )
        return renderPanel(context, panelContent(title, entries, font), placement)
    }

    private fun renderObjective(context: GuiGraphicsExtractor, objective: Objective, placement: HudPlacement?): HudBounds {
        val scoreboard = objective.scoreboard
        val font = mc.font
        val rawEntries = scoreboard.listPlayerScores(objective)
        val signature = scoreboardSignature(scoreboard, objective, rawEntries)
        val panel = if (cachedObjective === objective && cachedSignature == signature && cachedPanel != null) {
            cachedPanel!!
        } else {
            val built = buildPanel(scoreboard, objective, rawEntries, font)
            cachedObjective = objective
            cachedSignature = signature
            cachedPanel = built
            built
        }
        return renderPanel(context, panel, placement)
    }

    private fun buildPanel(
        scoreboard: Scoreboard,
        objective: Objective,
        rawEntries: Collection<PlayerScoreEntry>,
        font: net.minecraft.client.gui.Font,
    ): PanelContent {
        val numberFormat = objective.numberFormatOrDefault(StyledFormat.SIDEBAR_DEFAULT)
        val entries = rawEntries
            .asSequence()
            .filter { !it.isHidden }
            .sortedWith(scoreDisplayOrder)
            .take(15)
            .map { entry ->
                val name = PlayerTeam.formatNameForTeam(
                    scoreboard.getPlayersTeam(entry.owner()),
                    entry.ownerName()
                )
                val score = entry.formatValue(numberFormat)
                Entry(name, font.width(name), score, font.width(score))
            }
            .toList()
        return panelContent(objective.displayName, entries, font)
    }

    private fun panelContent(title: Component, entries: List<Entry>, font: net.minecraft.client.gui.Font): PanelContent {
        val titleWidth = font.width(title)
        val colonWidth = font.width(":")
        val contentWidth = maxOf(
            titleWidth,
            entries.maxOfOrNull { entry ->
                entry.nameWidth + if (entry.scoreWidth > 0) colonWidth + entry.scoreWidth else 0
            } ?: 0
        )
        return PanelContent(title, entries, titleWidth, contentWidth)
    }

    private fun previewEntry(text: String, score: Component, font: net.minecraft.client.gui.Font): Entry {
        val name = Component.literal(text)
        return Entry(name, font.width(name), score, font.width(score))
    }

    /**
     * 积分板条目只在内容/队伍/格式变化时重建，避免每帧排序、格式化并重复测量文字宽度。
     */
    private fun scoreboardSignature(
        scoreboard: Scoreboard,
        objective: Objective,
        rawEntries: Collection<PlayerScoreEntry>,
    ): Long {
        var hash = 1125899906842597L
        hash = hash * 31 + objective.hashCode()
        hash = hash * 31 + objective.displayName.hashCode()
        for (entry in rawEntries) {
            hash = hash * 31 + entry.owner().hashCode()
            hash = hash * 31 + entry.value()
            hash = hash * 31 + entry.isHidden.hashCode()
            hash = hash * 31 + entry.display().hashCode()
            hash = hash * 31 + entry.numberFormatOverride().hashCode()
            val team = scoreboard.getPlayersTeam(entry.owner())
            hash = hash * 31 + (team?.name?.hashCode() ?: 0)
            hash = hash * 31 + (team?.color?.hashCode() ?: 0)
            hash = hash * 31 + (team?.playerPrefix?.hashCode() ?: 0)
            hash = hash * 31 + (team?.playerSuffix?.hashCode() ?: 0)
        }
        return hash
    }

    private fun renderPanel(context: GuiGraphicsExtractor, panel: PanelContent,
                            placement: HudPlacement?): HudBounds {
        val font = mc.font
        val title = panel.title
        val entries = panel.entries
        val titleWidth = panel.titleWidth
        val contentWidth = panel.contentWidth

        val lineHeight = font.lineHeight
        val padX = padding
        val headerHeight = lineHeight + headerPadding * 2
        val bodyHeight = if (entries.isEmpty()) 0 else entries.size * lineHeight + padding * 2
        val panelWidth = (contentWidth + padX * 2).coerceAtLeast(1)
        val panelHeight = headerHeight + bodyHeight

        val bounds = HudLayoutCache.place(HudElement.SCOREBOARD, panelWidth.toFloat(), panelHeight.toFloat(),
            context.guiWidth(), context.guiHeight(), placement, 1f, 3,
            defaultX = { context.guiWidth() - it - 3f },
            defaultY = { (context.guiHeight() - it) / 2f })
        context.pose().withPush {
            translate(bounds.x, bounds.y)
            scale(bounds.scale, bounds.scale)
            if (bodyHeight <= 0) {
                fillRoundedRect(context, 0, 0, panelWidth, panelHeight, radius, headerColor.argb)
            } else {
                fillRoundedRect(context, 0, 0, panelWidth, panelHeight, radius, bodyColor.argb)
                fillRoundedTop(context, 0, 0, panelWidth, headerHeight, radius, headerColor.argb)
            }
            context.text(font, title, (panelWidth - titleWidth) / 2, headerPadding, -1, false)
            var rowY = headerHeight + padding
            for (entry in entries) {
                context.text(font, entry.name, padX, rowY, -1, false)
                if (entry.scoreWidth > 0) context.text(font, entry.score, panelWidth - padX - entry.scoreWidth, rowY, -1, false)
                rowY += lineHeight
            }
        }
        return bounds
    }

    /** 用原版 fill 逐行拼出圆角矩形，保证在 HUD 渲染管线中可见。 */
    private fun fillRoundedRect(
        context: GuiGraphicsExtractor,
        left: Int, top: Int, right: Int, bottom: Int,
        radius: Int, argb: Int,
    ) {
        val width = right - left
        val height = bottom - top
        if (width <= 0 || height <= 0) return

        val r = minOf(radius, width / 2, height / 2)
        if (r <= 0) {
            context.fill(left, top, right, bottom, argb)
            return
        }

        for (i in 0 until r) {
            val inset = cornerInset(r, i)
            context.fill(left + inset, top + i, right - inset, top + i + 1, argb)
        }
        if (height > r * 2) {
            context.fill(left, top + r, right, bottom - r, argb)
        }
        for (i in 0 until r) {
            val inset = cornerInset(r, i)
            context.fill(left + inset, bottom - 1 - i, right - inset, bottom - i, argb)
        }
    }

    /** 只圆上方两个角，底部保持平直（用于头部条叠加在主体上）。 */
    private fun fillRoundedTop(
        context: GuiGraphicsExtractor,
        left: Int, top: Int, right: Int, bottom: Int,
        radius: Int, argb: Int,
    ) {
        val width = right - left
        val height = bottom - top
        if (width <= 0 || height <= 0) return

        val r = minOf(radius, width / 2, height)
        if (r <= 0) {
            context.fill(left, top, right, bottom, argb)
            return
        }

        for (i in 0 until r) {
            val inset = cornerInset(r, i)
            context.fill(left + inset, top + i, right - inset, top + i + 1, argb)
        }
        if (height > r) {
            context.fill(left, top + r, right, bottom, argb)
        }
    }

    private fun cornerInset(radius: Int, row: Int): Int {
        val dy = radius - row - 0.5
        val inner = (radius * radius - dy * dy).coerceAtLeast(0.0)
        return ceil(radius - sqrt(inner)).toInt().coerceIn(0, radius)
    }

}
