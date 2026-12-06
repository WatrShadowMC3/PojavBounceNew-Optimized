/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Copyright (c) 2015 - 2026 CCBlueX
 *
 * LiquidBounce is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package net.ccbluex.liquidbounce.features.command.commands.ingame

import com.mojang.brigadier.CommandDispatcher
import net.ccbluex.liquidbounce.features.command.CommandRegistrar
import net.ccbluex.liquidbounce.features.command.brigadier.ClientCommandSource
import net.ccbluex.liquidbounce.features.command.brigadier.register
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleMusicPlayer
import net.ccbluex.liquidbounce.features.module.modules.render.music.AndroidAudioPlayer
import net.ccbluex.liquidbounce.utils.client.MessageMetadata
import net.ccbluex.liquidbounce.utils.client.chat
import net.ccbluex.liquidbounce.utils.client.markAsError
import net.ccbluex.liquidbounce.utils.client.regular

/**
 * 音乐播放器控制命令。
 *
 * `.music play|pause|next|prev|list|refresh`
 */
object CommandMusic : CommandRegistrar {

    override fun register(dispatcher: CommandDispatcher<ClientCommandSource>) {
        dispatcher.register("music") {
            exec {
                val state = if (AndroidAudioPlayer.playing) "播放中" else "已暂停"
                chat(
                    regular("§bMusic §7| §f${AndroidAudioPlayer.currentName() ?: "未在播放"} §7($state)"),
                    metadata = MessageMetadata(id = "Cmusic#state"),
                )
                1
            }

            literal("play") {
                exec {
                    val ok = ModuleMusicPlayer.toggle()
                    if (!ok && !AndroidAudioPlayer.available) {
                        chat(markAsError("当前环境无法播放音频：${AndroidAudioPlayer.error ?: "未知原因"}"))
                    } else {
                        chat(regular("§a播放 §f${AndroidAudioPlayer.currentName() ?: ""}"))
                    }
                    1
                }
            }

            literal("pause") {
                exec {
                    AndroidAudioPlayer.pause()
                    chat(regular("§7已暂停"))
                    1
                }
            }

            literal("stop") {
                exec {
                    AndroidAudioPlayer.stop()
                    chat(regular("§7已停止"))
                    1
                }
            }

            literal("next") {
                exec {
                    ModuleMusicPlayer.next()
                    chat(regular("§a下一首 §f${AndroidAudioPlayer.currentName() ?: ""}"))
                    1
                }
            }

            literal("prev") {
                exec {
                    ModuleMusicPlayer.prev()
                    chat(regular("§a上一首 §f${AndroidAudioPlayer.currentName() ?: ""}"))
                    1
                }
            }

            literal("refresh") {
                exec {
                    ModuleMusicPlayer.refresh()
                    chat(regular("§7已扫描到 §f${ModuleMusicPlayer.trackCount()} §7首"))
                    1
                }
            }

            literal("test") {
                exec {
                    AndroidAudioPlayer.init()
                    val dir = ModuleMusicPlayer.musicDir()
                    chat(regular("§7--- 音乐自检 ---"))
                    chat(regular("§7目录: §f${dir.absolutePath}"))
                    chat(regular("§7目录存在: §f${dir.isDirectory}"))
                    chat(regular("§7扫到音频: §f${ModuleMusicPlayer.trackCount()} 首"))
                    chat(regular("§7MediaPlayer: §f${if (AndroidAudioPlayer.available) "可用" else "不可用"}"))
                    AndroidAudioPlayer.error?.let { chat(markAsError("§7错误: §f$it")) }
                    1
                }
            }

            literal("list") {
                exec {
                    val names = ModuleMusicPlayer.trackNames()
                    if (names.isEmpty()) {
                        chat(markAsError("目录里没有音频文件（支持 mp3/flac/ogg/wav/m4a）"))
                    } else {
                        chat(regular("§7共 ${names.size} 首："))
                        names.take(12).forEachIndexed { i, n ->
                            chat(regular("  §7$i. §f$n"))
                        }
                    }
                    1
                }
            }
        }
    }
}
