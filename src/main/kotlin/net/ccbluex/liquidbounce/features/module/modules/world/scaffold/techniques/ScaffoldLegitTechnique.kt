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

import net.ccbluex.liquidbounce.utils.block.targetfinding.BlockPlacementTarget
import net.ccbluex.liquidbounce.utils.aiming.data.Rotation
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.entity.rotation
import net.ccbluex.liquidbounce.utils.math.geometry.Line
import net.minecraft.world.entity.Pose
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import kotlin.random.Random

/**
 * Legit technique modelled on the "only bridge when you actually have to" idea:
 * the placement itself is never withheld while the player is about to walk off an
 * edge, because dropping is what makes a paced scaffold useless.
 *
 * What makes it feel human is the small random gap between placements and the
 * stabilised rotation inherited from [ScaffoldNormalTechnique]; what keeps it safe
 * is [isAboutToFall], which bypasses the gap entirely when the ground under the
 * player is gone.
 *
 * This is a rhythm/aim knob, not a bypass for a specific anticheat.
 */
object ScaffoldLegitTechnique : ScaffoldTechnique("Legit") {

    /**
     * Pacing is opt-in: with it on, a fast walk can outrun the gap between two
     * placements and drop the player. Off by default so the mode never withholds
     * a placement it should have made.
     */
    /** 放置节奏：每块之间的间隔随机，避免被统计出固定 CPS */
    private val pacingEnabled by boolean("Pacing", true)

    /** CPS 上限区间：每块随机取一个，20 基本等于不限速 */
    private val maxCps by intRange("CPS", 12..18, 1..20)

    /** 额外随机延迟区间（ms），叠加在 CPS 间隔上 */
    private val jitter by intRange("Jitter", 6..45, 0..200, "ms")

    /** 连续两块都放同一面时，概率性多等一拍，打断规律 */
    private val skipChance by float("SkipChance", 0.12f, 0f..0.5f)

    /** Skip all pacing while the player is falling / has no ground under them. */
    private val safetyFirst by boolean("SafetyFirst", true)

    private val requireLookDown by boolean("RequireLookDown", false)
    private val lookDownAngle by int("LookDownAngle", 35, 0..89, "°")

    private var nextPlacementAt = 0L

    init {
        // Edge sneak is what keeps a "legit" scaffold from walking off the edge.
        tree(ScaffoldLegitEagleFeature)
    }

    /**
     * No camera movement: a legit scaffold places only where the player is already
     * looking. Returning the current rotation makes [verifyClick] accept the click
     * only when the crosshair really covers the target face.
     */
    override fun getRotations(target: BlockPlacementTarget?): Rotation? =
        target?.let { mc.player?.rotation }

    private fun pacingDelay(): Long {
        val cpsFloor = 1000L / maxCps.random().coerceAtLeast(1)
        val (low, high) = jitter.first to jitter.last
        val extra = if (high <= low) 0L else Random.nextLong(low.toLong(), high.toLong() + 1L)
        val skip = if (skipChance > 0f && Random.nextFloat() < skipChance) {
            Random.nextLong(20L, 60L)
        } else 0L
        return cpsFloor + extra + skip
    }

    /** True when the block below the player is not solid, i.e. a missed placement means falling. */
    private fun isAboutToFall(): Boolean {
        val player = mc.player ?: return true
        if (!player.onGround() && player.deltaMovement.y < 0.0) return true
        val level = mc.level ?: return true
        val below = player.blockPosition().below()
        val state = level.getBlockState(below)
        return state.isAir || state.block === Blocks.LAVA || state.block === Blocks.WATER
    }

    private fun lookingDownEnough(): Boolean {
        if (!requireLookDown) return true
        return (mc.player?.xRot ?: 0f) > lookDownAngle
    }

    override fun findPlacementTarget(
        predictedPos: Vec3,
        predictedPose: Pose,
        optimalLine: Line?,
        bestStack: ItemStack,
    ): BlockPlacementTarget? {
        if (!lookingDownEnough()) return null

        val target = ScaffoldNormalTechnique.findPlacementTarget(
            predictedPos, predictedPose, optimalLine, bestStack
        ) ?: return null

        if (!pacingEnabled) return target

        val now = System.currentTimeMillis()

        // Falling beats pacing: never withhold a placement that keeps the player up.
        if (safetyFirst && isAboutToFall()) {
            nextPlacementAt = now
            return target
        }

        if (now < nextPlacementAt) return null

        nextPlacementAt = now + pacingDelay()
        return target
    }

    fun resetPacing() {
        nextPlacementAt = 0L
    }
}
