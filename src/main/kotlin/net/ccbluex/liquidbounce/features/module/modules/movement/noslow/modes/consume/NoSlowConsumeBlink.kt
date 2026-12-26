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
package net.ccbluex.liquidbounce.features.module.modules.movement.noslow.modes.consume

import net.ccbluex.liquidbounce.config.types.group.Mode
import net.ccbluex.liquidbounce.config.types.group.ModeValueGroup
import net.ccbluex.liquidbounce.event.events.BlinkPacketEvent
import net.ccbluex.liquidbounce.event.events.TransferOrigin
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.blink.BlinkManager
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket

/**
 * Generic blink-based NoSlow consume mode (issue CCBlueX/LiquidBounce#9768).
 *
 * Holds movement packets while the item is in use and sends them once the use is over,
 * so the server sees the player standing where the use started until it has ended.
 */
internal class NoSlowConsumeBlink(override val parent: ModeValueGroup<*>) : Mode("Blink") {

    private val startAfterTicks by int("StartAfterTicks", 0, 0..40, "ticks")
    private val allPackets by boolean("AllPackets", false)

    /** True while the use is still in its straight [startAfterTicks] ticks. */
    val isBeforeHold: Boolean
        get() = player.ticksUsingItem <= startAfterTicks

    @Suppress("unused")
    private val blinkHandler = handler<BlinkPacketEvent> { event ->
        if (event.origin != TransferOrigin.OUTGOING || !isHolding()) {
            return@handler
        }

        val packet = event.packet
        event.action = when {
            // Asked once per frame whether the queue may go out. Not while the use lasts.
            packet == null -> BlinkManager.Action.PASS

            // These end the use on the server. Held back, they would arrive behind the movement
            // they should overtake.
            packet.endsUseOnServer() -> BlinkManager.Action.PASS

            packet is ServerboundMovePlayerPacket || allPackets -> BlinkManager.Action.QUEUE

            // Sent at once, and without letting the queue out with it.
            else -> BlinkManager.Action.PASS
        }
    }

    private fun isHolding() = !isBeforeHold

    private fun Packet<*>.endsUseOnServer() =
        this is ServerboundPlayerActionPacket || this is ServerboundSetCarriedItemPacket

}
