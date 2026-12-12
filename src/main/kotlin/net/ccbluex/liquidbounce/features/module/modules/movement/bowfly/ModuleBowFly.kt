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
package net.ccbluex.liquidbounce.features.module.modules.movement.bowfly

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.EventState
import net.ccbluex.liquidbounce.event.events.PacketEvent
import net.ccbluex.liquidbounce.event.events.PlayerNetworkMovementTickEvent
import net.ccbluex.liquidbounce.event.events.TransferOrigin
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.utils.client.InteractionTracker.untracked
import net.ccbluex.liquidbounce.utils.client.chat
import net.ccbluex.liquidbounce.utils.client.interaction
import net.ccbluex.liquidbounce.utils.client.markAsError
import net.ccbluex.liquidbounce.utils.client.network
import net.ccbluex.liquidbounce.utils.entity.withStrafe
import net.ccbluex.liquidbounce.utils.network.sendPacketSilently
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket
import net.minecraft.network.protocol.game.ServerboundUseItemPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.Items

/**
 * BowFly - 拉弓包位移
 *
 * 原理（不是普通的 velocity fly，本质是包编排）：
 *
 * 1. 服务端只在 `isUsingItem()` 为真时才认为玩家在拉弓。客户端用
 *    `ServerboundUseItemPacket` 进入 use 状态，用
 *    `ServerboundPlayerActionPacket(RELEASE_USE_ITEM)` 退出。
 * 2. 弓只有在 use 计时满 20 tick 后 release 才会 `shoot()`。只要每次
 *    release 之后在满弓前重新 use，服务端永远拉不满 —— 箭不会被消耗，
 *    也不会发射，但 use 状态机在每个 tick 内都被翻转一次。
 * 3. 反作弊（Grim 系）对 "using item" 的预测模型与普通行走不同：
 *    它按 usingItem 分支的输入限制和摩擦重新模拟位移，同时
 *    `RELEASE -> USE` 的同 tick 翻转会重置它缓存的 movement input。
 *    在这个窗口里客户端直接改 `deltaMovement`，预测基数与实际位移
 *    产生偏差，但状态帧不连续会被当成 "状态切换" 而不是 "加速"。
 * 4. 真正让位移成立的是本地 motion 注入（applyMotion）：
 *    包只负责让服务端/反作弊相信你在拉弓。
 *
 * 官方 LiquidBounce 没有这个模式，这里按包级实现，参数全部可调。
 */
object ModuleBowFly : ClientModule(
    "BowFly",
    ModuleCategories.MOVEMENT,
    aliases = listOf("BowPacketFly", "ArrowFly", "拉弓包")
) {

    internal enum class BowMode(override val tag: String) : Tagged {
        /** 每 tick 循环 RELEASE_USE_ITEM -> USE_ITEM，箭不射出，use 状态持续翻转 */
        RELEASE_LOOP("ReleaseLoop"),

        /** 只进入 use 状态并保持，位移靠 motion 注入，适合 Grim 的 slow 分支 */
        HOLD_BURST("HoldBurst"),

        /** 攒位移包，release 同一 tick 一次性补齐（blink flush） */
        BLINK_FLUSH("BlinkFlush")
    }

    private val mode by enumChoice("Mode", BowMode.RELEASE_LOOP)

    private val speed by float("Speed", 0.42f, 0.1f..3f, "blocks/tick")
    private val vertical by float("Vertical", 0.0f, -1f..1f, "blocks/tick")
    private val glide by float("Glide", 0.0f, -1f..1f, "blocks/tick")

    private val releaseInterval by int("ReleaseInterval", 1, 1..8, "ticks")
    private val burstTicks by int("BurstTicks", 3, 1..10, "ticks")
    private val blinkTicks by int("BlinkTicks", 2, 1..10, "ticks")

    private val setbackPause by int("SetbackPause", 12, 0..60, "ticks")
    private val requireBow by boolean("RequireBow", true)
    private val disableOnGround by boolean("DisableOnGround", true)
    private val chatWarn by boolean("ChatWarn", true)

    private var releaseCooldown = 0
    private var setbackTicks = 0
    private var blinkCounter = 0
    private var burstCounter = 0
    private val queuedMoves = ArrayDeque<ServerboundMovePlayerPacket>()

    private val bowHand: InteractionHand?
        get() = when {
            player.mainHandItem.`is`(Items.BOW) -> InteractionHand.MAIN_HAND
            else -> null
        }

    override fun onEnabled() {
        releaseCooldown = 0
        setbackTicks = 0
        blinkCounter = 0
        burstCounter = 0
        queuedMoves.clear()

        if (requireBow && bowHand == null) {
            if (chatWarn) {
                chat(markAsError("[BowFly] 主手没有弓，先拿弓再开"))
            }
            enabled = false
        }
    }

    override fun onDisabled() {
        queuedMoves.clear()
    }

    /**
     * 关键发包：同 tick 内先 RELEASE 再 USE。
     * `untracked` 让 InteractionTracker 不要把这组包当成真实拉弓，
     * `startPrediction` 负责给 UseItem 包分配合法的 sequence。
     */
    private fun sendReleaseThenUse(hand: InteractionHand) {
        untracked {
            network.send(
                ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM,
                    BlockPos.ZERO,
                    Direction.DOWN
                )
            )

            interaction.startPrediction(world) { sequence ->
                ServerboundUseItemPacket(hand, sequence, player.yRot, player.xRot)
            }
        }
    }

    private fun sendUseOnly(hand: InteractionHand) {
        untracked {
            interaction.startPrediction(world) { sequence ->
                ServerboundUseItemPacket(hand, sequence, player.yRot, player.xRot)
            }
        }
    }

    private fun applyMotion() {
        if (disableOnGround && player.onGround() && vertical <= 0f) {
            player.deltaMovement.y = 0.42
        }

        player.deltaMovement = player.deltaMovement.withStrafe(speed = speed.toDouble())
        player.deltaMovement.y = when {
            player.input.keyPresses.jump && !player.input.keyPresses.shift -> vertical.toDouble()
            player.input.keyPresses.shift && !player.input.keyPresses.jump -> (-vertical).toDouble()
            disableOnGround && player.onGround() && vertical <= 0f -> player.deltaMovement.y
            else -> glide.toDouble()
        }
    }

    @Suppress("unused")
    private val networkTickHandler = handler<PlayerNetworkMovementTickEvent> { event ->
        if (setbackTicks > 0) {
            setbackTicks--
            return@handler
        }

        val hand = bowHand
        if (hand == null) {
            if (requireBow) {
                if (chatWarn) {
                    chat(markAsError("[BowFly] 弓不在主手，已关闭"))
                }
                enabled = false
            }
            return@handler
        }

        when (event.state) {
            EventState.PRE -> {
                when (mode) {
                    BowMode.RELEASE_LOOP -> {
                        if (releaseCooldown-- <= 0) {
                            sendReleaseThenUse(hand)
                            releaseCooldown = releaseInterval
                        }
                    }

                    BowMode.HOLD_BURST -> {
                        if (!player.isUsingItem) {
                            sendUseOnly(hand)
                        }
                        burstCounter = burstTicks
                    }

                    BowMode.BLINK_FLUSH -> {
                        if (blinkCounter < blinkTicks) {
                            sendReleaseThenUse(hand)
                            blinkCounter++
                        }
                    }
                }

                applyMotion()
            }

            EventState.POST -> {
                when (mode) {
                    BowMode.BLINK_FLUSH -> {
                        if (queuedMoves.isNotEmpty()) {
                            queuedMoves.forEach { sendPacketSilently(it) }
                            queuedMoves.clear()
                        }
                        blinkCounter = 0
                    }

                    BowMode.HOLD_BURST -> {
                        if (burstCounter > 0) {
                            burstCounter--
                        }
                    }

                    else -> Unit
                }
            }
        }
    }

    /**
     * BLINK_FLUSH：把本 tick 的位移包吃掉存起来，延迟到 POST 统一补发。
     * 这样 release 前服务端最后看到的位置是旧的，flush 时一次性推进，
     * Grim 的位置补偿会把这段位移算成 packet 抖动而不是逐 tick 加速。
     */
    @Suppress("unused")
    private val packetHandler = handler<PacketEvent> { event ->
        if (event.origin == TransferOrigin.OUTGOING &&
            mode == BowMode.BLINK_FLUSH &&
            event.packet is ServerboundMovePlayerPacket &&
            blinkCounter in 1..blinkTicks
        ) {
            queuedMoves.addLast(event.packet)
            event.cancelEvent()
        }

        if (event.origin == TransferOrigin.INCOMING && event.packet is ClientboundPlayerPositionPacket) {
            setbackTicks = setbackPause
            if (chatWarn) {
                chat(markAsError("[BowFly] 被拉回，暂停 $setbackPause tick"))
            }
        }
    }
}
