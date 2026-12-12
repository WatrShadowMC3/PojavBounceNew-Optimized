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

    /** 离开边缘后保持蹲的随机 tick 区间（0..0 = 原版，立刻起立） */
    /** 贴边时随机保持蹲的 tick 区间（只在刚贴边那一 tick 抽一次） */
    private val sneakTicks by intRange("SneakTicks", 2..5, 1..12, "ticks")

    private val releaseDelay by intRange("ReleaseDelay", 0..2, 0..5, "ticks")

    /** 可选：贴边判定边距的随机偏移（0 关闭） */
    private val edgeJitter by float("EdgeJitter", 0f, 0f..0.05f, "blocks")

    private var placedBlocks = 0

    // 随机保持：只在“刚贴边”那一 tick 抽一次时长，期间不重置（不会抖动）
    private var holdUntilTick = -1L
    private var releaseAtTick = -1L
    private var edgeActive = false

    override fun onEnabled() {
        placedBlocks = 0
        holdUntilTick = -1L
        releaseAtTick = -1L
        edgeActive = false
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
        if (!player.onGround()) {
            holdUntilTick = -1L
            releaseAtTick = -1L
            edgeActive = false
            return false
        }
        if (player.abilities.flying) return false

        // 正在蹲的状态中：任何条件都不打断（包括 PauseAfterPlace / 手里没方块），
        // 只有状态机走到“保持时长耗尽 + 延迟耗尽”才允许起立。
        if (edgeActive) {
            val nowHeld = player.tickCount.toLong()
            val atEdgeStill = player.isCloseToEdge(
                input,
                edgeDistance.toDouble() +
                    (if (edgeJitter > 0f) kotlin.random.Random.nextDouble(
                        -edgeJitter.toDouble(), edgeJitter.toDouble()
                    ) else 0.0)
            )

            if (atEdgeStill) {
                return true
            }

            if (nowHeld < holdUntilTick) {
                return true
            }
            if (releaseAtTick < 0L) {
                releaseAtTick = nowHeld + releaseDelay.random()
            }
            if (nowHeld < releaseAtTick) {
                return true
            }

            edgeActive = false
            holdUntilTick = -1L
            releaseAtTick = -1L
            // 起立后若 PauseAfterPlace 开启，则本 tick 之后的一 tick 内不再开始新蹲
            if (pauseAfterPlace) placedBlocks = 1
            return false
        }

        if (pauseAfterPlace && placedBlocks > 0) {
            placedBlocks = 0
            return false
        }
        if (requireBlockInHand && !hasPlaceableBlockInHand()) return false

        val now = player.tickCount.toLong()

        // 开始一次新的蹲：抽随机保持时长
        val margin = edgeDistance.toDouble() +
            (if (edgeJitter > 0f) kotlin.random.Random.nextDouble(
                -edgeJitter.toDouble(), edgeJitter.toDouble()
            ) else 0.0)
        if (player.isCloseToEdge(input, margin)) {
            edgeActive = true
            releaseAtTick = -1L
            holdUntilTick = now + sneakTicks.random()
            return true
        }

        return false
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
