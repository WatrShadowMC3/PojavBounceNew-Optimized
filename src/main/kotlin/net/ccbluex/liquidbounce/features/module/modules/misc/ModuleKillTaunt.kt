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
package net.ccbluex.liquidbounce.features.module.modules.misc

import net.ccbluex.liquidbounce.event.events.AttackEntityEvent
import net.ccbluex.liquidbounce.event.events.ChatReceiveEvent
import net.ccbluex.liquidbounce.event.events.DeathEvent
import net.ccbluex.liquidbounce.event.events.EntityHealthUpdateEvent
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.PlayerDeathEvent
import net.ccbluex.liquidbounce.event.events.PlayerKillEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player

/**
 * 击杀嘲讽（KillTaunt）
 *
 * 击杀玩家后在公屏发送一条嘲讽消息。
 * 默认通过聊天栏的击杀提示（ChatPatterns）检测击杀；关闭 ChatDetection 后改由
 * 本地击杀事件（PlayerKillEvent）触发。
 */
object ModuleKillTaunt : ClientModule(
    "KillTaunt",
    ModuleCategories.MISC,
    state = true,
) {

    private val messages by textList("Messages", mutableListOf(
        "但瞪着我也改变不了事实嘛，杂鱼 @player 嘻嘻♥",
        "哎呀，杂鱼 @player 生气的表情好可怕哦～",
        "慢吞吞的杂鱼 @player 再练一百年也追不上我啦～",
        "略略略～杂鱼 @player 想抓我？",
        "杂鱼 @player 好丢人哦～",
        "明明什么都做不好，杂鱼 @player 还在摆架子呀？",
        "杂～鱼♡ @player 这条杂～鱼♡",
        "难道杂鱼 @player 的力气都用在叹气上了吗？",
        "@player 真是弱不禁风的杂鱼废物～",
        "哈？杂鱼 @player 连这个都搬不动吗？",
        "杂～鱼 @player♥",
        "脸好红哦，要不要借杂鱼 @player 个肩膀哭一下啊？",
        "杂鱼 @player 怎么不说话了？",
        "哇，杂鱼 @player 输掉了诶！",
        "@player 真是彻头彻尾的杂鱼笨蛋呢～",
        "连这种操作都会失误，杂鱼 @player 脑子是装饰品吗？",
        "手忙脚乱的样子好难看哦，杂鱼 @player♡～",
        "噗嗤，杂鱼 @player 刚才放狠话的气势去哪了呀？",
        "@player 真是个没用的杂～鱼♥呢！",
        "才这种程度就顶不住了吗，杂鱼 @player？",
        "@player 这条杂鱼～不会吧不会吧？",
    ))

    private val chatPatterns by textList("ChatPatterns", mutableListOf(
        "{killer} 被 {victim}射杀",
        "{killer} 被 {victim}击杀",
        "{killer} 被 {victim}",
        "{killer}  击杀了  {victim}",
        "{killer} 击杀了 {victim}",
        "{killer} 杀死了 {victim}",
        "{killer} 击败了 {victim}",
        "{killer} 干掉了 {victim}",
        "{killer} killed {victim} using",
        "{killer} killed {victim}",
        "{victim} was killed by {killer}",
        "{victim} was slain by {killer}",
    ))

    private val cooldown by int("Cooldown", 1500, 0..60000, "ms")
    private val oncePerPlayer by boolean("OncePerPlayer", true)
    private val chatDetection by boolean("ChatDetection", true)
    // 不依赖聊天栏/死亡消息：攻击命中的玩家血量归零或实体消失即视为击杀
    private val localDetection by boolean("LocalDetection", true)
    private val debug by boolean("Debug", false)

    private val placeholder = Regex("\\{(killer|victim)\\}")

    /** 已嘲讽过的玩家（小写） */
    private val taunted = HashSet<String>()
    private var lastTauntAt = 0L
    private var lastVictimKey = ""
    private var lastVictimAt = 0L

    private class TrackedAttack(val entity: LivingEntity, val timeMs: Long)

    /** 本地击杀检测：最近攻击过的玩家实体 */
    private val trackedAttacks = HashMap<Int, TrackedAttack>()

    @Suppress("unused")
    private val chatHandler = handler<ChatReceiveEvent> { event ->
        if (!chatDetection) return@handler
        val self = mc.player?.gameProfile?.name ?: return@handler
        val text = normalizeSpaces(stripFormatting(event.message))
        for (pattern in chatPatterns) {
            val regex = compilePattern(pattern) ?: continue
            val match = regex.find(text) ?: continue
            val victim = resolveVictim(pattern, match, self) ?: continue
            if (victim.isNotBlank()) {
                taunt(victim)
                return@handler
            }
        }
    }

    @Suppress("unused")
    private val killHandler = handler<PlayerKillEvent> { event ->
        if (chatDetection) return@handler
        taunt(event.victim)
    }

    // ============================== 本地击杀检测 ==============================

    @Suppress("unused")
    private val attackHandler = handler<AttackEntityEvent> { event ->
        if (!localDetection || event.isCancelled) return@handler
        val target = event.entity
        if (target is Player && target !== mc.player) {
            trackedAttacks[target.id] = TrackedAttack(target, System.currentTimeMillis())
        }
    }

    @Suppress("unused")
    private val healthHandler = handler<EntityHealthUpdateEvent> { event ->
        if (!localDetection || event.new > 0f) return@handler
        localKill(event.entity, "health")
    }

    @Suppress("unused")
    private val localTickHandler = handler<GameTickEvent> {
        if (!localDetection || trackedAttacks.isEmpty()) return@handler
        val now = System.currentTimeMillis()
        for (id in trackedAttacks.keys.toList()) {
            val record = trackedAttacks[id] ?: continue
            val entity = record.entity
            if (now - record.timeMs > LOCAL_KILL_WINDOW_MS) {
                trackedAttacks.remove(id)
            } else if (entity.health <= 0f) {
                // 只认血量真正归零的死亡；实体被移除（退出游戏/离开视野/重生清场）不算击杀
                localKill(entity, "tick")
            }
        }
    }

    private fun localKill(entity: LivingEntity, source: String) {
        if (entity === mc.player) return
        if (mc.player?.isAlive != true) return
        val record = trackedAttacks.remove(entity.id) ?: return
        if (System.currentTimeMillis() - record.timeMs > LOCAL_KILL_WINDOW_MS) return
        val victim = entity.scoreboardName
        if (victim.isBlank()) return
        if (debug) {
            logger.info("[KillTaunt] local kill detected ({}) victim={}", source, victim)
        }
        taunt(victim)
    }

    @Suppress("unused")
    private val deathHandler = handler<DeathEvent> {
        trackedAttacks.clear()
    }

    @Suppress("unused")
    private val playerDeathHandler = handler<PlayerDeathEvent> {
        trackedAttacks.clear()
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        taunted.clear()
        trackedAttacks.clear()
        lastVictimKey = ""
    }

    override fun onDisabled() {
        taunted.clear()
        trackedAttacks.clear()
        lastVictimKey = ""
        super.onDisabled()
    }

    private fun taunt(rawVictim: String) {
        val victim = stripFormatting(rawVictim).trim().substringBefore(' ')
        if (victim.isEmpty()) return

        val key = victim.lowercase()
        if (oncePerPlayer && key in taunted) return

        val now = System.currentTimeMillis()
        if (now - lastTauntAt < cooldown) return
        // 同一次击杀可能同时命中聊天栏和本地检测，同目标 3 秒内只发一次
        if (key == lastVictimKey && now - lastVictimAt < SAME_VICTIM_WINDOW_MS) return

        val template = messages.randomOrNull() ?: return
        val text = template.replace("@player", victim)
        lastTauntAt = now
        lastVictimKey = key
        lastVictimAt = now
        if (oncePerPlayer) {
            taunted += key
        }
        if (debug) {
            logger.info("[KillTaunt] send taunt to {}: {}", victim, text)
        }
        network.sendChat(text)
    }

    /**
     * {killer} / {victim} 占位符替换成命名捕获组；其余部分按字面量转义。
     * 模式中的空格匹配任意数量空白（含 0），兼容「A被B击杀」这种无空格死亡消息。
     */
    private fun compilePattern(pattern: String): Regex? = runCatching {
        val normalized = normalizeSpaces(pattern)
        val out = StringBuilder()
        var cursor = 0
        for (match in placeholder.findAll(normalized)) {
            out.append(escapePatternLiteral(normalized.substring(cursor, match.range.first)))
            when (match.groupValues[1]) {
                "killer" -> out.append("(?<killer>.+)")
                "victim" -> out.append("(?<victim>.+)")
            }
            cursor = match.range.last + 1
        }
        out.append(escapePatternLiteral(normalized.substring(cursor)))
        Regex(out.toString())
    }.getOrNull()

    /**
     * 常规语义：{killer} 是自己 → 另一个捕获组就是被击杀者。
     * 兼容「{killer} 被 {victim}击杀」这种占位符写反的中文句式（此时第二个捕获组是自己）。
     */
    private fun resolveVictim(pattern: String, match: MatchResult, self: String): String? {
        val killerGroup = match.groups["killer"]?.value?.let(::cleanCapture) ?: return null
        val victimGroup = match.groups["victim"]?.value?.let(::cleanCapture) ?: return null
        val killerName = pickName(killerGroup, fromEnd = true)
        val victimName = pickName(victimGroup, fromEnd = false)
        // 「A 被 B 击杀」句式里第一个捕获组 A 是死者、第二个捕获组 B 才是击杀者，
        // 与 {killer}/{victim} 占位符命名相反：只有第二个捕获组是自己时才嘲讽第一个。
        if (pattern.contains("被")) {
            return if (victimName.isNotEmpty() && victimName.equals(self, ignoreCase = true)) {
                killerName.ifEmpty { null }
            } else {
                null
            }
        }
        return if (killerName.isNotEmpty() && killerName.equals(self, ignoreCase = true)) {
            victimName.ifEmpty { null }
        } else {
            null
        }
    }

    private fun normalizeSpaces(text: String): String = text.replace(Regex("\\s+"), " ").trim()

    /** 攻击命中后多久内的死亡算自己的击杀 */
    private const val LOCAL_KILL_WINDOW_MS = 1500L

    /** 同一目标去重窗口，避免聊天检测与本地检测重复嘲讽 */
    private const val SAME_VICTIM_WINDOW_MS = 3000L

    private fun stripFormatting(text: String): String =
        text.replace(Regex("§[0-9a-fk-or]", RegexOption.IGNORE_CASE), "")

    private fun escapePatternLiteral(text: String): String = buildString {
        text.forEach { c ->
            when {
                c == ' ' -> append("\\s*")
                c in "\\^$.|?*+()[]{}" -> {
                    append('\\')
                    append(c)
                }
                else -> append(c)
            }
        }
    }

    /** 去掉颜色代码、方括号前缀、尾部英文/中文武器子句和句末标点 */
    private fun cleanCapture(raw: String): String =
        stripFormatting(raw)
            .replace(Regex("\\[[^\\]]*]"), " ")
            .replace(Regex("\\s+(using|with|使用)\\s*.*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trimEnd('。', '.', '!', '！', ',', '，', ';', '；', ':', '：')

    private fun pickName(cleaned: String, fromEnd: Boolean): String {
        val tokens = cleaned.split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return ""
        return (if (fromEnd) tokens.last() else tokens.first())
            .trimEnd('。', '.', '!', '！', ',', '，')
    }

}
