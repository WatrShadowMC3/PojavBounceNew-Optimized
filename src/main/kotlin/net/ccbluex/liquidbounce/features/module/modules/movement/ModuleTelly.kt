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
 */
package net.ccbluex.liquidbounce.features.module.modules.movement

import net.ccbluex.liquidbounce.utils.kotlin.EventPriorityConvention
import net.ccbluex.liquidbounce.event.EventState
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.KeyEvent
import net.ccbluex.liquidbounce.event.events.MouseButtonEvent
import net.ccbluex.liquidbounce.event.events.MovementInputEvent
import net.ccbluex.liquidbounce.event.events.PacketEvent
import net.ccbluex.liquidbounce.event.events.PlayerNetworkMovementTickEvent
import net.ccbluex.liquidbounce.event.events.SprintEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.events.WorldRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.movement.telly.Telly
import net.ccbluex.liquidbounce.features.module.modules.movement.telly.host.Category as HostCategory
import net.ccbluex.liquidbounce.features.module.modules.movement.telly.host.EventBus
import net.ccbluex.liquidbounce.features.module.modules.movement.telly.host.GameJoinedEvent
import net.ccbluex.liquidbounce.features.module.modules.movement.telly.host.HostRegistry
import net.ccbluex.liquidbounce.features.module.modules.movement.telly.host.KeyPressEvent
import net.ccbluex.liquidbounce.features.module.modules.movement.telly.host.KeyboardInputEvent
import net.ccbluex.liquidbounce.features.module.modules.movement.telly.host.Module as HostModule
import net.ccbluex.liquidbounce.features.module.modules.movement.telly.host.MousePressEvent
import net.ccbluex.liquidbounce.features.module.modules.movement.telly.host.PacketEvent as HostPacketEvent
import net.ccbluex.liquidbounce.features.module.modules.movement.telly.host.PlayerTickEvent
import net.ccbluex.liquidbounce.features.module.modules.movement.telly.host.Render3DEvent
import net.ccbluex.liquidbounce.features.module.modules.movement.telly.host.Scaffold
import net.ccbluex.liquidbounce.features.module.modules.movement.telly.host.SendPositionEvent
import net.ccbluex.liquidbounce.features.module.modules.world.ModuleTimer
import net.ccbluex.liquidbounce.features.module.modules.world.scaffold.ModuleScaffold
import net.ccbluex.liquidbounce.event.events.TransferOrigin
import net.ccbluex.liquidbounce.utils.client.chat
import net.ccbluex.liquidbounce.utils.client.regular
import net.ccbluex.liquidbounce.utils.movement.DirectionalInput
import java.util.function.BiConsumer
import java.util.function.BooleanSupplier

/**
 * LiquidBounce 侧的宿主适配：把事件总线接到 Epsilon 版 `Telly.java`（本仓库内逐函数照搬的那份）。
 *
 * 这里只做三件事：转发事件、把脚本算出来的输入/静默俯仰写回玩家、把模块名映射到 LiquidBounce 的同名模块。
 * 脚本本体（`...movement.telly.Telly`）与 EPS 原文件逐行一致，除包名/import 与两个只读访问器外没有任何改动。
 */
object ModuleTelly : ClientModule(
    "Telly",
    ModuleCategories.MOVEMENT,
    aliases = listOf("LegitTelly"),
    disableOnQuit = true
) {

    private val script: Telly
        get() = Telly.INSTANCE

    private var sprintDesired = false
    private var silentYawRestore: Float? = null
    private var silentPitchRestore: Float? = null

    private object SafeWalkAdapter : HostModule("SafeWalk", HostCategory.MOVEMENT) {
        override fun isEnabled(): Boolean = ModuleSafeWalk.enabled
        override fun setEnabled(state: Boolean) {
            ModuleSafeWalk.enabled = state
        }
    }

    private object TimerAdapter : HostModule("Timer", HostCategory.MOVEMENT) {
        override fun isEnabled(): Boolean = ModuleTimer.enabled
        override fun setEnabled(state: Boolean) {
            ModuleTimer.enabled = state
        }
    }

    init {
        HostRegistry.MODULES += SafeWalkAdapter
        HostRegistry.MODULES += TimerAdapter
        HostRegistry.CHAT = BiConsumer { _, message -> chat(regular("Telly | $message")) }
        Scaffold.STATE = BooleanSupplier { ModuleScaffold.enabled }
    }

    override fun onEnabled() {
        script.setEnabled(true)
    }

    override fun onDisabled() {
        script.setEnabled(false)
    }

    /** MixinMinecraft 在 `startUseItem` 前调用：激活计时与运行期间禁止本机自行放置。 */
    fun shouldSuppressBlockInteract(): Boolean =
        script.isRunning || script.isActivationPromptActive

    private var scriptTick = 0

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        if (!enabled) {
            return@handler
        }
        scriptTick++
        EventBus.dispatch(script, PlayerTickEvent.Pre())
    }

    @Suppress("unused")
    private val inputHandler = handler<MovementInputEvent>(priority = EventPriorityConvention.FINAL_DECISION) { event ->
        if (!enabled) {
            return@handler
        }

        val input = event.directionalInput
        val scriptEvent = KeyboardInputEvent().apply {
            setForward((if (input.forwards) 1.0f else 0.0f) + (if (input.backwards) -1.0f else 0.0f))
            setStrafe((if (input.left) 1.0f else 0.0f) + (if (input.right) -1.0f else 0.0f))
            setJump(event.jump)
            setSneak(event.sneak)
            setSprint(mc.options.keySprint.isDown)
        }

        EventBus.dispatch(script, scriptEvent)

        event.directionalInput = DirectionalInput(
            forwards = scriptEvent.forward > 0.01f,
            backwards = scriptEvent.forward < -0.01f,
            left = scriptEvent.strafe > 0.01f,
            right = scriptEvent.strafe < -0.01f
        )
        event.jump = scriptEvent.isJump
        event.sneak = scriptEvent.isSneak
        sprintDesired = scriptEvent.isSprint
    }

    @Suppress("unused")
    private val sprintHandler = handler<SprintEvent> { event ->
        if (enabled && event.source == SprintEvent.Source.INPUT) {
            event.sprint = sprintDesired
        }
    }

    @Suppress("unused")
    private val networkMoveHandler = handler<PlayerNetworkMovementTickEvent> { event ->
        if (!enabled) {
            return@handler
        }
        val player = player

        when (event.state) {
            EventState.PRE -> {
                val sendPosition = SendPositionEvent()
                EventBus.dispatch(script, sendPosition)
                if (sendPosition.isYawSet) {
                    silentYawRestore = player.yRot
                    player.yRot = sendPosition.yaw
                    player.yHeadRot = sendPosition.yaw
                }
                if (sendPosition.isPitchSet) {
                    silentPitchRestore = player.xRot
                    player.xRot = sendPosition.pitch
                }
            }

            EventState.POST -> {
                silentYawRestore?.let { player.yRot = it; player.yHeadRot = it }
                silentPitchRestore?.let { player.xRot = it }
                silentYawRestore = null
                silentPitchRestore = null
                EventBus.dispatch(script, PlayerTickEvent.Post())
                // 原版那个「渲染帧回调」是在本 tick 移动已发完、下一 tick 之前跑的。
                // 这里放在 POST（发包之后）正好是同一相位，且不进入真正的渲染通道。
                EventBus.dispatch(script, Render3DEvent())
            }
        }
    }

    @Suppress("unused")
    private val packetHandler = handler<PacketEvent> { event ->
        if (!enabled) {
            return@handler
        }
        val scriptEvent = if (event.origin == TransferOrigin.OUTGOING) {
            HostPacketEvent.Send(event.packet)
        } else {
            HostPacketEvent.Receive(event.packet)
        }
        if (EventBus.dispatch(script, scriptEvent)) {
            event.cancelEvent()
        }
    }

    @Suppress("unused")
    private val keyHandler = handler<KeyEvent> { event ->
        if (!enabled) {
            return@handler
        }
        EventBus.dispatch(script, KeyPressEvent(event.key.value, event.action))
    }

    @Suppress("unused")
    private val mouseHandler = handler<MouseButtonEvent> { event ->
        if (!enabled) {
            return@handler
        }
        EventBus.dispatch(script, MousePressEvent(event.button, event.action))
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        if (!enabled) {
            return@handler
        }
        EventBus.dispatch(script, GameJoinedEvent())
    }
}
