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
package net.ccbluex.liquidbounce.utils.aiming.features.processors.anglesmooth.impl

import net.ccbluex.liquidbounce.config.types.group.ModeValueGroup
import net.ccbluex.liquidbounce.config.utils.percentageChance
import net.ccbluex.liquidbounce.utils.aiming.RotationTarget
import net.ccbluex.liquidbounce.utils.aiming.data.Rotation
import net.ccbluex.liquidbounce.utils.aiming.features.processors.anglesmooth.AngleSmooth
import net.ccbluex.liquidbounce.utils.kotlin.random
import java.util.concurrent.ThreadLocalRandom

/**
 * 拟人化转头：模拟普通玩家手部操作。
 *
 * - 起步加速（从静止渐入全速）与接近目标减速（距离越近步长越小）
 * - 转头速度每 tick 在设定区间内随机，并叠加低频随机游走漂移（速度不均匀）
 * - 水平/俯仰速度解耦（俯仰略慢），转动过程带相关性手部微颤（Jitter），贴近目标自然收束
 * - 最终角度仍由 RotationManager 按鼠标灵敏度 GCD 归一化，使每个 tick 的增量落在真实鼠标能产生的离散格点上
 */
class HumanAngleSmooth(parent: ModeValueGroup<*>) : AngleSmooth("Humanized", parent) {

    private val turnSpeed by floatRange("TurnSpeed", 32f..52f, 5f..180f, "°/tick")
    private val turnVariation by float("TurnVariation", 0.35f, 0f..1f, "%")
    private val jitter by float("Jitter", 0.8f, 0f..5f, "°")
    private val jitterChance = percentageChance("JitterChance", 65, 0..100)
    private val smoothing by float("Smoothing", 0.5f, 0f..1f)

    private var lastTargetYaw = Float.NaN
    private var lastTargetPitch = Float.NaN
    private var ticksAiming = 0

    private var wanderVelocity = 0f
    private var wander = 0f

    private var jitterYaw = 0f
    private var jitterPitch = 0f

    private fun randomRange(min: Float, max: Float): Float =
        if (min >= max) min else ThreadLocalRandom.current().nextFloat(min, max)

    private fun resetState() {
        ticksAiming = 0
        wanderVelocity = 0f
        wander = 0f
        jitterYaw = 0f
        jitterPitch = 0f
        lastTargetYaw = Float.NaN
        lastTargetPitch = Float.NaN
    }

    override fun process(
        rotationTarget: RotationTarget,
        currentRotation: Rotation,
        targetRotation: Rotation
    ): Rotation {
        val diff = currentRotation.rotationDeltaTo(targetRotation)
        val distance = diff.length()

        if (distance < 0.05f) {
            resetState()
            return targetRotation
        }

        // 目标换了方向/位置 -> 重新起步，模拟一次新的滑动
        val targetMoved = if (lastTargetYaw.isFinite() && lastTargetPitch.isFinite()) {
            Rotation(lastTargetYaw, lastTargetPitch).rotationDeltaTo(targetRotation).length()
        } else {
            Float.MAX_VALUE
        }
        if (targetMoved > 6f) {
            ticksAiming = 0
        } else {
            ticksAiming = (ticksAiming + 1).coerceAtMost(1000)
        }
        lastTargetYaw = targetRotation.yaw
        lastTargetPitch = targetRotation.pitch

        // 低频速度漂移：随机游走 + 阻尼，模拟手腕/鼠标滑动造成的不均匀速度
        wanderVelocity += randomRange(-1f, 1f) * 0.30f
        wanderVelocity *= 0.85f
        wander = (wander + wanderVelocity * 0.10f).coerceIn(-1f, 1f)

        // 每 tick 速度在配置区间内随机，再叠加漂移
        val baseYawSpeed = turnSpeed.random()
        val drift = 1f + wander * turnVariation
        val yawSpeed = (baseYawSpeed * drift).coerceAtLeast(1f)
        // 俯仰略慢于水平，并独立小幅随机
        val pitchSpeed = (yawSpeed * randomRange(0.75f, 1.05f)).coerceAtLeast(1f)

        // 起步加速：平滑度越高，从静止到全速的过渡越长
        val rampTicks = 1f + (1f - smoothing) * 5f
        val easeIn = (0.45f + 0.55f * ((ticksAiming + 1) / rampTicks)).coerceIn(0f, 1f)

        // 接近目标减速：距离越近步长越小
        val decelDistance = 4f + smoothing * 24f
        val easeOut = distance / (distance + decelDistance)

        val common = easeIn * easeOut
        val maxYawStep = yawSpeed * common
        val maxPitchStep = pitchSpeed * common

        val yawStep = diff.deltaYaw.coerceIn(-maxYawStep, maxYawStep)
        val pitchStep = diff.deltaPitch.coerceIn(-maxPitchStep, maxPitchStep)

        // 手部微颤：带相关性的抖动，贴近目标时自然收束为零
        val jitterScale = ((distance - 1.5f) / 12f).coerceIn(0f, 1f)
        val wantJitter = jitter > 0f && jitterScale > 0f && jitterChance.asBoolean
        val jitterTargetYaw = if (wantJitter) randomRange(-1f, 1f) * jitter * jitterScale else 0f
        val jitterTargetPitch = if (wantJitter) randomRange(-1f, 1f) * jitter * jitterScale else 0f
        jitterYaw += (jitterTargetYaw - jitterYaw) * 0.45f
        jitterPitch += (jitterTargetPitch - jitterPitch) * 0.45f

        val nextYaw = currentRotation.yaw + yawStep + jitterYaw
        val nextPitch = (currentRotation.pitch + pitchStep + jitterPitch).coerceIn(-90f, 90f)

        return Rotation(nextYaw, nextPitch)
    }

    override fun calculateTicks(currentRotation: Rotation, targetRotation: Rotation): Int {
        var cur = currentRotation
        var ticks = -1
        val speed = turnSpeed.start.coerceAtLeast(1f)

        do {
            val diff = cur.rotationDeltaTo(targetRotation)
            if (diff.length() < 0.05f) break
            cur = Rotation(
                cur.yaw + diff.deltaYaw.coerceIn(-speed, speed),
                (cur.pitch + diff.deltaPitch.coerceIn(-speed, speed)).coerceIn(-90f, 90f)
            )
            ticks++
        } while (!cur.isRotationDeltaCloseTo(targetRotation) && ticks < 80)

        return ticks.coerceAtLeast(0)
    }
}
