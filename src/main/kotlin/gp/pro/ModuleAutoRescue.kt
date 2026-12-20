package gp.pro

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.ModuleToggleEvent
import net.ccbluex.liquidbounce.event.events.NotificationEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.movement.ModuleFreeze
import net.ccbluex.liquidbounce.utils.client.notification
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos

/**
 * 自动自救：检测到玩家脚下连续很长一段没有方块、或者脚下是虚空时，自动开启 Freeze（冻结）。
 *
 * 检测方法：从玩家脚下那一格开始向下逐格扫描，最多 [depth] 格。
 * 只要这一段里全是空气/可替换方块（水、草等），就认为下方是悬空或虚空，触发冻结。
 */
object ModuleAutoRescue : ClientModule("AutoRescue", ModuleCategories.MOVEMENT, disableOnQuit = true) {

    internal val depth by int("Depth", 32, 1..256, "blocks")
    internal val triggerMode by enumChoice("Trigger", TriggerMode.FALLING)
    internal val ignoreCreative by boolean("IgnoreCreative", true)
    internal val ignoreElytra by boolean("IgnoreElytra", true)
    internal val notify by boolean("Notify", true)

    internal enum class TriggerMode(override val tag: String) : Tagged {
        FALLING("Falling"),
        ALWAYS("Always"),
    }

    private var rescueTriggered = false
    private var userDisabledFreeze = false
    private var internalToggle = false

    private val scanPos = BlockPos.MutableBlockPos()

    override fun onDisabled() {
        rescueTriggered = false
        userDisabledFreeze = false
        super.onDisabled()
    }

    /**
     * 玩家手动关闭 Freeze 时不立刻重新开启，避免自动自救把玩家锁在空中无法手动解除；
     * 等脚下恢复安全后再解除这个抑制状态。
     */
    private val toggleHook = handler<ModuleToggleEvent> { event ->
        if (event.moduleName == "Freeze" && !internalToggle) {
            userDisabledFreeze = !event.enabled
        }
    }

    private val tickHandler = handler<GameTickEvent> {
        val p = mc.player ?: return@handler
        val level = mc.level ?: return@handler
        if (p.isDeadOrDying) return@handler
        if (ignoreCreative && (p.isCreative || p.isSpectator)) return@handler
        if (ignoreElytra && p.isFallFlying) return@handler

        if (!isNoSupportBelow(p, level)) {
            rescueTriggered = false
            userDisabledFreeze = false
            return@handler
        }

        // FALLING 模式下只在真正下落时触发（上升 / 悬停不会误触发）
        if (triggerMode == TriggerMode.FALLING && (p.onGround() || p.deltaMovement.y >= 0.0)) {
            return@handler
        }

        if (ModuleFreeze.enabled || userDisabledFreeze) {
            return@handler
        }

        internalToggle = true
        try {
            ModuleFreeze.enabled = true
        } finally {
            internalToggle = false
        }

        if (!rescueTriggered) {
            rescueTriggered = true
            if (notify) {
                notification(
                    "AutoRescue",
                    "脚下无方块/虚空，已自动开启冻结",
                    NotificationEvent.Severity.INFO
                )
            }
        }
    }

    /**
     * 脚下 [depth] 格内没有任何可站立的方块（或已低于世界最低高度）时返回 true。
     */
    private fun isNoSupportBelow(p: LocalPlayer, level: net.minecraft.client.multiplayer.ClientLevel): Boolean {
        val baseX = p.blockPosition().x
        val baseZ = p.blockPosition().z
        val minY = level.minY
        // 从脚所在的那一格开始扫（而不是 -1），否则站在台阶/台阶方块边上会漏掉支撑方块
        var y = p.blockPosition().y
        var remaining = depth

        while (remaining > 0 && y >= minY) {
            val state = level.getBlockState(scanPos.set(baseX, y, baseZ))
            if (!state.isAir && !state.canBeReplaced()) {
                return false
            }
            y--
            remaining--
        }

        return true
    }

}
