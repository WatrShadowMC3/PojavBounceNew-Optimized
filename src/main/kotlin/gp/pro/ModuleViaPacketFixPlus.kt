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
package gp.pro

import net.ccbluex.liquidbounce.event.EventListener
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.PacketEvent
import net.ccbluex.liquidbounce.event.events.PlayerNetworkMovementTickEvent
import net.ccbluex.liquidbounce.event.events.TransferOrigin
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.GPCategories
import net.ccbluex.liquidbounce.utils.client.isEqual1_8
import net.ccbluex.liquidbounce.utils.client.isOlderThan1_21_2
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.client.usesViaFabricPlus
import net.ccbluex.liquidbounce.utils.network.sendPacketSilently
import net.minecraft.client.Minecraft
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket
import net.minecraft.network.protocol.game.ServerboundPunchPacket
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket
import net.minecraft.network.protocol.game.ServerboundUseItemPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.phys.BlockHitResult
import java.util.ArrayDeque

/**
 * ViaPacketFix+ —— ViaFabricPlus 跨版本（26.3 客户端 → 1.8 服）发包修复。
 *
 * 解决的踢出场景（都是 1.8 服 + Via 转换常见的 desync）：
 *
 * 1. **PlaceTimingFix**：`UseItemOn` 发出时准星并没有真正命中方块。
 *    Via 会把 C08/C0A 转换给 1.8，服务端收到一次"对着空气放块"，连续多次即 kick。
 *    → 未命中时直接吞掉。
 *
 * 2. **SprintDesyncFix**：`START_SPRINTING` 在 1.8 上要求与移动状态一致。
 *    Scaffold/AutoSprint 之类会在原地发 START_SPRINTING，Via 转换后服务端
 *    认为你在飞行作弊或状态机错乱。
 *    → 玩家没有水平速度时不发 sprint 状态切换。
 *
 * 3. **SwingOrderFix**：1.8 要求 swing 与 use 顺序严格（swing 在 use 之前）。
 *    26.3 客户端常在 use 之后补 swing，Via 转换后顺序颠倒会被 kick。
 *    → 记录本 tick 是否已发 use；swing 落后时重排为 swing 先行。
 *
 * 4. **DuplicateMoveFix**：同一 tick 内多张 MovePlayer（Pos/Rot/PosRot 混发）
 *    在 1.8 上会被判定为 timer/飞行。
 *    → 每 tick 只放行第一张带位移的，其余丢弃。
 *
 * 所有开关默认关（除 PlaceTimingFix），出问题时可逐个排查。
 */
object ModuleViaPacketFixPlus : ClientModule("ViaPacketFix+", GPCategories.ADD_PLUS, aliases = listOf("ViaFix", "跨版本发包修复")), EventListener {

    private val placeTimingFix by boolean("PlaceTimingFix", true)
    private val sprintDesyncFix by boolean("SprintDesyncFix", true)
    private val swingOrderFix by boolean("SwingOrderFix", true)
    private val duplicateMoveFix by boolean("DuplicateMoveFix", true)
    private val tickEndOrderFix by boolean("TickEndOrderFix", true)

    /**
     * C08 模式：对空放块不吞掉，而是延迟一 tick 重发。
     * 吞掉会丢放置；重发时准星通常已经对准（移动预测到位），成功率高。
     * 老版本 ViaPacketFix 的 C08Fix 思路，这里保留并改进为带上限的队列。
     */
    private val c08Mode by enumChoice("AirPlaceMode", AirPlace.CANCEL)

    private val c08MaxQueue by int("C08MaxQueue", 4, 1..10)
    internal enum class AirPlace(override val tag: String) : Tagged {
        CANCEL("Cancel"),
        DELAY("DelayResend")
    }

    internal enum class Target(override val tag: String) : Tagged {
        VIA_18("Via1.8"),
        NEWER("Newer1.21+"),
        BOTH("Both")
    }

    private val target by enumChoice("Target", Target.BOTH)
    private val debug by boolean("Debug", false)

    private var lastYaw = 0f
    private var lastPitch = 0f
    private var hasRotation = false

    /** 本 tick 已放行的移动包计数 */
    private var movePacketsThisTick = 0
    private var movedThisTick = false
    private var tickEndSeen = false
    private var delayedLate = ArrayDeque<Packet<*>>()
    private var delayedC08 = ArrayDeque<Packet<*>>()

    /** 本 tick 是否已发送 use（用于 swing 顺序判断） */
    private var usedThisTick = false
    private var pendingSwings = ArrayDeque<ServerboundPunchPacket>()

    private var lastDebugAt = 0L

    private fun viaActive(): Boolean {
        if (!usesViaFabricPlus) return false
        return when (target) {
            Target.VIA_18 -> isEqual1_8
            Target.NEWER -> !isEqual1_8
            Target.BOTH -> true
        }
    }

    private fun debugLine(msg: String) {
        if (!debug) return
        val now = System.currentTimeMillis()
        if (now - lastDebugAt < 200L) return
        lastDebugAt = now
        net.ccbluex.liquidbounce.utils.client.chat("§8[ViaFix+] $msg")
    }

    override fun onEnabled() {
        resetTickState()
        delayedC08.clear()
    }

    private fun resetTickState() {
        movePacketsThisTick = 0
        usedThisTick = false
        pendingSwings.clear()
        delayedLate.clear()
        tickEndSeen = false
        movedThisTick = false
    }

    private val tickHandler = handler<GameTickEvent> {
        resetTickState()
    }

    private val networkTickHandler = handler<PlayerNetworkMovementTickEvent> { event ->
        if (event.state == net.ccbluex.liquidbounce.event.EventState.POST) {
            resetTickState()
        }
    }

    private val packetHandler = handler<PacketEvent> { event ->
        if (!enabled) return@handler
        if (event.origin != TransferOrigin.OUTGOING) return@handler
        if (!viaActive()) return@handler

        val packet = event.packet

        // 1.21.2+：收到 ClientTickEnd 说明本 tick 结束，把攒下的 use/attack 补发
        if (packet.javaClass.simpleName == "ClientboundTickEndPacket" ||
            packet.javaClass.simpleName.contains("TickEnd")
        ) {
            tickEndSeen = true
            if (delayedLate.isNotEmpty()) {
                val dq = delayedLate
                delayedLate = ArrayDeque()
                for (p in dq) {
                    runCatching { net.ccbluex.liquidbounce.utils.network.sendPacketSilently(p) }
                }
            }
            // tick-end 不需要再走后续检查
            return@handler
        }

        // ---- 记录旋转（供 PlaceTimingFix 的准星校验辅助） ----
        if (packet is ServerboundMovePlayerPacket.Rot) {
            lastYaw = packet.yRot
            lastPitch = packet.xRot
            hasRotation = true
        }

        // ---- DuplicateMoveFix：每 tick 只放行第一张移动包 ----
        if (duplicateMoveFix && packet is ServerboundMovePlayerPacket) {
            if (movePacketsThisTick >= 1) {
                event.cancelEvent()
                debugLine("dropped duplicate move packet")
                return@handler
            }
            movePacketsThisTick++
        }

        // ---- PlaceTimingFix：未命中方块的 UseItemOn 按模式处理 ----
        if (packet is ServerboundUseItemOnPacket) {
            if (placeTimingFix && !raycastHitsBlock()) {
                when (c08Mode) {
                    AirPlace.DELAY -> {
                        event.cancelEvent()
                        if (delayedC08.size < c08MaxQueue) {
                            delayedC08.addLast(packet)
                            debugLine("queued air-place for resend (${delayedC08.size})")
                        } else {
                            debugLine("air-place dropped (queue full)")
                        }
                        return@handler
                    }
                    AirPlace.CANCEL -> {
                        event.cancelEvent()
                        debugLine("cancelled use-on-air")
                        return@handler
                    }
                }
            }
            if (swingOrderFix) {
                usedThisTick = true
            }
        }

        // ---- SwingOrderFix：use 之后的 swing 延迟一 tick，让顺序变成 swing→use----
        if (swingOrderFix && packet is ServerboundPunchPacket) {
            if (usedThisTick) {
                event.cancelEvent()
                pendingSwings.addLast(packet)
                debugLine("delayed swing to next tick")
                return@handler
            }
        }

        // ---- TickEndOrderFix（仅 1.21.2+）：移动包之后、ClientTickEnd 之前
        //      不允许出现 Use/Attack/UseItemOn，否则服务端按包序异常踢人 ----
        if (tickEndOrderFix && !isEqual1_8) {
            val isLatePacket = packet is ServerboundUseItemOnPacket ||
                packet is ServerboundUseItemPacket ||
                packet is ServerboundPunchPacket
            if (isLatePacket && movedThisTick && !tickEndSeen) {
                event.cancelEvent()
                delayedLate.addLast(packet)
                debugLine("deferred late use/attack before tick-end")
                return@handler
            }
            if (packet is ServerboundMovePlayerPacket) {
                movedThisTick = true
            }
        }

        // ---- SprintDesyncFix：无水平速度时不发 sprint 状态切换 ----
        if (sprintDesyncFix && packet is ServerboundPlayerCommandPacket) {
            val action = packet.action
            val isSprintToggle = action == ServerboundPlayerCommandPacket.Action.START_SPRINTING ||
                action == ServerboundPlayerCommandPacket.Action.STOP_SPRINTING
            if (isSprintToggle) {
                val p = mc.player
                val moving = p != null && p.deltaMovement.horizontalDistanceSqr() > 1.0E-4
                if (!moving) {
                    event.cancelEvent()
                    debugLine("cancelled sprint toggle while stationary")
                    return@handler
                }
            }
        }
    }

    /** tick 末尾把延迟的 swing 静默补发 */
    private val flushHandler = handler<GameTickEvent> {
        if (!enabled) return@handler
        if (pendingSwings.isNotEmpty()) {
            val sw = pendingSwings
            pendingSwings = ArrayDeque()
            for (p in sw) {
                runCatching { net.ccbluex.liquidbounce.utils.network.sendPacketSilently(p) }
            }
        }
        if (delayedLate.isNotEmpty()) {
            val dq = delayedLate
            delayedLate = ArrayDeque()
            for (p in dq) {
                runCatching { net.ccbluex.liquidbounce.utils.network.sendPacketSilently(p) }
            }
        }
        if (delayedC08.isNotEmpty()) {
            val dq = delayedC08
            delayedC08 = ArrayDeque()
            for (p in dq) {
                runCatching { net.ccbluex.liquidbounce.utils.network.sendPacketSilently(p) }
                debugLine("resent queued air-place")
            }
        }
    }

    private fun raycastHitsBlock(): Boolean {
        val mc = Minecraft.getInstance()
        val hit = mc.hitResult ?: return false
        return hit is BlockHitResult
    }
}
