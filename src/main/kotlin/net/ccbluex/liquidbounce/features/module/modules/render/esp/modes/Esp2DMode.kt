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
package net.ccbluex.liquidbounce.features.module.modules.render.esp.modes

import net.ccbluex.liquidbounce.config.types.group.ToggleableValueGroup
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.modules.render.esp.ModuleESP.getColor
import net.ccbluex.liquidbounce.render.drawCustomElement
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.render.getBounds
import net.ccbluex.liquidbounce.utils.entity.getActualHealth
import net.ccbluex.liquidbounce.utils.render.WorldToScreen
import net.minecraft.world.entity.LivingEntity

object Esp2DMode : EspMode.BoxBased("2D") {

    private object Outline : ToggleableValueGroup(this, "Outline", true) {
        val thickness by float("Thickness", 1f, 1f..9f, "px")
    }

    private object Corner : ToggleableValueGroup(this, "Corner", false) {
        val corner by float("Gap", 50f, 1f..100f, "%")
    }

    private object Border : ToggleableValueGroup(this, "Border", true) {
        val thickness by float("Thickness", 1f, 1f..9f, "px")
    }

    private val fill by boolean("Fill", true)

    object HealthBar : ToggleableValueGroup(this, "HealthBar", true) {
        val spacing by float("Spacing", 2f, 0f..32f, "px")
    }

    init {
        tree(Outline)
        tree(Corner)
        tree(Border)
        tree(HealthBar)
    }

    /**
     * Performance-optimized rendering: every entity is submitted as ONE batched
     * [net.minecraft.client.renderer.state.gui.GuiElementRenderState] instead of
     * ~20 individual quad/line states. This cuts GUI element state allocation,
     * bounds computation and strata traversal down to O(1) per entity.
     *
     * All quads are stored as raw screen-space coordinates (4 floats + 1 int color)
     * and emitted in a single [VertexConsumer] pass.
     */
    @Suppress("unused")
    private val renderHandler = handler<OverlayRenderEvent> { event ->
        val context = event.context

        for ((entity, _, _, box) in collectPreparedBoxes(event.tickDelta)) {
            val rect = WorldToScreen.calculateScreenRect(box) ?: continue

            val color = getColor(entity)
            val baseColor = color.with(a = 50)
            val outlineColor = color.with(a = 255)
            val black = Color4b.BLACK

            val rectWidth = rect.w
            val rectHeight = rect.h
            val guiScale = mc.options.guiScale().get()
            val outlineThickness = Outline.thickness / guiScale
            val borderThickness = Border.thickness / guiScale

            // Reusable per-entity quad buffer: 4 floats per quad + 1 color per quad.
            val quadPositions = ArrayList<Float>(32)
            val quadColors = ArrayList<Int>(8)
            var boundsMinX = Float.POSITIVE_INFINITY
            var boundsMinY = Float.POSITIVE_INFINITY
            var boundsMaxX = Float.NEGATIVE_INFINITY
            var boundsMaxY = Float.NEGATIVE_INFINITY

            fun quad(x1: Float, y1: Float, x2: Float, y2: Float, argb: Int) {
                val lx1 = minOf(x1, x2) + rect.x1
                val ly1 = minOf(y1, y2) + rect.y1
                val lx2 = maxOf(x1, x2) + rect.x1
                val ly2 = maxOf(y1, y2) + rect.y1
                quadPositions.add(lx1); quadPositions.add(ly1)
                quadPositions.add(lx2); quadPositions.add(ly2)
                quadColors.add(argb)
                if (lx1 < boundsMinX) boundsMinX = lx1
                if (ly1 < boundsMinY) boundsMinY = ly1
                if (lx2 > boundsMaxX) boundsMaxX = lx2
                if (ly2 > boundsMaxY) boundsMaxY = ly2
            }

            fun hLine(x1: Float, x2: Float, y: Float, thickness: Float, argb: Int) =
                quad(x1, y, x2, y + thickness, argb)

            fun vLine(x: Float, y1: Float, y2: Float, thickness: Float, argb: Int) =
                quad(x, y1, x + thickness, y2, argb)

            if (fill) {
                quad(0f, 0f, rectWidth, rectHeight, baseColor.argb)
            }

            if (Outline.enabled) {
                val gapPercent = (Corner.corner / 100f).coerceIn(0f, 1f)
                val useCorner = Corner.enabled && gapPercent > 0f
                val outlineArgb = outlineColor.argb
                val blackArgb = black.argb

                if (useCorner) {
                    val cw = rectWidth * (1f - gapPercent) / 2f
                    val ch = rectHeight * (1f - gapPercent) / 2f

                    fun hb(x1: Float, x2: Float, y: Float) =
                        hLine(x1 - borderThickness, x2 + borderThickness, y - borderThickness,
                            outlineThickness + 2 * borderThickness, blackArgb)

                    fun vb(x: Float, y1: Float, y2: Float) =
                        vLine(x - borderThickness, y1 - borderThickness, y2 + borderThickness,
                            outlineThickness + 2 * borderThickness, blackArgb)

                    if (Border.enabled) {
                        hb(-outlineThickness / 2, cw, -outlineThickness / 2)
                        vb(-outlineThickness / 2, -outlineThickness / 2, ch)

                        hb(rectWidth - cw, rectWidth + outlineThickness / 2, -outlineThickness / 2)
                        vb(rectWidth - outlineThickness / 2, -outlineThickness / 2, ch)

                        hb(-outlineThickness / 2, cw, rectHeight - outlineThickness / 2)
                        vb(-outlineThickness / 2, rectHeight - ch, rectHeight + outlineThickness / 2)

                        hb(rectWidth - cw, rectWidth + outlineThickness / 2,
                            rectHeight - outlineThickness / 2)
                        vb(rectWidth - outlineThickness / 2, rectHeight - ch,
                            rectHeight + outlineThickness / 2)
                    }

                    hLine(-outlineThickness / 2, cw, -outlineThickness / 2, outlineThickness, outlineArgb)
                    vLine(-outlineThickness / 2, -outlineThickness / 2, ch, outlineThickness, outlineArgb)

                    hLine(rectWidth - cw, rectWidth + outlineThickness / 2,
                        -outlineThickness / 2, outlineThickness, outlineArgb)
                    vLine(rectWidth - outlineThickness / 2, -outlineThickness / 2, ch,
                        outlineThickness, outlineArgb)

                    hLine(-outlineThickness / 2, cw, rectHeight - outlineThickness / 2,
                        outlineThickness, outlineArgb)
                    vLine(-outlineThickness / 2, rectHeight - ch, rectHeight + outlineThickness / 2,
                        outlineThickness, outlineArgb)

                    hLine(rectWidth - cw, rectWidth + outlineThickness / 2,
                        rectHeight - outlineThickness / 2, outlineThickness, outlineArgb)
                    vLine(rectWidth - outlineThickness / 2, rectHeight - ch,
                        rectHeight + outlineThickness / 2, outlineThickness, outlineArgb)
                } else {
                    if (Border.enabled) {
                        val t = outlineThickness + 2 * borderThickness

                        hLine(-outlineThickness / 2 - borderThickness,
                            rectWidth + outlineThickness / 2 + borderThickness,
                            -outlineThickness / 2 - borderThickness, t, blackArgb)

                        vLine(-outlineThickness / 2 - borderThickness,
                            -outlineThickness / 2 - borderThickness,
                            rectHeight + outlineThickness / 2 + borderThickness, t, blackArgb)

                        hLine(-outlineThickness / 2 - borderThickness,
                            rectWidth + outlineThickness / 2 + borderThickness,
                            rectHeight - outlineThickness / 2 - borderThickness, t, blackArgb)

                        vLine(rectWidth - outlineThickness / 2 - borderThickness,
                            -outlineThickness / 2 - borderThickness,
                            rectHeight + outlineThickness / 2 + borderThickness, t, blackArgb)
                    }

                    hLine(-outlineThickness / 2, rectWidth + outlineThickness / 2,
                        -outlineThickness / 2, outlineThickness, outlineArgb)

                    hLine(-outlineThickness / 2, rectWidth + outlineThickness / 2,
                        rectHeight - outlineThickness / 2, outlineThickness, outlineArgb)

                    vLine(-outlineThickness / 2, -outlineThickness / 2,
                        rectHeight + outlineThickness / 2, outlineThickness, outlineArgb)

                    vLine(rectWidth - outlineThickness / 2, -outlineThickness / 2,
                        rectHeight + outlineThickness / 2, outlineThickness, outlineArgb)
                }
            }

            if (HealthBar.enabled && entity is LivingEntity) {
                // The original code only applied this offset when the outline block ran.
                val healthOffsetX = if (Outline.enabled && Border.enabled) -2 * borderThickness else 0f
                val barX = -HealthBar.spacing / guiScale - outlineThickness + healthOffsetX

                val actualHealth = entity.getActualHealth()
                val maxHealth = entity.maxHealth.coerceAtLeast(1f) // prevent division by zero
                val healthPercentage = (actualHealth / maxHealth).coerceIn(0f, 1f)

                val healthColor = Color4b.RED.interpolateTo(Color4b.GREEN, healthPercentage)
                val healthHeight = rectHeight * healthPercentage
                val healthArgb = healthColor.argb

                if (Border.enabled) {
                    vLine(barX - outlineThickness / 2 - borderThickness,
                        -outlineThickness / 2 - borderThickness,
                        rectHeight + outlineThickness / 2 + borderThickness,
                        outlineThickness + 2 * borderThickness, black.argb)
                }

                vLine(barX - outlineThickness / 2,
                    rectHeight - healthHeight - outlineThickness / 2,
                    rectHeight + outlineThickness / 2,
                    outlineThickness, healthArgb)
            }

            if (quadColors.isEmpty()) continue

            // Single batched GUI element for the whole entity
            val bounds = context.getBounds(boundsMinX, boundsMinY, boundsMaxX, boundsMaxY)
            context.drawCustomElement(bounds = bounds) { pose ->
                var q = 0
                for (qi in 0 until quadColors.size) {
                    val argb = quadColors[qi]
                    val x1 = quadPositions[q]
                    val y1 = quadPositions[q + 1]
                    val x2 = quadPositions[q + 2]
                    val y2 = quadPositions[q + 3]
                    q += 4
                    addVertexWith2DPose(pose, x1, y1).setColor(argb)
                    addVertexWith2DPose(pose, x1, y2).setColor(argb)
                    addVertexWith2DPose(pose, x2, y2).setColor(argb)
                    addVertexWith2DPose(pose, x2, y1).setColor(argb)
                }
            }
        }
    }

}
