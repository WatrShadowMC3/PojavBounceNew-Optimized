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
package net.ccbluex.liquidbounce.render.clickgui.widget

import net.ccbluex.liquidbounce.render.drawRoundedRect
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.narration.NarrationElementOutput
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component

/**
 * 客户端风格的圆角胶囊按钮（替代原版灰色 Button）。
 *
 * 继承 [AbstractWidget]，点击由 Screen 的控件派发链处理（与原版 Button 同一条路径），
 * 外观用客户端的圆角绘制：黑色半透明底 + 细描边 + 居中白字，悬停微亮、按下高亮。
 */
class NativePillButton(
    x: Int,
    y: Int,
    width: Int,
    height: Int,
    private val label: Component,
    private val action: () -> Unit,
) : AbstractWidget(x, y, width, height, label) {

    override fun extractWidgetRenderState(gfx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        val hovered = isHovered
        val base = if (hovered) Color4b(0, 0, 0, 150) else Color4b(0, 0, 0, 120)
        val outline = if (hovered) Color4b(255, 255, 255, 70) else Color4b(255, 255, 255, 36)
        gfx.drawRoundedRect(
            x.toFloat(), y.toFloat(), (x + width).toFloat(), (y + height).toFloat(),
            height * 0.5f,
            fillColor = base,
            outlineColor = outline,
            outlineWidth = 1f,
        )

        val textWidth = getFont().width(label)
        val textX = x + (width - textWidth) / 2
        val textY = y + (height - getFont().lineHeight) / 2
        gfx.text(getFont(), label, textX, textY, -1, false)
    }

    private fun getFont() = net.minecraft.client.Minecraft.getInstance().font

    override fun onClick(event: MouseButtonEvent, doubleClick: Boolean) {
        action()
    }

    override fun updateWidgetNarration(narration: NarrationElementOutput) {
        defaultButtonNarrationText(narration)
    }

}
