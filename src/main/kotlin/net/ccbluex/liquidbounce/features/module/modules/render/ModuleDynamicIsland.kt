/*
 * ModuleDynamicIsland —— 原生灵动岛 HUD（无 Web / 无 Skia）
 *
 * 屏幕顶部居中的半透明胶囊：
 *   - 常态：● 玩家名 │ 客户端名 │ 服务器地址 │ 帧率 │ 延迟
 *   - 模块开/关时胶囊展开并把上方信息整行替换成「● 模块名 已开启/已关闭」，
 *     随后自动收回；同一模块短时间内反复开关会立即更新状态并重新计时
 *
 * 所有尺寸以“未缩放”坐标计算，最终用 pose 统一做平移 + 缩放，
 * 位置/缩放都可在模块设置里调；内容比屏幕宽时会自动整体缩小。
 */
package net.ccbluex.liquidbounce.features.module.modules.render

import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.event.events.ModuleToggleEvent
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.render.music.AndroidAudioPlayer
import net.ccbluex.liquidbounce.features.module.modules.world.scaffold.ModuleScaffold
import net.ccbluex.liquidbounce.render.drawRoundedRect
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.render.hudlayout.HudBounds
import net.ccbluex.liquidbounce.render.hudlayout.HudElement
import net.ccbluex.liquidbounce.render.hudlayout.HudLayoutCache
import net.ccbluex.liquidbounce.render.hudlayout.HudLayoutScreen
import net.ccbluex.liquidbounce.render.hudlayout.HudLayoutStore
import net.ccbluex.liquidbounce.render.hudlayout.HudPlacement
import net.ccbluex.liquidbounce.render.withPush
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.multiplayer.PlayerInfo
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

object ModuleDynamicIsland : ClientModule(
    "DynamicIsland",
    ModuleCategories.RENDER,
    state = true,
    aliases = listOf("DynamicIslandHUD", "Island"),
) {

    // ============================== 设置 ==============================

    private val offsetX by float("Offset X", 0f, -400f..400f)
    private val offsetY by float("Offset Y", 10f, -40f..300f)
    private val uiScale by float("Scale", 1f, 0.6f..2f)
    private val animSpeed by float("Animation Speed", 12f, 4f..30f)
    private val notifyDurationMs by int("Notify Duration", 1800, 500..10000, "ms")
    // 音乐播放器开启且有曲目信息时，信息行整体替换成「♪ 歌曲名 │ 进度」
    private val showMusic by boolean("Show Music", true)
    // Tab 玩家列表融合：按住 Tab 时胶囊展开为玩家名单（原版列表隐藏）
    private val tabListExpandValue by boolean("Tab List Expand", true)

    @JvmField
    internal var tabListExpandOverride: Boolean? = null

    val tabListExpand: Boolean
        get() = tabListExpandOverride ?: tabListExpandValue
    private val tabListColumns by int("Tab List Columns", 2, 1..4)
    private val tabListMaxRows by int("Tab List Max Rows", 10, 4..20)

    private val showPlayerName by boolean("Show Player Name", true)
    private val showClientName by boolean("Show Client Name", true)
    private val showServer by boolean("Show Server", true)
    private val showFps by boolean("Show FPS", true)
    private val showPing by boolean("Show Ping", true)
    private val showBlocks by boolean("Show Blocks", true)
    private val showBps by boolean("Show BPS", true)
    private val clientName by text("Client Name", LiquidBounce.CLIENT_NAME)
    private val showNotifications by boolean("Show Notifications", true)
    private val showDisableNotice by boolean("Notify On Disable", true)

    // 默认是“半透明玻璃”观感：背景约 47% 不透明，后面的画面能透出来
    private val backgroundColor by color("Background", Color4b(28, 30, 38, 120))
    private val textPrimary by color("Text Primary", Color4b(255, 255, 255, 245))
    private val textSecondary by color("Text Secondary", Color4b(210, 214, 222, 235))
    private val separatorColor by color("Separator", Color4b(255, 255, 255, 70))
    private val accentColor by color("Accent", Color4b(86, 180, 233, 255))
    private val enabledColor by color("Enabled Color", Color4b(34, 197, 94, 255))
    private val disabledColor by color("Disabled Color", Color4b(255, 85, 85, 255))
    private val fpsGood by color("FPS Good", Color4b(90, 220, 130, 255))
    private val fpsWarn by color("FPS Warn", Color4b(230, 190, 80, 255))
    private val fpsBad by color("FPS Bad", Color4b(240, 90, 90, 255))
    private val pingGood by color("Ping Good", Color4b(90, 220, 130, 255))
    private val pingWarn by color("Ping Warn", Color4b(230, 190, 80, 255))
    private val pingBad by color("Ping Bad", Color4b(240, 90, 90, 255))
    private val outlineColor by color("Outline", Color4b(255, 255, 255, 36))
    private val shadowColor by color("Shadow", Color4b(0, 0, 0, 30))
    private val fpsWarnAt by int("FPS Warn Below", 60, 10..120)
    private val fpsBadAt by int("FPS Bad Below", 30, 5..120)
    private val pingWarnAt by int("Ping Warn Above", 80, 10..500)
    private val pingBadAt by int("Ping Bad Above", 150, 10..500)

    // ============================== 布局常量（未缩放） ==============================

    private const val MIN_WIDTH = 132f
    private const val PAD_X = 14f
    private const val DOT_SIZE = 6f
    private const val DOT_GAP = 8f
    private const val SEP_GAP = 10f
    private const val SEP_WIDTH = 1f
    private const val SEP_HEIGHT = 10f
    private const val NAME_STATUS_GAP = 6f

    // ============================== 通知状态 ==============================

    private data class Notice(val moduleName: String, val enabled: Boolean, val createdAtNs: Long)

    private data class Segment(val text: String, val color: Color4b, val width: Float)

    private const val MAX_PENDING = 8
    private const val MAX_NOTICE_AGE_NS = 5_000_000_000L

    /** 事件线程写入，渲染线程消费 */
    private val incoming = ConcurrentLinkedQueue<Notice>()

    /** 以下状态只在渲染线程访问 */
    private val pending = ArrayDeque<Notice>()
    private var activeNotice: Notice? = null
    private var lastNotice: Notice? = null
    private var noticeStartNs = 0L
    private var expand = 0f
    private var lastFrameNs = 0L

    private fun easeTo(current: Float, target: Float, speed: Float, dt: Float): Float {
        val delta = target - current
        if (abs(delta) < 0.0005f) return target
        val t = 1f - exp((-dt * speed).toDouble()).toFloat()
        return current + delta * t
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    // ============================== 信息采集 ==============================

    private fun currentServerText(): String {
        return try {
            val ip = mc.getCurrentServer()?.ip?.trim()
            if (ip.isNullOrEmpty()) "SinglePlayer" else ip
        } catch (_: Throwable) {
            "SinglePlayer"
        }
    }

    private fun currentFps(): Int {
        return try {
            mc.fps
        } catch (_: Throwable) {
            60
        }
    }

    /** 延迟：取玩家列表里自己的 latency（服务端下发的值） */
    private fun selfLatency(): Int? = runCatching {
        val conn = mc.connection ?: return null
        val selfName = mc.player?.gameProfile?.name
        conn.onlinePlayers
            .firstOrNull { it.profile.name == selfName }
            ?.latency
    }.getOrNull()

    private fun buildInfoSegments(font: Font, playerName: String): List<Segment> {
        val segments = ArrayList<Segment>(5)

        fun add(text: String, color: Color4b) {
            segments += Segment(text, color, font.width(text).toFloat())
        }

        // 音乐模式：正在播放（或暂停中）时优先显示歌曲，替代玩家/客户端等信息行
        if (showMusic && ModuleMusicPlayer.enabled && AndroidAudioPlayer.available &&
            (AndroidAudioPlayer.playing || AndroidAudioPlayer.positionMs > 0L)
        ) {
            val title = AndroidAudioPlayer.currentName() ?: "未在播放"
            add("♪ $title", textPrimary)
            val dur = AndroidAudioPlayer.durationMs
            val pos = AndroidAudioPlayer.positionMs
            val progress = if (dur > 0L) {
                String.format(Locale.ROOT, "%d:%02d / %d:%02d",
                    pos / 60000, (pos / 1000) % 60, dur / 60000, (dur / 1000) % 60)
            } else {
                if (AndroidAudioPlayer.playing) "正在播放" else "已暂停"
            }
            add(progress, textSecondary)
            return segments
        }

        // 开着 Scaffold 时只显示「方块剩余数 │ BPS」，把玩家/客户端/服务器/帧率/延迟全部去掉
        if (ModuleScaffold.enabled) {
            if (showBlocks) {
                add("${ModuleScaffold.blockCount} 方块", textSecondary)
            }
            if (showBps) {
                add(String.format(Locale.ROOT, "%.1f BPS", playerBps()), accentColor)
            }
            return segments
        }

        if (showPlayerName) {
            add(playerName, textPrimary)
        }
        if (showClientName) {
            add(clientName.ifBlank { LiquidBounce.CLIENT_NAME }, accentColor)
        }
        if (showServer) {
            add(currentServerText(), textSecondary)
        }
        if (showFps) {
            val fps = currentFps()
            val color = when {
                fps >= fpsWarnAt -> fpsGood
                fps >= fpsBadAt -> fpsWarn
                else -> fpsBad
            }
            add("$fps fps", color)
        }
        if (showPing) {
            val ping = selfLatency()
            if (ping != null) {
                val color = when {
                    ping < pingWarnAt -> pingGood
                    ping < pingBadAt -> pingWarn
                    else -> pingBad
                }
                add("$ping ms", color)
            } else {
                add("-- ms", textSecondary)
            }
        }
        return segments
    }

    /** 玩家水平移动速度：本 tick 位移 × 20（每秒 20 tick），单位 方块/秒 */
    private fun playerBps(): Double {
        val dx = player.x - player.xo
        val dz = player.z - player.zo
        return sqrt(dx * dx + dz * dz) * 20.0
    }

    // ============================== 事件 ==============================

    @Suppress("unused")
    private val moduleToggleHandler = handler<ModuleToggleEvent> { event ->
        if (!showNotifications) return@handler
        if (event.moduleName == name) return@handler // 灵动岛自己开关不用自己弹提示
        if (!event.enabled && !showDisableNotice) return@handler
        incoming.add(Notice(event.moduleName, event.enabled, System.nanoTime()))
        // 极端情况（完全不渲染时疯狂开关）兜底，别让队列无限涨
        while (incoming.size > 64) {
            incoming.poll()
        }
    }

    override fun onDisabled() {
        incoming.clear()
        pending.clear()
        activeNotice = null
        lastNotice = null
        expand = 0f
        lastFrameNs = 0L
        noticeStartNs = 0L
    }

    @Suppress("unused")
    private val renderHandler = handler<OverlayRenderEvent> { event ->
        if (mc.gui.screen() is HudLayoutScreen) return@handler
        val player = mc.player ?: return@handler
        val tabHeld = tabListExpand && mc.options.keyPlayerList.isDown

        val now = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 0.016f else ((now - lastFrameNs) / 1e9f).coerceIn(0.001f, 0.05f)
        lastFrameNs = now

        // ---------- 通知队列推进 ----------
        val durationNs = notifyDurationMs.toLong() * 1_000_000L
        if (!showNotifications) {
            incoming.clear()
            pending.clear()
            activeNotice = null
        } else {
            // 消费本帧到达的开关事件：同一模块的旧待显示项被最新状态覆盖；
            // 若该模块正在显示，直接原地更新（状态立刻变化 + 重新计时），不再排队等 1.8 秒
            while (true) {
                val next = incoming.poll() ?: break
                if (now - next.createdAtNs > MAX_NOTICE_AGE_NS) continue
                if (activeNotice?.moduleName == next.moduleName) {
                    activeNotice = next
                    lastNotice = next
                    noticeStartNs = now
                    pending.removeAll { it.moduleName == next.moduleName }
                } else {
                    pending.removeAll { it.moduleName == next.moduleName }
                    if (pending.size >= MAX_PENDING) {
                        pending.removeFirst()
                    }
                    pending.addLast(next)
                }
            }

            if (activeNotice != null && now - noticeStartNs >= durationNs) {
                activeNotice = null
            }
            if (activeNotice == null) {
                while (pending.isNotEmpty()) {
                    val next = pending.removeFirst()
                    if (now - next.createdAtNs > MAX_NOTICE_AGE_NS) continue
                    activeNotice = next
                    noticeStartNs = now
                    break
                }
            }
        }
        if (activeNotice != null) {
            lastNotice = activeNotice
        }
        expand = easeTo(expand, if (activeNotice != null) 1f else 0f, animSpeed, dt)
        if (activeNotice == null && expand < 0.005f) {
            expand = 0f
            lastNotice = null
        }

        val bounds = renderPanel(event.context, buildInfoSegments(mc.font, player.gameProfile.name),
            activeNotice ?: lastNotice, expand.coerceIn(0f, 1f), HudLayoutStore.current()[HudElement.ISLAND])

        if (tabHeld) {
            renderTabListPanel(event.context, bounds)
        }
    }

    /**
     * Tab 玩家列表融合面板：从胶囊底边展开的圆角玻璃名单，列名 + 延迟，
     * 数据来自 connection.onlinePlayers（与原版 Tab 同源）。
     */
    private fun renderTabListPanel(ctx: GuiGraphicsExtractor, islandBounds: HudBounds) {
        val font = mc.font
        val connection = mc.connection ?: return
        val players = connection.onlinePlayers
            .sortedWith(compareByDescending<PlayerInfo> { it.latency == 0 }.thenBy { it.profile.name })
            .let { if (it.size > 200) it.take(200) else it }
        if (players.isEmpty()) return

        val columns = tabListColumns.coerceIn(1, 4)
        val maxRows = tabListMaxRows.coerceIn(4, 20)
        val shown = players.take(columns * maxRows)
        val rows = ceil(shown.size.toDouble() / columns).toInt().coerceAtLeast(1)

        val lineH = font.lineHeight.toFloat()
        val rowH = lineH + 6f
        val padX = 12f
        val padY = 10f
        val gap = 18f
        val nameColorSelf = accentColor

        val colW = shown.chunked(rows).maxOfOrNull { chunk ->
            chunk.maxOf { font.width(it.profile.name + " " + it.latency + "ms").toFloat() }
        } ?: 120f
        val panelW = padX * 2 + colW * columns + gap * (columns - 1)
        val panelH = padY * 2 + rowH * rows - 6f

        // 面板用屏幕坐标（不随胶囊缩放），保证小字可读；跟随胶囊水平居中
        val x = islandBounds.x + (islandBounds.width - panelW) / 2f
        val y = islandBounds.y + islandBounds.height + 6f

        ctx.pose().withPush {
            translate(x, y)
            ctx.drawRoundedRect(
                0f, 0f, panelW, panelH, panelH * 0.2f,
                fillColor = backgroundColor,
                outlineColor = outlineColor,
                outlineWidth = 1f,
            )

            val selfName = mc.player?.gameProfile?.name
            shown.forEachIndexed { index, info ->
                val col = index / rows
                val row = index % rows
                val cx = padX + col * (colW + gap)
                val cy = padY + row * rowH
                val isSelf = info.profile.name == selfName
                val latency = info.latency
                val pingColor = when {
                    latency < pingWarnAt -> pingGood
                    latency < pingBadAt -> pingWarn
                    else -> pingBad
                }
                ctx.text(font, info.profile.name, cx.roundToInt(), cy.roundToInt(),
                    (if (isSelf) nameColorSelf else textPrimary).argb, true)
                val pingText = "${latency}ms"
                val pingX = cx + colW - font.width(pingText).toFloat()
                ctx.text(font, pingText, pingX.roundToInt(), cy.roundToInt(), pingColor.argb, true)
            }
        }
    }

    // 上一帧胶囊的实际位置，供外部 HUD 停靠用
    private var lastBounds: HudBounds? = null

    // 按屏幕坐标记录的胶囊底边 y，供 Tab 玩家列表 mixin 计算下移量
    @JvmField
    internal var islandBottomY: Float = 0f

    /**
     * 灵动岛启用时返回「胶囊底部中心」与「底部 y」，供其他 HUD 停靠在正下方。
     * 灵动岛未启用或尚未渲染时返回 null，调用方回退自己的位置。
     */
    internal fun dockAnchor(): Pair<Float, Float>? {
        if (!enabled) return null
        val bounds = lastBounds ?: return null
        return bounds.x + bounds.width / 2f to bounds.y + bounds.height
    }

    /**
     * 灵动岛当前是否正在以「音乐模式」显示歌曲信息。
     * 音乐卡片据此隐藏自己，避免同一信息显示两份。
     */
    internal fun musicOnIsland(): Boolean {
        if (!enabled || !showMusic) return false
        return ModuleMusicPlayer.enabled && AndroidAudioPlayer.available &&
            (AndroidAudioPlayer.playing || AndroidAudioPlayer.positionMs > 0L)
    }

    internal val defaultLayoutScale: Float
        get() = uiScale

    internal fun renderPreview(context: GuiGraphicsExtractor, placement: HudPlacement?): HudBounds {
        val font = mc.font
        val segments = mc.player?.let { buildInfoSegments(font, it.gameProfile.name) }
            ?: listOf(Segment("灵动岛预览", textPrimary, font.width("灵动岛预览").toFloat()))
        return renderPanel(context, segments, null, 0f, placement)
    }

    private fun renderPanel(
        ctx: GuiGraphicsExtractor, segments: List<Segment>, notice: Notice?, e: Float, placement: HudPlacement?,
    ): HudBounds {
        val font = mc.font
        val lineH = font.lineHeight.toFloat()

        // ---------- 内容宽度 ----------
        var segmentsW = 0f
        for (segment in segments) {
            segmentsW += segment.width
        }
        val separatorsW = if (segments.size > 1) {
            (segments.size - 1) * (SEP_GAP * 2f + SEP_WIDTH)
        } else {
            0f
        }
        val infoContentW = DOT_SIZE + (if (segments.isEmpty()) 0f else DOT_GAP + segmentsW + separatorsW)

        val statusText = if (notice?.enabled == true) "已开启" else "已关闭"
        val statusColor = if (notice?.enabled == true) enabledColor else disabledColor
        val noticeNameW = if (notice != null) font.width(notice.moduleName).toFloat() else 0f
        val statusW = if (notice != null) font.width(statusText).toFloat() else 0f
        val noticeContentW = if (notice != null) {
            DOT_SIZE + DOT_GAP + noticeNameW + NAME_STATUS_GAP + statusW
        } else {
            0f
        }

        // ---------- 尺寸与动画 ----------
        val idleH = max(30f, lineH + 12f)
        val noticeH = max(34f, lineH + 16f)
        val idleW = max(MIN_WIDTH, infoContentW + PAD_X * 2f)
        val noticeW = max(MIN_WIDTH, noticeContentW + PAD_X * 2f)

        val w = lerp(idleW, noticeW, e)
        val h = lerp(idleH, noticeH, e)
        val radius = h * 0.5f

        val defaultKey = (offsetX.toBits().toLong() shl 32) xor
            (offsetY.toBits().toLong() and 0xffffffffL)
        val bounds = HudLayoutCache.place(HudElement.ISLAND, w, h, ctx.guiWidth(), ctx.guiHeight(),
            placement, uiScale, 16, defaultKey,
            { (ctx.guiWidth() - it) * 0.5f + offsetX }, { offsetY })

        // ---------- 绘制 ----------
        ctx.pose().withPush {
            translate(bounds.x, bounds.y)
            scale(bounds.scale, bounds.scale)

            // 阴影（两层很淡的柔化；默认阴影本身也调低了不透明度）
            ctx.drawRoundedRect(
                -2.2f, 1f, w + 2.2f, h + 4f, radius + 2.2f,
                fillColor = shadowColor.fade(0.45f),
            )
            ctx.drawRoundedRect(
                -1.2f, 0.5f, w + 1.2f, h + 2.2f, radius + 1.8f,
                fillColor = shadowColor.fade(0.8f),
            )

            // 胶囊本体：半透明玻璃（不做渐变，保持通透）
            ctx.drawRoundedRect(
                0f, 0f, w, h, radius,
                fillColor = backgroundColor,
                outlineColor = outlineColor,
                outlineWidth = 1f,
            )

            val rowY = (h - lineH) * 0.5f
            val textY = rowY.roundToInt()
            val dotY = rowY + (lineH - DOT_SIZE) * 0.5f
            val sepY = rowY + (lineH - SEP_HEIGHT) * 0.5f

            // 前一半动画淡出信息行，后一半淡入通知行，避免两行文字叠在一起
            val infoAlpha = (1f - e * 2f).coerceIn(0f, 1f)
            val noticeAlpha = ((e - 0.5f) * 2f).coerceIn(0f, 1f)

            // 常态：● 玩家名 │ 客户端名 │ 服务器地址 │ 帧率 │ 延迟
            if (infoAlpha > 0.01f) {
                var cx = (w - infoContentW) * 0.5f
                ctx.drawRoundedRect(
                    cx, dotY, cx + DOT_SIZE, dotY + DOT_SIZE, DOT_SIZE * 0.5f,
                    fillColor = accentColor.fade(infoAlpha),
                )
                cx += DOT_SIZE + (if (segments.isEmpty()) 0f else DOT_GAP)

                segments.forEachIndexed { index, segment ->
                    if (index > 0) {
                        cx += SEP_GAP
                        ctx.drawRoundedRect(
                            cx, sepY, cx + SEP_WIDTH, sepY + SEP_HEIGHT, SEP_WIDTH * 0.5f,
                            fillColor = separatorColor.fade(infoAlpha),
                        )
                        cx += SEP_WIDTH + SEP_GAP
                    }
                    ctx.text(
                        font, segment.text, cx.roundToInt(), textY,
                        segment.color.fade(infoAlpha).argb, true,
                    )
                    cx += segment.width
                }
            }

            // 通知：把整行信息顶掉，换成「● 模块名 已开启/已关闭」
            if (notice != null && noticeAlpha > 0.01f) {
                var cx = (w - noticeContentW) * 0.5f
                ctx.drawRoundedRect(
                    cx, dotY, cx + DOT_SIZE, dotY + DOT_SIZE, DOT_SIZE * 0.5f,
                    fillColor = statusColor.fade(noticeAlpha),
                )
                cx += DOT_SIZE + DOT_GAP

                ctx.text(
                    font, notice.moduleName, cx.roundToInt(), textY,
                    textPrimary.fade(noticeAlpha).argb, true,
                )
                cx += noticeNameW + NAME_STATUS_GAP
                ctx.text(
                    font, statusText, cx.roundToInt(), textY,
                    statusColor.fade(noticeAlpha).argb, true,
                )
            }
        }
        lastBounds = bounds
        islandBottomY = bounds.y + bounds.height
        return bounds
    }
}
