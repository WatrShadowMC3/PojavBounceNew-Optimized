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
package net.ccbluex.liquidbounce.render.hudlayout

import net.ccbluex.liquidbounce.features.module.modules.render.ModuleDynamicIsland
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleScoreboard
import net.ccbluex.liquidbounce.render.clickgui.widget.NativePillButton
import net.ccbluex.liquidbounce.utils.client.mc
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal class HudLayoutScreen(private val parent: Screen) : Screen(Component.literal("HUD 布局")) {
    private val draft = HudLayoutStore.current().toMutableMap()
    private val bounds = mutableMapOf<HudElement, HudBounds>()
    private val buttons = mutableListOf<NativePillButton>()
    private var selected = HudElement.SCOREBOARD
    private var drag: Drag? = null
    private var saveFailed = false

    private data class Drag(val element: HudElement, val offsetX: Float, val offsetY: Float)

    override fun init() {
        super.init()
        drag = null
        bounds.clear()
        buttons.clear()
        clearWidgets()
        buildButtons()
    }

    override fun repositionElements() {
        super.repositionElements()
        buttons.clear()
        clearWidgets()
        buildButtons()
    }

    private fun buildButtons() {
        addRow(height - 50, listOf(
            "积分板" to { selected = HudElement.SCOREBOARD },
            "灵动岛" to { selected = HudElement.ISLAND },
            "缩小 −" to { resize(-0.1f) },
            "放大 +" to { resize(0.1f) },
        ))
        addRow(height - 27, listOf(
            "复位当前" to { reset() },
            "取消" to { onClose() },
            "保存" to { saveAndClose() },
        ))
    }

    private fun addRow(y: Int, actions: List<Pair<String, () -> Unit>>) {
        val rowWidth = (width - 8).coerceIn(1, 244)
        val cell = (rowWidth / actions.size).coerceAtLeast(1)
        val left = (width - cell * actions.size) / 2
        actions.forEachIndexed { index, (label, action) ->
            buttons += addRenderableWidget(NativePillButton(left + index * cell, y,
                (cell - 3).coerceAtLeast(1), 20, Component.literal(label)) { action() })
        }
    }

    override fun extractRenderState(gfx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        gfx.fill(0, 0, width, height, 0x38000000)
        for (element in HudElement.entries) {
            if (element != selected) renderPreview(gfx, element)
        }
        val active = renderPreview(gfx, selected)
        gfx.nextStratum()
        if (drag != null) drawGuides(gfx, active)
        val left = floor(active.x).toInt()
        val top = floor(active.y).toInt()
        val right = ceil(active.x + active.width).toInt()
        val bottom = ceil(active.y + active.height).toInt()
        gfx.outline(left, top, right - left, bottom - top, SELECTION_COLOR)

        gfx.nextStratum()
        val scale = (placement(selected).scale * 100).roundToInt()
        val actual = (active.scale * 100).roundToInt()
        val status = when {
            saveFailed -> "保存失败，请重试"
            actual < scale -> "${selected.label} · $scale%（屏幕适配 $actual%）"
            else -> "${selected.label} · $scale% · 拖动调整位置"
        }
        val barWidth = minOf(width, 250)
        gfx.fill((width - barWidth) / 2, height - 66, (width + barWidth) / 2, height, 0xB0000000.toInt())
        gfx.centeredText(font, Component.literal(status), width / 2, height - 63, -1)
        gfx.nextStratum()
        buttons.forEach { it.extractRenderState(gfx, mouseX, mouseY, delta) }
    }

    private fun renderPreview(gfx: GuiGraphicsExtractor, element: HudElement): HudBounds {
        gfx.nextStratum()
        return when (element) {
            HudElement.ISLAND -> ModuleDynamicIsland.renderPreview(gfx, draft[element])
            HudElement.SCOREBOARD -> ModuleScoreboard.renderPreview(gfx, draft[element])
        }.also { bounds[element] = it }
    }

    private fun drawGuides(gfx: GuiGraphicsExtractor, active: HudBounds) {
        val x = when (draft[selected]?.x) {
            0f -> 0
            0.5f -> (active.x + active.width / 2).roundToInt()
            1f -> width - 1
            else -> null
        }
        val y = when (draft[selected]?.y) {
            0f -> 0
            0.5f -> (active.y + active.height / 2).roundToInt()
            1f -> height - 1
            else -> null
        }
        x?.let { gfx.fill(it, 0, it + 1, height, GUIDE_COLOR) }
        y?.let { gfx.fill(0, it, width, it + 1, GUIDE_COLOR) }
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (super.mouseClicked(event, doubleClick)) return true
        if (event.buttonInfo.button != InputConstants.MOUSE_BUTTON_LEFT) return false
        setDragging(true)
        if (bounds[selected]?.contains(event.x, event.y) != true) {
            selected = HudElement.entries.firstOrNull { bounds[it]?.contains(event.x, event.y) == true } ?: selected
        }
        val hit = bounds[selected] ?: return false
        drag = Drag(selected, event.x.toFloat() - hit.x, event.y.toFloat() - hit.y)
        return true
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        if (event.buttonInfo.button != InputConstants.MOUSE_BUTTON_LEFT) return false
        // 兜底：press 被上层消费时，左键按住且指针落在选中元素上就补建 drag
        val moving = drag ?: run {
            val hit = bounds[selected] ?: return super.mouseDragged(event, dx, dy)
            if (!hit.contains(event.x, event.y)) return super.mouseDragged(event, dx, dy)
            setDragging(true)
            Drag(selected, event.x.toFloat() - hit.x, event.y.toFloat() - hit.y).also { drag = it }
        }
        val hit = bounds[moving.element] ?: return true
        val previous = placement(moving.element)
        draft[moving.element] = previous.copy(
            x = snapHudAxis(event.x.toFloat() - moving.offsetX, width - hit.width, previous.x),
            y = snapHudAxis(event.y.toFloat() - moving.offsetY, height - hit.height, previous.y),
        )
        return true
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (event.buttonInfo.button == InputConstants.MOUSE_BUTTON_LEFT && drag != null) {
            drag = null
            return true
        }
        return super.mouseReleased(event)
    }

    private fun placement(element: HudElement) = draft[element] ?: HudPlacement(null, null,
        if (element == HudElement.ISLAND) ModuleDynamicIsland.defaultLayoutScale else 1f).normalized()

    private fun resize(step: Float) {
        val current = placement(selected)
        draft[selected] = current.copy(scale = ((current.scale + step) * 100).roundToInt() / 100f).normalized()
    }

    private fun reset() {
        draft.remove(selected)
    }

    private fun saveAndClose() {
        if (HudLayoutStore.save(draft)) onClose() else saveFailed = true
    }

    override fun onClose() {
        mc.gui.setScreen(parent)
    }

    override fun isPauseScreen() = false

    private companion object {
        val SELECTION_COLOR = 0xFF56B4E9.toInt()
        val GUIDE_COLOR = 0x8056B4E9.toInt()
    }
}
