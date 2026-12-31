package net.ccbluex.liquidbounce.integration.title

import com.mojang.blaze3d.platform.InputConstants
import com.mojang.realmsclient.RealmsMainScreen
import net.ccbluex.liquidbounce.render.clickgui.NativeClickGuiScreen
import net.ccbluex.liquidbounce.utils.client.browseUrl
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.options.OptionsScreen
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import kotlin.math.roundToInt

/**
 * LiquidBounce 官方主题主菜单（native 复刻 src-theme Title.svelte）。
 *
 * 布局对齐官方主题：
 *  - 顶栏：LiquidBounce Logo（左）+ 账号卡片（右）
 *  - 主按钮列：Singleplayer / Multiplayer(+Realms) / LiquidBounce / Options
 *    LiquidBounce 按钮切换到 Proxy Manager / Click GUI / Back
 *  - 底部左：Exit / Basic Mode / Toggle Shader
 *  - 底部右：Forum / GitHub / Discord / Twitter / YouTube / liquidbounce.net
 *  - 按钮：黑 68% 透明底、强调色 #4677ff、左侧 90px 圆形图标、悬停强调色
 */
class CustomTitleScreen : Screen(Component.literal("LiquidBounce")) {

    private data class MainBtn(
        val title: String,
        val icon: String,
        val childTitle: String? = null,
        val onClick: (CustomTitleScreen) -> Unit,
        val onChild: ((CustomTitleScreen) -> Unit)? = null,
    )

    private data class BarBtn(
        val title: String?,
        val icon: String,
        val onClick: (CustomTitleScreen) -> Unit,
    )

    private data class Hit(val x0: Int, val y0: Int, val x1: Int, val y1: Int, val action: () -> Unit) {
        fun contains(px: Int, py: Int) = px in x0..x1 && py in y0..y1
    }

    private data class Geo(
        val z: Float,
        val padX: Int, val padY: Int,
        val logoX: Int, val logoY: Int, val logoH: Int,
        val accountX: Int, val accountY: Int, val accountW: Int, val accountH: Int,
        val mainX: Int, val mainY: Int, val btnW: Int, val btnH: Int, val gap: Int,
        val iconD: Int, val titleScale: Float,
        val bottomY: Int, val barBtnH: Int, val barTextScale: Float,
        val vPad: Int, val hPad: Int, val btnGap: Int,
    )

    private var clientMenu = false
    private val hits = ArrayList<Hit>()
    private var lastHoverAccount = false
    private var lastHoverChild = false

    override fun isPauseScreen() = false

    /** 暗色渐变背景本身是不透明的；不执行原版全景/泥土背景，手机端能明显减少渲染开销。 */
    override fun extractBackground(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        if (!LiquidMenuState.shaderEnabled && !LiquidMenuState.basicMode) {
            super.extractBackground(ctx, mouseX, mouseY, partialTick)
        }
    }
    override fun shouldCloseOnEsc() = false

    private fun toggleClientMenu() {
        clientMenu = !clientMenu
    }

    private fun mainButtons(): List<MainBtn> = if (!clientMenu) listOf(
        MainBtn("Singleplayer", "icon-singleplayer", onClick = { s ->
            Minecraft.getInstance().gui.setScreen(SelectWorldScreen(s))
        }),
        MainBtn(
            "Multiplayer", "icon-multiplayer",
            childTitle = "Realms",
            onClick = { s -> Minecraft.getInstance().gui.setScreen(LiquidMultiplayerScreen(s)) },
            onChild = { s -> Minecraft.getInstance().gui.setScreen(RealmsMainScreen(s)) },
        ),
        MainBtn("LiquidBounce", "icon-liquidbounce", onClick = { s -> s.toggleClientMenu() }),
        MainBtn("Options", "icon-options", onClick = { s ->
            Minecraft.getInstance().gui.setScreen(OptionsScreen(s, Minecraft.getInstance().options))
        }),
    ) else listOf(
        MainBtn("Proxy Manager", "icon-proxymanager", onClick = { s ->
            Minecraft.getInstance().gui.setScreen(IpSpoofScreen(s))
        }),
        MainBtn("Click GUI", "icon-clickgui", onClick = {
            Minecraft.getInstance().gui.setScreen(NativeClickGuiScreen())
        }),
        MainBtn("Back", "icon-back-large", onClick = { s -> s.toggleClientMenu() }),
    )

    private fun additionalButtons(): List<BarBtn> = listOf(
        BarBtn("Exit", "icon-exit") { Minecraft.getInstance().stop() },
        BarBtn("Basic Mode", "icon-eye") { LiquidMenuState.basicMode = !LiquidMenuState.basicMode },
        BarBtn(null, "icon-change-background") { LiquidMenuState.shaderEnabled = !LiquidMenuState.shaderEnabled },
    )

    private fun socialButtons(): List<BarBtn> = listOf(
        BarBtn(null, "icon-nodebb") { it.openUrl("https://forum.liquidbounce.net") },
        BarBtn(null, "icon-github") { it.openUrl("https://github.com/CCBlueX/LiquidBounce") },
        BarBtn(null, "icon-discord") { it.openUrl("https://liquidbounce.net/discord") },
        BarBtn(null, "icon-twitter") { it.openUrl("https://twitter.com/LiquidBounce") },
        BarBtn(null, "icon-youtube") { it.openUrl("https://www.youtube.com/@LiquidBounce") },
        BarBtn("liquidbounce.net", "icon-liquidbounce.net") { it.openUrl("https://liquidbounce.net") },
    )

    private fun openUrl(url: String) {
        runCatching { browseUrl(url) }
    }

    private fun geo(): Geo {
        val z = minOf(1f, width / 700f, height / 1000f).coerceAtLeast(0.2f)
        val padX = (50f * z).toInt()
        val padY = (50f * z).toInt()
        val logoH = (98f * z).toInt().coerceAtLeast(16)
        val headerH = (158f * z).toInt()
        val btnW = (590f * z).toInt().coerceAtMost((width - padX * 2).coerceAtLeast(80))
        val btnH = (140f * z).toInt().coerceAtLeast(24)
        val gap = (25f * z).toInt().coerceAtLeast(3)
        val iconD = (90f * z).toInt().coerceAtLeast(12)
        val accountW = (220f * z).toInt().coerceAtLeast(110).coerceAtMost((width - padX * 2 - logoH * 3).coerceAtLeast(80))
        val accountH = (44f * z).toInt().coerceAtLeast(22)
        val barBtnH = (58f * z).toInt().coerceAtLeast(18)
        val vPad = (15f * z).toInt().coerceAtLeast(3)
        val hPad = (30f * z).toInt().coerceAtLeast(6)
        val btnGap = (20f * z).toInt().coerceAtLeast(4)
        val bottomH = barBtnH + vPad * 2
        val bottomY = height - padY - bottomH
        return Geo(
            z, padX, padY,
            logoX = padX, logoY = padY, logoH = logoH,
            accountX = width - padX - accountW,
            accountY = padY + (logoH - accountH) / 2,
            accountW = accountW, accountH = accountH,
            mainX = padX, mainY = padY + headerH,
            btnW = btnW, btnH = btnH, gap = gap,
            iconD = iconD,
            titleScale = (26f * z / 9f).coerceIn(1f, 2.4f),
            bottomY = bottomY, barBtnH = barBtnH,
            barTextScale = (20f * z / 9f).coerceIn(1f, 2f),
            vPad = vPad, hPad = hPad, btnGap = btnGap,
        )
    }

    private fun barBtnWidth(font: net.minecraft.client.gui.Font, btn: BarBtn, g: Geo): Int {
        if (btn.title == null) return g.barBtnH
        return g.barBtnH + LiquidMenuTheme.scaledTextWidth(font, btn.title, g.barTextScale) + g.hPad * 2
    }

    override fun extractRenderState(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        LiquidMenuTheme.drawBackdrop(ctx, width, height)
        val g = geo()
        hits.clear()
        val font = this.font
        lastHoverAccount = false
        lastHoverChild = false

        // ===== 顶栏 =====
        if (!LiquidMenuState.basicMode) {
            LiquidMenuTheme.drawLogo(ctx, g.logoX, g.logoY, g.logoH)
            drawAccountCard(ctx, g, mouseX, mouseY)
        }

        // ===== 主按钮列 =====
        val mains = mainButtons()
        var y = g.mainY
        for ((i, btn) in mains.withIndex()) {
            val x = g.mainX
            val hovered = mouseX in x..(x + g.btnW) && mouseY in y..(y + g.btnH)
            drawMainButton(ctx, btn, x, y, g, hovered)
            val btnY = y
            hits.add(Hit(x, btnY, x + g.btnW, btnY + g.btnH) { btn.onClick(this) })
            // Realms 子按钮（仅 Multiplayer 悬停时出现）
            if (hovered && btn.childTitle != null && btn.onChild != null) {
                val s = g.z
                val childH = (58f * s).toInt().coerceAtLeast(18)
                val textScale = (16f * s / 9f).coerceIn(1f, 2f)
                val tw = LiquidMenuTheme.scaledTextWidth(font, btn.childTitle, textScale)
                val iconSz = (28f * s).toInt().coerceAtLeast(8)
                val childW = (15f * s).toInt() * 2 + iconSz + (10f * s).toInt() + tw
                val cx = x + g.btnW - (35f * s).toInt() - childW
                val cy = btnY + (g.btnH - childH) / 2
                val childHover = mouseX in cx..(cx + childW) && mouseY in cy..(cy + childH)
                lastHoverChild = childHover
                LiquidMenuTheme.fillRounded(
                    ctx, cx, cy, cx + childW, cy + childH, 5,
                    if (childHover) 0xFF5B86FF.toInt() else LiquidMenuTheme.ACCENT,
                )
                LiquidMenuTheme.drawIcon(ctx, LiquidMenuTheme.icon("icon-" + btn.childTitle.lowercase()), cx + (15f * s).toInt(), cy + (childH - iconSz) / 2, iconSz)
                LiquidMenuTheme.drawTextScaled(
                    ctx, font, btn.childTitle,
                    cx + (15f * s).toInt() + iconSz + (10f * s).toInt(),
                    cy + (childH - (font.lineHeight * textScale).toInt()) / 2,
                    LiquidMenuTheme.TEXT, textScale,
                )
                hits.add(Hit(cx, cy, cx + childW, cy + childH) { btn.onChild?.invoke(this) })
            } else if (mouseX in x..(x + g.btnW) && mouseY in y..(y + g.btnH)) {
                // 悬停 Multiplayer 时，鼠标在右侧子按钮区域也保持父按钮高亮即可
                lastHoverChild = btn.childTitle != null
            }
            y += g.btnH + g.gap
        }

        // ===== 底部按钮组 =====
        drawBar(ctx, additionalButtons(), g, mouseX, mouseY, left = true)
        if (!LiquidMenuState.basicMode) {
            drawBar(ctx, socialButtons(), g, mouseX, mouseY, left = false)
        }
    }

    private fun drawAccountCard(ctx: GuiGraphicsExtractor, g: Geo, mouseX: Int, mouseY: Int) {
        val hovered = mouseX in g.accountX..(g.accountX + g.accountW) && mouseY in g.accountY..(g.accountY + g.accountH)
        lastHoverAccount = hovered
        LiquidMenuTheme.fillRounded(
            ctx, g.accountX, g.accountY, g.accountX + g.accountW, g.accountY + g.accountH, 5,
            if (hovered) LiquidMenuTheme.ACCENT else LiquidMenuTheme.BASE_68,
        )
        val face = (g.accountH - 6).coerceAtLeast(10)
        drawAccountHead(ctx, currentSkin(), g.accountX + 4, g.accountY + 3, face)
        val name = LiquidMenuTheme.currentAccountName()
        val maxW = g.accountW - face - 16
        val shown = if (font.width(name) > maxW) font.plainSubstrByWidth(name, (maxW - 8).coerceAtLeast(8)) + "…" else name
        ctx.text(font, shown, g.accountX + face + 10, g.accountY + (g.accountH - font.lineHeight) / 2, LiquidMenuTheme.TEXT, false)
        hits.add(Hit(g.accountX, g.accountY, g.accountX + g.accountW, g.accountY + g.accountH) {
            Minecraft.getInstance().gui.setScreen(AccountManagerScreen(this))
        })
    }

    private fun drawMainButton(ctx: GuiGraphicsExtractor, btn: MainBtn, x: Int, y: Int, g: Geo, hovered: Boolean) {
        val s = g.z
        LiquidMenuTheme.fillRounded(
            ctx, x, y, x + g.btnW, y + g.btnH, 5,
            if (hovered) LiquidMenuTheme.ACCENT else LiquidMenuTheme.BASE_68,
        )
        // 左侧圆形图标（官方 90px 圆，accent 底白图标；悬停时白底 accent 图标在无 tint 情况下用深一档 accent 近似）
        val iconX = x + (35f * s).toInt()
        val iconY = y + (g.btnH - g.iconD) / 2
        // 预渲染的圆形贴图（一次 blit 代替逐行 90px 圆扫描）
        LiquidMenuTheme.drawIcon(
            ctx, LiquidMenuTheme.icon(if (hovered) "circle_hover" else "circle_accent"),
            iconX, iconY, g.iconD,
        )
        val inner = (g.iconD * 0.52f).toInt().coerceAtLeast(6)
        LiquidMenuTheme.drawIcon(ctx, LiquidMenuTheme.icon(btn.icon), iconX + (g.iconD - inner) / 2, iconY + (g.iconD - inner) / 2, inner)
        // 标题
        val tx = x + (35f * s).toInt() + g.iconD + (25f * s).toInt()
        val ty = y + (g.btnH - (font.lineHeight * g.titleScale).toInt()) / 2
        LiquidMenuTheme.drawTextScaled(ctx, font, btn.title, tx, ty, LiquidMenuTheme.TEXT, g.titleScale)
    }

    private fun drawBar(
        ctx: GuiGraphicsExtractor,
        buttons: List<BarBtn>,
        g: Geo,
        mouseX: Int,
        mouseY: Int,
        left: Boolean,
    ) {
        val widths = buttons.map { barBtnWidth(font, it, g) }
        val contentW = widths.sum() + g.btnGap * (buttons.size - 1)
        val containerW = contentW + g.hPad * 2
        val containerX = if (left) g.padX else width - g.padX - containerW
        val containerY = g.bottomY
        LiquidMenuTheme.fillRounded(
            ctx, containerX, containerY, containerX + containerW, containerY + g.barBtnH + g.vPad * 2, 5,
            LiquidMenuTheme.BASE_68,
        )
        var bx = containerX + g.hPad
        val by = containerY + g.vPad
        for ((i, btn) in buttons.withIndex()) {
            val bw = widths[i]
            val hovered = mouseX in bx..(bx + bw) && mouseY in by..(by + g.barBtnH)
            if (btn.title == null) {
                // IconButton：无背景，悬停给一层 accent 圆角
                if (hovered) {
                    LiquidMenuTheme.fillRounded(ctx, bx, by, bx + bw, by + g.barBtnH, 5, LiquidMenuTheme.ACCENT)
                }
                val iconSz = (g.barBtnH * 0.62f).toInt().coerceAtLeast(8)
                LiquidMenuTheme.drawIcon(
                    ctx, LiquidMenuTheme.icon(btn.icon),
                    bx + (bw - iconSz) / 2, by + (g.barBtnH - iconSz) / 2, iconSz,
                )
            } else {
                LiquidMenuTheme.fillRounded(
                    ctx, bx, by, bx + bw, by + g.barBtnH, 5,
                    if (hovered) LiquidMenuTheme.ACCENT else LiquidMenuTheme.BASE_36,
                )
                // 左侧 accent 图标块
                LiquidMenuTheme.fillRounded(
                    ctx, bx, by, bx + g.barBtnH, by + g.barBtnH, 5,
                    if (hovered) 0xFF2F55C4.toInt() else LiquidMenuTheme.ACCENT,
                )
                val iconSz = (g.barBtnH * 0.62f).toInt().coerceAtLeast(8)
                LiquidMenuTheme.drawIcon(
                    ctx, LiquidMenuTheme.icon(btn.icon),
                    bx + (g.barBtnH - iconSz) / 2, by + (g.barBtnH - iconSz) / 2, iconSz,
                )
                val tw = LiquidMenuTheme.scaledTextWidth(font, btn.title, g.barTextScale)
                val ty = by + (g.barBtnH - (font.lineHeight * g.barTextScale).toInt()) / 2
                LiquidMenuTheme.drawTextScaled(ctx, font, btn.title, bx + g.barBtnH + (bw - g.barBtnH - tw) / 2, ty, LiquidMenuTheme.TEXT, g.barTextScale)
            }
            hits.add(Hit(bx, by, bx + bw, by + g.barBtnH) { btn.onClick(this) })
            bx += bw + g.btnGap
        }
    }

    override fun mouseClicked(click: MouseButtonEvent, doubled: Boolean): Boolean {
        if (click.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseClicked(click, doubled)
        val mx = click.x.roundToInt()
        val my = click.y.roundToInt()
        for (hit in hits.asReversed()) {
            if (hit.contains(mx, my)) {
                hit.action()
                return true
            }
        }
        return super.mouseClicked(click, doubled)
    }
}
