package net.ccbluex.liquidbounce.integration.title

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import kotlin.math.sqrt

/**
 * 官方 LiquidBounce 主题（src-theme）的配色与基础绘制工具。
 * 颜色取自官方 colors.scss：
 *   accent #4677ff, base-36/68/80/90 = 黑色 36%/68%/80%/90% 不透明度。
 */
object LiquidMenuState {
    /** 主菜单/服务器列表背景：深邃渐变 (true) 或 原版全景压暗 (false)。 */
    @Volatile
    var shaderEnabled: Boolean = true

    /** 基础模式：隐藏社交栏与账号卡，使用纯色背景。 */
    @Volatile
    var basicMode: Boolean = false
}

internal object LiquidMenuTheme {

    val ACCENT = 0xFF4677FF.toInt()
    val ACCENT_HOVER = 0xFF3A62D6.toInt()
    val TEXT = 0xFFFFFFFF.toInt()
    val TEXT_DIMMED = 0xFFD3D3D3.toInt()
    val ERROR = 0xFFFC4130.toInt()
    val SUCCESS = 0xFF4DAC68.toInt()
    val WARNING = 0xFFEFBF04.toInt()

    val BASE_36 = 0x5C000000
    val BASE_50 = 0x80000000.toInt()
    val BASE_68 = 0xAD000000.toInt()
    val BASE_80 = 0xCC000000.toInt()
    val BASE_90 = 0xE6000000.toInt()

    const val RADIUS = 5

    private val iconCache = java.util.concurrent.ConcurrentHashMap<String, Identifier>()

    fun icon(name: String): Identifier =
        iconCache.getOrPut(name) {
            Identifier.fromNamespaceAndPath("liquidbounce", "textures/gui/lbmenu/$name.png")
        }

    val LOGO: Identifier = icon("lb_logo")

    /** 自绘的液态菜单界面（不套用通用暗色背景，自己画）。 */
    fun isCustomMenuScreen(screen: Screen): Boolean =
        screen.javaClass.name.startsWith("net.ccbluex.liquidbounce.integration.title.")

    /**
     * 原版菜单页（单人/选项/服务器相关）统一换成暗色主题背景。
     * 返回 true 表示已完全接管背景（调用方可取消原版全景/泥土背景渲染，省掉手机端最贵的全景绘制）。
     */
    fun drawVanillaScreenBackground(ctx: GuiGraphicsExtractor, width: Int, height: Int, screen: Screen): Boolean {
        if (isCustomMenuScreen(screen)) return false
        ctx.fill(0, 0, width, height, 0xFF0A0D16.toInt())
        return true
    }

    /** 原版 AbstractButton 的通用主题化按钮底。 */
    fun drawVanillaButton(
        ctx: GuiGraphicsExtractor,
        x: Int, y: Int, width: Int, height: Int,
        active: Boolean,
        hovered: Boolean,
    ) {
        val color = when {
            !active -> 0x66000000
            hovered -> ACCENT
            else -> BASE_68
        }
        fillRounded(ctx, x, y, x + width, y + height, RADIUS.coerceAtMost(height / 2), color)
    }

    /** 官方主题的深色背景（渐变 + 强调色光晕）。 */
    fun drawBackdrop(ctx: GuiGraphicsExtractor, width: Int, height: Int) {
        if (LiquidMenuState.basicMode) {
            ctx.fill(0, 0, width, height, 0xFF090B10.toInt())
            return
        }
        if (!LiquidMenuState.shaderEnabled) {
            // 原版全景，压暗
            ctx.fill(0, 0, width, height, 0x99000000.toInt())
            return
        }
        // 用 12 段色带模拟渐变 + 1 条极淡强调色扫光：
        // 每帧只有十几次 ctx.fill 调用（旧实现是逐像素 540+ 次 + 两个大型圆形循环 ~1200 次）
        val top = 0xFF0B1020.toInt()
        val bottom = 0xFF04060B.toInt()
        val bands = 12
        for (i in 0 until bands) {
            val y0 = height * i / bands
            val y1 = height * (i + 1) / bands
            if (y1 <= y0) continue
            val t = (i + 0.5f) / bands
            ctx.fill(0, y0, width, y1, lerp(top, bottom, t))
        }
        val glowH = (height * 0.18f).toInt()
        if (glowH > 0) ctx.fill(0, 0, width, glowH, 0x084677FF)
    }

    fun lerp(c1: Int, c2: Int, t: Float): Int {
        val a = ((c1 ushr 24) and 0xFF).toFloat()
        val r = (c1 ushr 16) and 0xFF
        val g = (c1 ushr 8) and 0xFF
        val b = c1 and 0xFF
        val r2 = (c2 ushr 16) and 0xFF
        val g2 = (c2 ushr 8) and 0xFF
        val b2 = c2 and 0xFF
        val aa = a.toInt()
        val rr = (r + (r2 - r) * t).toInt().coerceIn(0, 255)
        val gg = (g + (g2 - g) * t).toInt().coerceIn(0, 255)
        val bb = (b + (b2 - b) * t).toInt().coerceIn(0, 255)
        return (aa shl 24) or (rr shl 16) or (gg shl 8) or bb
    }

    fun fillRounded(ctx: GuiGraphicsExtractor, x0: Int, y0: Int, x1: Int, y1: Int, r: Int, color: Int) {
        val w = x1 - x0
        val h = y1 - y0
        if (w <= 0 || h <= 0) return
        val radius = r.coerceAtMost(w / 2).coerceAtMost(h / 2).coerceAtLeast(0)
        if (radius <= 0) {
            ctx.fill(x0, y0, x1, y1, color)
            return
        }
        val r2 = radius.toDouble() * radius
        // 上下圆角用逐行梯形，中间直边一次填充：
        // 普通高度矩形（h > 2r）从 h 次 fill 降到 2r+1 次（例如 42 行 → 11 次）
        if (h <= radius * 2) {
            for (row in 0 until h) {
                val inset = when {
                    row < radius -> {
                        val dy = (radius - 1 - row).toDouble()
                        (radius - sqrt((r2 - dy * dy).coerceAtLeast(0.0))).toInt().coerceIn(0, radius)
                    }
                    row >= h - radius -> {
                        val dy = (row - (h - radius)).toDouble()
                        (radius - sqrt((r2 - dy * dy).coerceAtLeast(0.0))).toInt().coerceIn(0, radius)
                    }
                    else -> 0
                }
                ctx.fill(x0 + inset, y0 + row, x1 - inset, y0 + row + 1, color)
            }
            return
        }
        for (row in 0 until radius) {
            val dy = (radius - 1 - row).toDouble()
            val inset = (radius - sqrt((r2 - dy * dy).coerceAtLeast(0.0))).toInt().coerceIn(0, radius)
            ctx.fill(x0 + inset, y0 + row, x1 - inset, y0 + row + 1, color)
        }
        ctx.fill(x0, y0 + radius, x1, y1 - radius, color)
        for (off in 0 until radius) {
            val dy = off.toDouble()
            val inset = (radius - sqrt((r2 - dy * dy).coerceAtLeast(0.0))).toInt().coerceIn(0, radius)
            val yy = y1 - radius + off
            ctx.fill(x0 + inset, yy, x1 - inset, yy + 1, color)
        }
    }

    fun fillCircle(ctx: GuiGraphicsExtractor, cx: Int, cy: Int, r: Int, color: Int) {
        if (r <= 0) return
        fillRounded(ctx, cx - r, cy - r, cx + r, cy + r, r, color)
    }

    /** 绘制官方图标（128x128 纹理，居中缩放）。 */
    fun drawIcon(ctx: GuiGraphicsExtractor, id: Identifier, x: Int, y: Int, size: Int) {
        if (size <= 0) return
        ctx.blit(
            RenderPipelines.GUI_TEXTURED,
            id,
            x, y,
            0f, 0f,
            size, size,
            128, 128,
            128, 128,
        )
    }

    /** 官方 Logo（522x196 纹理）。 */
    fun drawLogo(ctx: GuiGraphicsExtractor, x: Int, y: Int, height: Int) {
        if (height <= 0) return
        val w = (height.toFloat() * 522f / 196f).toInt()
        ctx.blit(
            RenderPipelines.GUI_TEXTURED,
            LOGO,
            x, y,
            0f, 0f,
            w, height,
            522, 196,
            522, 196,
        )
    }

    /** 按比例放大/缩小的文字。 */
    fun drawTextScaled(
        ctx: GuiGraphicsExtractor,
        font: Font,
        text: String,
        x: Int, y: Int,
        color: Int,
        scale: Float,
    ) {
        if (scale == 1f) {
            ctx.text(font, text, x, y, color, false)
            return
        }
        val pose = ctx.pose()
        pose.pushMatrix()
        pose.translate(x.toFloat(), y.toFloat())
        pose.scale(scale, scale)
        ctx.text(font, text, 0, 0, color, false)
        pose.popMatrix()
    }

    fun drawTextScaled(
        ctx: GuiGraphicsExtractor,
        font: Font,
        text: Component,
        x: Int, y: Int,
        color: Int,
        scale: Float,
    ) {
        if (scale == 1f) {
            ctx.text(font, text, x, y, color, false)
            return
        }
        val pose = ctx.pose()
        pose.pushMatrix()
        pose.translate(x.toFloat(), y.toFloat())
        pose.scale(scale, scale)
        ctx.text(font, text, 0, 0, color, false)
        pose.popMatrix()
    }

    fun scaledTextWidth(font: Font, text: String, scale: Float): Int =
        (font.width(text) * scale).toInt()

    fun currentAccountName(): String =
        runCatching { Minecraft.getInstance().user.name }.getOrDefault("Player")
}
