package net.ccbluex.liquidbounce.integration.title

import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.ConnectScreen
import net.minecraft.client.gui.screens.DirectJoinServerScreen
import net.minecraft.client.gui.screens.ManageServerScreen
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.multiplayer.ServerData
import net.minecraft.client.multiplayer.ServerList
import net.minecraft.client.multiplayer.ServerStatusPinger
import net.minecraft.client.multiplayer.resolver.ServerAddress
import net.minecraft.network.chat.Component
import net.minecraft.server.network.EventLoopGroupHolder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 服务器状态 ping 在单独的后台线程执行（ServerStatusPinger.pingServer 内部会同步解析 DNS，
 * 若在渲染线程调用，遇到慢域名/不可达服务器时整个界面会卡住）。
 */
private val SERVER_PING_EXECUTOR = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
    Thread(r, "LiquidBounce-ServerPing").apply { isDaemon = true }
}

/**
 * LiquidBounce 官方主题服务器列表（native 复刻 src-theme Multiplayer.svelte）。
 * 保留原版功能：搜索、仅显示在线、加入、添加、直连、编辑、删除、刷新、返回。
 */
class LiquidMultiplayerScreen(private val parent: Screen?) : Screen(Component.literal("Multiplayer")) {

    private data class Hit(val x0: Int, val y0: Int, val x1: Int, val y1: Int, val action: () -> Unit) {
        fun contains(px: Int, py: Int) = px in x0..x1 && py in y0..y1
    }

    private data class Layout(
        val pad: Int,
        val logoY: Int, val logoH: Int,
        val barX: Int, val barY: Int, val barW: Int, val barH: Int,
        val searchX: Int, val searchY: Int, val searchW: Int, val searchH: Int,
        val listX: Int, val listY: Int, val listW: Int, val listH: Int, val listBottom: Int,
        val bottomY: Int, val bottomH: Int,
    )

    private val mc get() = Minecraft.getInstance()
    private var servers = ServerList(Minecraft.getInstance())
    private var pinger = ServerStatusPinger()
    private lateinit var searchBox: EditBox
    private var selected: ServerData? = null
    private var onlineOnly = false
    private var scrollRows = 0
    private var hoveredRow = -1
    private val hits = ArrayList<Hit>()
    private val pingedIps = HashSet<String>()

    @Volatile
    private var pingGeneration = 0

    @Volatile
    private var filterDirty = true
    private var cachedFiltered: List<ServerData> = emptyList()

    private val rowH = 42
    private val rowGap = 6

    override fun isPauseScreen() = false

    /** 暗色渐变背景本身是不透明的；不执行原版全景/泥土背景，手机端能明显减少渲染开销。 */
    override fun extractBackground(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        if (!LiquidMenuState.shaderEnabled && !LiquidMenuState.basicMode) {
            super.extractBackground(ctx, mouseX, mouseY, partialTick)
        }
    }

    private fun layout(): Layout {
        val pad = 18
        val logoH = 46
        val logoY = pad
        val barX = pad
        val barW = (width - pad * 2).coerceAtLeast(100)
        val barY = pad + logoH + 12
        val barH = 32
        val searchX = barX + 30
        val searchH = 18
        val searchY = barY + (barH - searchH) / 2
        val searchW = min(220, barW / 2)
        val listX = pad
        val listY = barY + barH + 10
        val bottomH = 40
        val bottomY = height - pad - bottomH
        val listBottom = bottomY - 10
        val listH = (listBottom - listY).coerceAtLeast(30)
        val listW = width - pad * 2
        return Layout(pad, logoY, logoH, barX, barY, barW, barH, searchX, searchY, searchW, searchH,
            listX, listY, listW, listH, listBottom, bottomY, bottomH)
    }

    override fun init() {
        super.init()
        pinger.removeAll()
        servers = ServerList(mc)
        servers.load()
        val previous = selected
        selected = previous?.let { old ->
            (0 until servers.size()).map { servers.get(it) }.firstOrNull { it.ip == old.ip }
        }
        pingGeneration++
        pingedIps.clear()
        filterDirty = true
        val lay = layout()
        searchBox = EditBox(font, lay.searchX, lay.searchY, lay.searchW, lay.searchH, Component.literal("Search"))
        searchBox.setBordered(false)
        searchBox.setTextColor(-1)
        searchBox.setHint(Component.literal("Search servers..."))
        searchBox.setMaxLength(64)
        searchBox.setResponder {
            scrollRows = 0
            filterDirty = true
        }
        addRenderableWidget(searchBox)
    }

    override fun tick() {
        super.tick()
        pinger.tick()
    }

    override fun removed() {
        pingGeneration++
        pinger.removeAll()
        super.removed()
    }

    override fun onClose() {
        mc.gui.setScreen(parent ?: CustomTitleScreen())
    }

    /** 只对当前可见、尚未 ping 过的服务器发起 ping；ping 本身放到后台线程，避免 DNS 阻塞渲染。 */
    private fun enqueuePing(data: ServerData) {
        if (data.ping > 0) return
        if (!pingedIps.add(data.ip)) return
        val gen = pingGeneration
        val holder = EventLoopGroupHolder.remote(mc.options.useNativeTransport())
        SERVER_PING_EXECUTOR.execute {
            if (gen != pingGeneration) return@execute
            runCatching {
                pinger.pingServer(
                    data,
                    Runnable { filterDirty = true },
                    Runnable { filterDirty = true },
                    holder,
                )
            }
            // 屏幕已关闭/刷新后，迟到的 ping 连接在这里回收
            if (gen != pingGeneration) pinger.removeAll()
        }
    }

    private fun filteredServers(): List<ServerData> {
        if (!filterDirty) return cachedFiltered
        val query = if (::searchBox.isInitialized) searchBox.value.trim().lowercase() else ""
        val out = ArrayList<ServerData>()
        for (i in 0 until servers.size()) {
            val data = servers.get(i)
            // ping == 0 表示还没 ping 完（已排队/可见时自动 ping），只有 -1 才是连不上
            if (onlineOnly && data.ping < 0) continue
            if (query.isNotEmpty() && !data.name.lowercase().contains(query) && !data.ip.lowercase().contains(query)) continue
            out.add(data)
        }
        cachedFiltered = out
        filterDirty = false
        return out
    }

    private fun visibleRows(lay: Layout): Int =
        ((lay.listH - 16 + rowGap) / (rowH + rowGap)).coerceAtLeast(1)

    private fun join(data: ServerData) {
        // 进入连接流程前先停掉列表后台 ping，避免连接状态建立时还有状态查询任务在跑
        pingGeneration++
        pinger.removeAll()
        ConnectScreen.startConnecting(this, mc, ServerAddress.parseString(data.ip), data, false, null)
    }

    // ===================== 添加 / 编辑 / 直连 =====================

    private fun addServer() {
        val editing = ServerData("", "", ServerData.Type.OTHER)
        mc.gui.setScreen(
            ManageServerScreen(
                this,
                Component.translatable("manageServer.add.title"),
                { result ->
                    if (result) {
                        val hidden = servers.unhide(editing.ip)
                        if (hidden != null) {
                            hidden.copyNameIconFrom(editing)
                            servers.save()
                        } else {
                            servers.add(editing, false)
                            servers.save()
                        }
                    }
                    mc.gui.setScreen(this)
                },
                editing,
            )
        )
    }

    private fun editServer(data: ServerData) {
        val editing = ServerData("", data.ip, ServerData.Type.OTHER)
        editing.copyFrom(data)
        // ViaFabricPlus 把每服务器强制版本存在 ServerData 的附加字段里，copyFrom 不会带过去；
        // copyNameIconFrom 被 VFP 注入过，会一起同步 viafabricplus_forcedversion（没有装 VFP 时只拷名字/图标）
        editing.copyNameIconFrom(data)
        mc.gui.setScreen(
            ManageServerScreen(
                this,
                Component.translatable("manageServer.edit.title"),
                { result ->
                    if (result) {
                        // 编辑页里 VFP 的“设置版本”改的是 editing 对象，这里必须拷回 data，
                        // 否则选完版本点“完成”后版本会被丢掉
                        data.copyNameIconFrom(editing)
                        data.ip = editing.ip
                        data.setState(ServerData.State.INITIAL)
                        data.setResourcePackStatus(editing.getResourcePackStatus())
                        servers.save()
                    }
                    mc.gui.setScreen(this)
                },
                editing,
            )
        )
    }

    private fun directConnect() {
        val editing = ServerData("Minecraft Server", "", ServerData.Type.OTHER)
        mc.gui.setScreen(
            DirectJoinServerScreen(
                this,
                { result ->
                    if (result) {
                        val existing = servers.get(editing.ip)
                        if (existing == null) {
                            servers.add(editing, true)
                            servers.save()
                            join(editing)
                        } else {
                            join(existing)
                        }
                    } else {
                        mc.gui.setScreen(this)
                    }
                },
                editing,
            )
        )
    }

    private fun deleteServer(data: ServerData) {
        servers.remove(data)
        servers.save()
        if (selected === data) selected = null
        refresh()
    }

    private fun refresh() {
        pinger.removeAll()
        servers.load()
        selected = null
        scrollRows = 0
        pingGeneration++
        pingedIps.clear()
        filterDirty = true
    }

    // ===================== 渲染 =====================

    override fun extractRenderState(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        LiquidMenuTheme.drawBackdrop(ctx, width, height)
        hits.clear()
        hoveredRow = -1
        val lay = layout()
        val font = this.font

        // 顶栏：Logo + 账号卡片
        LiquidMenuTheme.drawLogo(ctx, lay.pad, lay.logoY, lay.logoH)
        drawAccountCard(ctx, lay, mouseX, mouseY)

        // OptionBar：搜索 + Online only
        LiquidMenuTheme.fillRounded(ctx, lay.barX, lay.barY, lay.barX + lay.barW, lay.barY + lay.barH, 5, LiquidMenuTheme.BASE_68)
        val iconSz = 16
        LiquidMenuTheme.drawIcon(
            ctx, LiquidMenuTheme.icon("icon-search"),
            lay.barX + 9, lay.barY + (lay.barH - iconSz) / 2, iconSz,
        )
        LiquidMenuTheme.fillRounded(
            ctx, lay.searchX - 4, lay.searchY - 2, lay.searchX + lay.searchW + 4, lay.searchY + lay.searchH + 2, 4,
            LiquidMenuTheme.BASE_36,
        )
        // 开关
        val label = "Online only"
        val labelW = font.width(label)
        val swW = 24
        val swH = 13
        val swX = lay.barX + lay.barW - 10 - swW
        val swY = lay.barY + (lay.barH - swH) / 2
        val labelX = swX - 6 - labelW
        ctx.text(font, label, labelX, lay.barY + (lay.barH - font.lineHeight) / 2, LiquidMenuTheme.TEXT, false)
        LiquidMenuTheme.fillRounded(
            ctx, swX, swY, swX + swW, swY + swH, swH / 2,
            if (onlineOnly) LiquidMenuTheme.ACCENT else 0xFF4A4A4A.toInt(),
        )
        val knobD = swH - 4
        val knobX = if (onlineOnly) swX + swW - knobD - 2 else swX + 2
        LiquidMenuTheme.fillCircle(ctx, knobX + knobD / 2, swY + swH / 2, knobD / 2, 0xFFFFFFFF.toInt())
        hits.add(Hit(labelX - 4, lay.barY, lay.barX + lay.barW, lay.barY + lay.barH) {
            onlineOnly = !onlineOnly
            scrollRows = 0
            filterDirty = true
        })

        // 列表
        LiquidMenuTheme.fillRounded(ctx, lay.listX, lay.listY, lay.listX + lay.listW, lay.listY + lay.listH, 5, LiquidMenuTheme.BASE_68)
        val filtered = filteredServers()
        val visible = visibleRows(lay)
        val maxScroll = max(0, filtered.size - visible)
        scrollRows = scrollRows.coerceIn(0, maxScroll)
        val rowX = lay.listX + 8
        val rowW = lay.listW - 16
        for (vi in 0 until min(visible, max(0, filtered.size - scrollRows))) {
            val index = scrollRows + vi
            val data = filtered[index]
            enqueuePing(data)
            val rowY = lay.listY + 8 + vi * (rowH + rowGap)
            val hovered = mouseX in rowX..(rowX + rowW) && mouseY in rowY..(rowY + rowH)
            if (hovered) hoveredRow = index
            val isSelected = selected === data
            val active = hovered || isSelected
            // 行主体点击区域先注册，后面的 Join/Edit/Remove 按钮点击会优先命中
            hits.add(Hit(rowX, rowY, rowX + rowW, rowY + rowH) { selected = data })
            LiquidMenuTheme.fillRounded(
                ctx, rowX, rowY, rowX + rowW, rowY + rowH, 5,
                if (active) LiquidMenuTheme.ACCENT else LiquidMenuTheme.BASE_36,
            )
            // 服务器图标（统一使用官方 icon-server 白图标）
            val ic = 24
            LiquidMenuTheme.drawIcon(ctx, LiquidMenuTheme.icon("icon-server"), rowX + 8, rowY + (rowH - ic) / 2, ic)
            // 名称与副标题
            val textX = rowX + 8 + ic + 10
            val btnReserve = 42 + 8 + 4 + 46 + 4 + 36 + 8 // Join + Remove + Edit + margins
            val nameMax = (rowW - (textX - rowX) - btnReserve - 8).coerceAtLeast(40)
            val name = data.name.ifBlank { data.ip }
            val shownName = if (font.width(name) > nameMax) font.plainSubstrByWidth(name, (nameMax - 8).coerceAtLeast(8)) + "…" else name
            ctx.text(font, shownName, textX, rowY + 6, LiquidMenuTheme.TEXT, false)
            val rawMotd = data.motd?.string?.replace('\n', ' ')?.trim().orEmpty()
            val rawStatus = data.status?.string?.trim().orEmpty()
            val sub = when {
                rawMotd.isNotEmpty() -> rawMotd
                rawStatus.isNotEmpty() -> rawStatus
                else -> data.ip
            }
            val shownSub = if (font.width(sub) > nameMax) font.plainSubstrByWidth(sub, (nameMax - 8).coerceAtLeast(8)) + "…" else sub
            ctx.text(font, shownSub, textX, rowY + 20, if (active) LiquidMenuTheme.TEXT else LiquidMenuTheme.TEXT_DIMMED, false)

            // 右侧按钮：Join 常显
            var bx = rowX + rowW - 8
            val bh = 22
            val by = rowY + (rowH - bh) / 2
            bx -= 42
            val joinHover = mouseX in bx..(bx + 42) && mouseY in by..(by + bh)
            LiquidMenuTheme.fillRounded(
                ctx, bx, by, bx + 42, by + bh, 4,
                if (joinHover || active) 0xFFFFFFFF.toInt() else LiquidMenuTheme.ACCENT,
            )
            val joinLabel = "Join"
            ctx.text(
                font, joinLabel,
                bx + (42 - font.width(joinLabel)) / 2, by + (bh - font.lineHeight) / 2,
                if (joinHover || active) LiquidMenuTheme.ACCENT else LiquidMenuTheme.TEXT, false,
            )
            hits.add(Hit(bx, by, bx + 42, by + bh) { selected = data; join(data) })

            if (active) {
                // Remove
                bx -= 4 + 46
                val removeHover = mouseX in bx..(bx + 46) && mouseY in by..(by + bh)
                LiquidMenuTheme.fillRounded(ctx, bx, by, bx + 46, by + bh, 4, if (removeHover) 0xFFFFFFFF.toInt() else LiquidMenuTheme.BASE_36)
                ctx.text(
                    font, "Remove",
                    bx + (46 - font.width("Remove")) / 2, by + (bh - font.lineHeight) / 2,
                    if (removeHover) LiquidMenuTheme.ACCENT else LiquidMenuTheme.TEXT, false,
                )
                hits.add(Hit(bx, by, bx + 46, by + bh) { deleteServer(data) })
                // Edit
                bx -= 4 + 36
                val editHover = mouseX in bx..(bx + 36) && mouseY in by..(by + bh)
                LiquidMenuTheme.fillRounded(ctx, bx, by, bx + 36, by + bh, 4, if (editHover) 0xFFFFFFFF.toInt() else LiquidMenuTheme.BASE_36)
                ctx.text(
                    font, "Edit",
                    bx + (36 - font.width("Edit")) / 2, by + (bh - font.lineHeight) / 2,
                    if (editHover) LiquidMenuTheme.ACCENT else LiquidMenuTheme.TEXT, false,
                )
                hits.add(Hit(bx, by, bx + 36, by + bh) { editServer(data) })
            }
            // ping 标签（所有行都显示，对齐官方 MenuListItem imageText）
            if (data.ping > 0) {
                val pingText = "${data.ping}ms"
                val pw = font.width(pingText) + 8
                if (bx - 8 - pw > textX + 80) {
                    val px = bx - 8 - pw
                    val pcolor = when {
                        data.ping <= 50 -> LiquidMenuTheme.SUCCESS
                        data.ping <= 100 -> LiquidMenuTheme.WARNING
                        else -> LiquidMenuTheme.ERROR
                    }
                    LiquidMenuTheme.fillRounded(ctx, px, by + 2, px + pw, by + bh - 2, 4, pcolor)
                    ctx.text(font, pingText, px + 4, by + (bh - font.lineHeight) / 2, LiquidMenuTheme.TEXT, false)
                }
            }
        }
        if (filtered.isEmpty()) {
            val msg = if (servers.size() == 0) "No servers, click Add to create one" else "No matching servers"
            ctx.text(font, msg, lay.listX + (lay.listW - font.width(msg)) / 2, lay.listY + lay.listH / 2 - 4, LiquidMenuTheme.TEXT_DIMMED, false)
        }

        // 底部按钮组
        drawBottomBar(ctx, lay, mouseX, mouseY)

        // EditBox 由 widget 管线绘制
        super.extractRenderState(ctx, mouseX, mouseY, partialTick)
    }

    private fun drawAccountCard(ctx: GuiGraphicsExtractor, lay: Layout, mouseX: Int, mouseY: Int) {
        val acctW = 150
        val acctH = (lay.logoH - 10).coerceAtLeast(22)
        val ax = width - lay.pad - acctW
        val ay = lay.logoY + (lay.logoH - acctH) / 2
        val hovered = mouseX in ax..(ax + acctW) && mouseY in ay..(ay + acctH)
        LiquidMenuTheme.fillRounded(ctx, ax, ay, ax + acctW, ay + acctH, 5, if (hovered) LiquidMenuTheme.ACCENT else LiquidMenuTheme.BASE_68)
        val face = (acctH - 6).coerceAtLeast(10)
        drawAccountHead(ctx, currentSkin(), ax + 4, ay + 3, face)
        val name = LiquidMenuTheme.currentAccountName()
        val maxW = acctW - face - 16
        val shown = if (font.width(name) > maxW) font.plainSubstrByWidth(name, (maxW - 8).coerceAtLeast(8)) + "…" else name
        ctx.text(font, shown, ax + face + 10, ay + (acctH - font.lineHeight) / 2, LiquidMenuTheme.TEXT, false)
        hits.add(Hit(ax, ay, ax + acctW, ay + acctH) {
            mc.gui.setScreen(AccountManagerScreen(this))
        })
    }

    private fun drawBottomBar(ctx: GuiGraphicsExtractor, lay: Layout, mouseX: Int, mouseY: Int) {
        val font = this.font
        val buttons = listOf(
            Triple("Add", "icon-plus-circle") { addServer() },
            Triple("Direct", "icon-plane") { directConnect() },
            Triple("Refresh", "icon-refresh") { refresh() },
        )
        val bh = 24
        val iconBox = bh
        val labelPad = 10
        val gap = 8
        val vPad = (lay.bottomH - bh) / 2
        val widths = buttons.map { iconBox + font.width(it.first) + labelPad * 2 }
        val contentW = widths.sum() + gap * (buttons.size - 1)
        val containerW = contentW + 16
        // 左侧 Add / Direct / Refresh
        LiquidMenuTheme.fillRounded(ctx, lay.pad, lay.bottomY, lay.pad + containerW, lay.bottomY + lay.bottomH, 5, LiquidMenuTheme.BASE_68)
        var bx = lay.pad + 8
        for ((i, b) in buttons.withIndex()) {
            val w = widths[i]
            val hovered = mouseX in bx..(bx + w) && mouseY in lay.bottomY + vPad..(lay.bottomY + vPad + bh)
            LiquidMenuTheme.fillRounded(ctx, bx, lay.bottomY + vPad, bx + w, lay.bottomY + vPad + bh, 4, if (hovered) LiquidMenuTheme.ACCENT else LiquidMenuTheme.BASE_36)
            LiquidMenuTheme.fillRounded(ctx, bx, lay.bottomY + vPad, bx + iconBox, lay.bottomY + vPad + bh, 4, if (hovered) 0xFF2F55C4.toInt() else LiquidMenuTheme.ACCENT)
            val ic = (iconBox * 0.6f).toInt()
            LiquidMenuTheme.drawIcon(ctx, LiquidMenuTheme.icon(b.second), bx + (iconBox - ic) / 2, lay.bottomY + vPad + (bh - ic) / 2, ic)
            ctx.text(font, b.first, bx + iconBox + labelPad, lay.bottomY + vPad + (bh - font.lineHeight) / 2, LiquidMenuTheme.TEXT, false)
            val action = b.third
            hits.add(Hit(bx, lay.bottomY + vPad, bx + w, lay.bottomY + vPad + bh) { action() })
            bx += w + gap
        }
        // 右侧 Back
        val backLabel = "Back"
        val backW = iconBox + font.width(backLabel) + labelPad * 2
        val backContainerW = backW + 16
        val containerX = width - lay.pad - backContainerW
        LiquidMenuTheme.fillRounded(ctx, containerX, lay.bottomY, containerX + backContainerW, lay.bottomY + lay.bottomH, 5, LiquidMenuTheme.BASE_68)
        val bbx = containerX + 8
        val backHovered = mouseX in bbx..(bbx + backW) && mouseY in lay.bottomY + vPad..(lay.bottomY + vPad + bh)
        LiquidMenuTheme.fillRounded(ctx, bbx, lay.bottomY + vPad, bbx + backW, lay.bottomY + vPad + bh, 4, if (backHovered) LiquidMenuTheme.ACCENT else LiquidMenuTheme.BASE_36)
        LiquidMenuTheme.fillRounded(ctx, bbx, lay.bottomY + vPad, bbx + iconBox, lay.bottomY + vPad + bh, 4, if (backHovered) 0xFF2F55C4.toInt() else LiquidMenuTheme.ACCENT)
        val bicon = (iconBox * 0.6f).toInt()
        LiquidMenuTheme.drawIcon(ctx, LiquidMenuTheme.icon("icon-back"), bbx + (iconBox - bicon) / 2, lay.bottomY + vPad + (bh - bicon) / 2, bicon)
        ctx.text(font, backLabel, bbx + iconBox + labelPad, lay.bottomY + vPad + (bh - font.lineHeight) / 2, LiquidMenuTheme.TEXT, false)
        hits.add(Hit(bbx, lay.bottomY + vPad, bbx + backW, lay.bottomY + vPad + bh) { onClose() })
    }

    // ===================== 交互 =====================

    override fun mouseClicked(click: MouseButtonEvent, doubled: Boolean): Boolean {
        if (click.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseClicked(click, doubled)
        val mx = click.x.roundToInt()
        val my = click.y.roundToInt()

        // 双击列表行：直接加入
        if (doubled) {
            val lay = layout()
            val filtered = filteredServers()
            val visible = visibleRows(lay)
            val rowX = lay.listX + 8
            val rowW = lay.listW - 16
            for (vi in 0 until min(visible, max(0, filtered.size - scrollRows))) {
                val index = scrollRows + vi
                val rowY = lay.listY + 8 + vi * (rowH + rowGap)
                if (mx in rowX..(rowX + rowW) && my in rowY..(rowY + rowH)) {
                    val data = filtered.getOrNull(index) ?: continue
                    selected = data
                    runCatching { searchBox.setFocused(false) }
                    join(data)
                    return true
                }
            }
        }

        for (hit in hits.asReversed()) {
            if (hit.contains(mx, my)) {
                runCatching { searchBox.setFocused(false) }
                hit.action()
                return true
            }
        }
        return super.mouseClicked(click, doubled)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        val lay = layout()
        if (mouseY in lay.listY.toDouble()..lay.listBottom.toDouble()) {
            val filtered = filteredServers()
            val maxScroll = max(0, filtered.size - visibleRows(lay))
            if (maxScroll > 0) {
                val delta = if (scrollY > 0) -1 else 1
                scrollRows = (scrollRows + delta).coerceIn(0, maxScroll)
                return true
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
    }
}
