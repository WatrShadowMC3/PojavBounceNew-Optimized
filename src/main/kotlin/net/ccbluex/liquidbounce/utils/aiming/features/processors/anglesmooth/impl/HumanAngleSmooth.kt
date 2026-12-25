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
import net.ccbluex.liquidbounce.utils.client.player
import net.ccbluex.liquidbounce.utils.kotlin.random
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.abs

/**
 * 拟人化转头：尽量贴近普通玩家手动滑鼠的轨迹，分两个阶段。
 *
 * **接近阶段（还没瞄到敌人）**
 * - 起步加速（平滑度越高，起步越缓）与接近目标减速（距离越近步长越小）
 * - 每 tick 速度在 TurnSpeed 区间内随机，再叠加低频随机游走漂移与间歇性“停顿”，速度明显不均匀
 * - 每次重新起步会随机一个整体快慢系数，模拟每次甩枪力度不同
 * - 低频手腕漂移 + 高频微颤两层抖动，接近目标时也不消失
 *
 * **锁定阶段（准心已经进入目标碰撞箱）**
 * - 切换为 LockSpeed 快速跟随，目标移动时也能咬住
 * - 抖动改用 LockJitter，并逐 tick 用射线检测是否仍在碰撞箱内；若完整抖动会出箱，
 *   自动二分缩放到仍留在箱内的最大幅度，射线不在箱内时完全不叠加抖动
 * - 只要还是同一个实体就保持锁定状态，短暂丢出箱子会用快速追回而不是重新慢慢起步
 *
 * 抖动作用在独立的“意图朝向”之上，不会被下一 tick 的转头步长纠正掉；
 * 实际朝向跳变（鼠标、其他模块、传送）会被检测并重新同步。
 * 最终角度仍由 RotationManager 按鼠标灵敏度 GCD 归一化。
 */
class HumanAngleSmooth(parent: ModeValueGroup<*>) : AngleSmooth("Humanized", parent) {

    private val turnSpeed by floatRange("TurnSpeed", 4f..10f, 1f..120f, "°/tick")
    private val lockSpeed by floatRange("LockSpeed", 16f..28f, 1f..120f, "°/tick")
    private val pitchFactor by float("PitchFactor", 0.8f, 0.2f..1.2f)
    private val turnVariation by float("TurnVariation", 0.5f, 0f..1f)
    private val jitter by float("Jitter", 2f, 0f..8f, "°")
    private val lockJitter by float("LockJitter", 1f, 0f..4f, "°")
    private val jitterChance = percentageChance("JitterChance", 65, 0..100)
    private val smoothing by float("Smoothing", 0.5f, 0f..1f)

    /** 未叠加抖动、真正想看向的朝向 */
    private var aimYaw = Float.NaN
    private var aimPitch = Float.NaN

    /** 上一次交给 RotationManager 的输出，用来检测外部朝向跳变 */
    private var lastOutYaw = Float.NaN
    private var lastOutPitch = Float.NaN

    private var lastTargetYaw = Float.NaN
    private var lastTargetPitch = Float.NaN
    private var ticksAiming = 0

    /** 当前正在跟的实体；引用变化表示换目标或目标丢失 */
    private var trackedEntity: Entity? = null

    /** 准心已进入过该实体碰撞箱（同一实体期间保持） */
    private var locked = false

    /** 接近阶段剩余“停顿” tick 数 */
    private var stutterTicks = 0

    /** 每次重新起步随机一个整体速度系数 */
    private var acquisitionScale = 1f

    /** 低频手腕漂移（均值回归随机游走），范围约 ±1 */
    private var wanderYaw = 0f
    private var wanderPitch = 0f

    /** 高频手抖，范围约 ±1 */
    private var tremorYaw = 0f
    private var tremorPitch = 0f

    /** 转头速度的低频漂移，范围 ±1 */
    private var speedWander = 0f

    private fun randomRange(min: Float, max: Float): Float =
        if (min >= max) min else ThreadLocalRandom.current().nextFloat(min, max)

    /** 截断正态分布，约 ±2 倍标准差，避免极端抖动 */
    private fun randomGaussian(): Float =
        ThreadLocalRandom.current().nextGaussian().toFloat().coerceIn(-2f, 2f)

    private fun restartAcquisition() {
        ticksAiming = 0
        stutterTicks = 0
        acquisitionScale = randomRange(0.65f, 1.35f)
    }

    private fun easeInFactor(ticks: Int): Float {
        val rampTicks = 2f + smoothing * 10f
        val progress = (ticks / rampTicks).coerceIn(0f, 1f)
        return 0.12f + 0.88f * progress * progress * (3f - 2f * progress)
    }

    private fun easeOutFactor(distance: Float): Float {
        val decelDistance = 1.5f + smoothing * 12f
        return distance / (distance + decelDistance)
    }

    private fun decayNoise() {
        wanderYaw *= 0.80f
        wanderPitch *= 0.80f
        tremorYaw *= 0.65f
        tremorPitch *= 0.65f
    }

    /**
     * 用眼位沿 [yaw]/[pitch] 发出射线，判断是否穿过目标碰撞箱。
     * [margin] 为每侧内缩量（留出 GCD 取整等安全余量）。
     */
    private fun isRotationOnEntity(entity: Entity, yaw: Float, pitch: Float, margin: Double): Boolean {
        val eye = player.eyePosition
        val box = if (margin > 0.0) {
            entity.boundingBox.inflate(-margin, -margin * 0.5, -margin)
        } else {
            entity.boundingBox
        }
        val reach = eye.distanceTo(entity.boundingBox.center) + 2.5
        val end = eye.add(Rotation(yaw, pitch).directionVector.scale(reach))
        return box.clip(eye, end).isPresent
    }

    override fun process(
        rotationTarget: RotationTarget,
        currentRotation: Rotation,
        targetRotation: Rotation
    ): Rotation {
        val entity = rotationTarget.entity

        // 换目标 / 目标丢失：退出锁定并重新开始一次接近过程
        if (entity !== trackedEntity) {
            trackedEntity = entity
            locked = false
            restartAcquisition()
        }
        if (entity == null) {
            locked = false
        }

        // 朝向被鼠标 / 其他模块 / 传送改变时，重新对齐内部意图朝向
        val hasState = aimYaw.isFinite() && aimPitch.isFinite() &&
            lastOutYaw.isFinite() && lastOutPitch.isFinite()
        val yawJump = if (lastOutYaw.isFinite()) {
            abs(Mth.wrapDegrees(currentRotation.yaw - lastOutYaw))
        } else {
            0f
        }
        val pitchJump = if (lastOutPitch.isFinite()) abs(currentRotation.pitch - lastOutPitch) else 0f
        val outOfSync = !hasState || yawJump > 0.5f || pitchJump > 0.5f
        if (outOfSync) {
            aimYaw = currentRotation.yaw
            aimPitch = currentRotation.pitch
            // 小幅修正（如 ShortStop / Fail 处理器）不打断起步节奏，大跳变（传送 / 回正）才重新起步
            if (!hasState || yawJump > 10f || pitchJump > 10f) {
                restartAcquisition()
            }
        }

        // 目标方向大幅变化 -> 重新起步（模拟手从一个点滑向另一个点）
        val targetMoved = if (lastTargetYaw.isFinite() && lastTargetPitch.isFinite()) {
            Rotation(lastTargetYaw, lastTargetPitch).rotationDeltaTo(targetRotation).length()
        } else {
            Float.MAX_VALUE
        }
        if (targetMoved > 6f) {
            restartAcquisition()
        }
        lastTargetYaw = targetRotation.yaw
        lastTargetPitch = targetRotation.pitch

        val diff = Rotation(aimYaw, aimPitch).rotationDeltaTo(targetRotation)
        val distance = diff.length()

        // 进入碰撞箱就锁定；同一实体期间保持锁定（短暂出箱也用快速追回）
        if (entity != null && isRotationOnEntity(entity, aimYaw, aimPitch, 0.0)) {
            locked = true
        }
        val tracking = locked && entity != null

        // 转头速度的低频漂移
        speedWander = (speedWander * 0.88f + randomGaussian() * 0.30f).coerceIn(-1f, 1f)

        val yawSpeed: Float
        val pitchSpeed: Float
        val common: Float

        if (tracking) {
            // 已咬住目标：快速跟随，不再做起步缓入
            stutterTicks = 0
            yawSpeed = (lockSpeed.random() * randomRange(0.92f, 1.08f)).coerceAtLeast(1f)
            pitchSpeed = (yawSpeed * pitchFactor * randomRange(0.90f, 1.05f)).coerceAtLeast(1f)
            common = distance / (distance + 1.2f)
        } else {
            val easeIn = easeInFactor(ticksAiming)
            val easeOut = easeOutFactor(distance)

            // 间歇性停顿：模拟鼠标在甩动之间的短暂微停顿
            val stutterFactor: Float
            if (stutterTicks > 0) {
                stutterTicks--
                stutterFactor = 0.22f
            } else if (randomRange(0f, 1f) < 0.03f + turnVariation * 0.07f) {
                stutterTicks = ThreadLocalRandom.current().nextInt(0, 2)
                stutterFactor = 0.22f
            } else {
                stutterFactor = 1f
            }

            yawSpeed = (turnSpeed.random() * acquisitionScale *
                (1f + speedWander * turnVariation) * stutterFactor).coerceAtLeast(0.4f)
            pitchSpeed = (yawSpeed * pitchFactor * randomRange(0.85f, 1.05f)).coerceAtLeast(0.4f)
            common = easeIn * easeOut
        }

        if (distance > 0.01f) {
            val maxYawStep = yawSpeed * common
            val maxPitchStep = pitchSpeed * common

            aimYaw = Mth.wrapDegrees(aimYaw + diff.deltaYaw.coerceIn(-maxYawStep, maxYawStep))
            aimPitch = (aimPitch + diff.deltaPitch.coerceIn(-maxPitchStep, maxPitchStep)).coerceIn(-90f, 90f)
        }
        ticksAiming = (ticksAiming + 1).coerceAtMost(10_000)

        // 移动后的意图朝向是否已经进入碰撞箱
        val onTargetNow = entity != null && isRotationOnEntity(entity, aimYaw, aimPitch, 0.0)
        if (onTargetNow) {
            locked = true
        }

        var outYaw = aimYaw
        var outPitch = aimPitch

        if (entity != null && (jitter > 0f || lockJitter > 0f)) {
            // 低频慢漂移：随机游走
            wanderYaw = (wanderYaw * 0.90f + randomGaussian() * 0.25f).coerceIn(-1f, 1f)
            wanderPitch = (wanderPitch * 0.90f + randomGaussian() * 0.25f).coerceIn(-1f, 1f)

            // 高频微颤：按概率注入不规则抖动
            if (jitterChance.asBoolean) {
                tremorYaw = (tremorYaw * 0.55f + randomRange(-1f, 1f) * 0.55f).coerceIn(-1f, 1f)
                tremorPitch = (tremorPitch * 0.55f + randomRange(-1f, 1f) * 0.55f).coerceIn(-1f, 1f)
            } else {
                tremorYaw *= 0.80f
                tremorPitch *= 0.80f
            }

            val rawYaw = wanderYaw * 0.70f + tremorYaw * 0.50f
            val rawPitch = (wanderPitch * 0.70f + tremorPitch * 0.50f) * 0.75f

            if (locked) {
                // 锁定阶段：抖动必须留在碰撞箱内
                if (onTargetNow && lockJitter > 0f) {
                    val scale = 0.80f + 0.20f * (distance / (distance + 6f))
                    val amplitude = lockJitter * scale
                    val jitteredYaw = aimYaw + rawYaw * amplitude
                    val jitteredPitch = aimPitch + rawPitch * amplitude

                    if (isRotationOnEntity(entity, jitteredYaw, jitteredPitch, 0.02)) {
                        outYaw = jitteredYaw
                        outPitch = jitteredPitch
                    } else {
                        // 出箱就二分找到仍留在箱内的最大抖动比例
                        var low = 0f
                        var high = 1f
                        repeat(5) {
                            val mid = (low + high) * 0.5f
                            if (isRotationOnEntity(
                                    entity,
                                    aimYaw + rawYaw * amplitude * mid,
                                    aimPitch + rawPitch * amplitude * mid,
                                    0.02
                                )
                            ) {
                                low = mid
                            } else {
                                high = mid
                            }
                        }
                        val factor = low * 0.9f
                        outYaw = aimYaw + rawYaw * amplitude * factor
                        outPitch = aimPitch + rawPitch * amplitude * factor
                    }
                }
            } else {
                // 接近阶段：完整抖动，距离越近略微收窄（最低保留 60%）
                val scale = 0.60f + 0.40f * (distance / (distance + 6f))
                val amplitude = jitter * scale
                outYaw = aimYaw + rawYaw * amplitude
                outPitch = aimPitch + rawPitch * amplitude
            }
        } else {
            decayNoise()
        }

        outPitch = outPitch.coerceIn(-90f, 90f)

        lastOutYaw = outYaw
        lastOutPitch = outPitch
        return Rotation(outYaw, outPitch)
    }

    override fun calculateTicks(currentRotation: Rotation, targetRotation: Rotation): Int {
        var yaw = currentRotation.yaw
        var pitch = currentRotation.pitch
        var ticks = 0

        // 用区间下限估算，作为“最慢也能在这么多 tick 内到达”的上界
        val slowestYaw = turnSpeed.start.coerceAtLeast(0.5f)
        val slowestPitch = (slowestYaw * pitchFactor).coerceAtLeast(0.5f)

        while (ticks < 200) {
            val diff = Rotation(yaw, pitch).rotationDeltaTo(targetRotation)
            val distance = diff.length()
            if (distance < 0.05f) break

            val common = easeInFactor(ticks) * easeOutFactor(distance)
            val maxYawStep = slowestYaw * common
            val maxPitchStep = slowestPitch * common

            yaw = Mth.wrapDegrees(yaw + diff.deltaYaw.coerceIn(-maxYawStep, maxYawStep))
            pitch = (pitch + diff.deltaPitch.coerceIn(-maxPitchStep, maxPitchStep)).coerceIn(-90f, 90f)
            ticks++
        }

        return ticks
    }
}
