package net.ccbluex.liquidbounce.integration.title

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.client.gui.screens.TitleScreen
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen

object TitleScreenHook {
    @Volatile
    private var registered = false

    fun register() {
        if (registered) return
        registered = true
        ClientTickEvents.END_CLIENT_TICK.register(ClientTickEvents.EndTick { client ->
            when (client.gui.screen()) {
                is TitleScreen -> client.gui.setScreen(CustomTitleScreen())
                // 断线后 / “返回服务器列表”时游戏会重新打开原版 JoinMultiplayerScreen，这里也替换成我们的官方主题列表
                is JoinMultiplayerScreen -> client.gui.setScreen(LiquidMultiplayerScreen(null))
            }
        })
    }
}
