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
package net.ccbluex.liquidbounce.features.module.modules.world.scaffold.techniques

import net.ccbluex.liquidbounce.config.types.group.ToggleableValueGroup
import net.ccbluex.liquidbounce.event.events.MovementInputEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.modules.world.scaffold.ModuleScaffold
import net.ccbluex.liquidbounce.utils.entity.isCloseToEdge
import net.ccbluex.liquidbounce.utils.kotlin.EventPriorityConvention
import net.ccbluex.liquidbounce.utils.movement.DirectionalInput
import net.minecraft.world.item.BlockItem

/**
 * Edge-sneak for [ScaffoldLegitTechnique].
 *
 * This is the behaviour a "legit" scaffold leans on instead of instant bridging:
 * while walking backwards (or in any direction that would step off the block)
 * with a block in hand, the player is made to sneak so they physically cannot
 * walk off the edge. It never turns the camera - placement only happens when the
 * player is already looking at a valid face.
 */
object ScaffoldLegitEagleFeature : ToggleableValueGroup(ScaffoldLegitTechnique, "Eagle", true) {

    private val edgeDistance by float("EdgeDistance", 0.05f, 0.01f..0.6f)

    /** Sneak only while a placeable block is actually held, like doing it by hand. */
    private val requireBlockInHand by boolean("RequireBlockInHand", true)

    /** Skip sneaking for the tick right after a placement, so movement stays smooth. */
    private val pauseAfterPlace by boolean("PauseAfterPlace", true)

    private var placedBlocks = 0

    override fun onEnabled() {
        placedBlocks = 0
        super.onEnabled()
    }

    fun onBlockPlacement() {
        if (!enabled) return
        placedBlocks++
    }

    fun shouldEagle(input: DirectionalInput): Boolean {
        // Only act while the Legit technique is the one selected.
        if (ModuleScaffold.technique.activeMode !== ScaffoldLegitTechnique) return false

        val player = player
        if (!player.onGround()) return false
        if (player.abilities.flying) return false
        if (pauseAfterPlace && placedBlocks > 0) {
            placedBlocks = 0
            return false
        }
        if (requireBlockInHand && !hasPlaceableBlockInHand()) return false
        return player.isCloseToEdge(input, edgeDistance.toDouble())
    }

    private fun hasPlaceableBlockInHand(): Boolean {
        val player = player
        return player.mainHandItem.item is BlockItem || player.offhandItem.item is BlockItem
    }

    @Suppress("unused")
    private val stateUpdateHandler =
        handler<MovementInputEvent>(priority = EventPriorityConvention.SAFETY_FEATURE) {
            if (!it.sneak && shouldEagle(it.directionalInput)) {
                it.sneak = true
            }
        }
}
