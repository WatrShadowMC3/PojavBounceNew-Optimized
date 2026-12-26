package net.ccbluex.liquidbounce.render.hudlayout

import com.google.gson.JsonObject
import net.ccbluex.liquidbounce.config.ConfigSystem
import net.ccbluex.liquidbounce.config.gson.fileGson
import net.ccbluex.liquidbounce.utils.client.clientLogger
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.abs

internal enum class HudElement(val id: String, val label: String) {
    ISLAND("island", "灵动岛"),
    SCOREBOARD("scoreboard", "积分板"),
}

// Position is a fraction of the available travel, not the raw screen size.
// A component attached to an edge stays attached when its content changes width.
internal data class HudPlacement(val x: Float?, val y: Float?, val scale: Float) {
    fun normalized() = HudPlacement(
        x?.takeIf { it.isFinite() }?.coerceIn(0f, 1f),
        y?.takeIf { it.isFinite() }?.coerceIn(0f, 1f),
        (scale.takeIf { it.isFinite() } ?: 1f).coerceIn(0.5f, 2f),
    )
}

internal data class HudBounds(val x: Float, val y: Float, val width: Float, val height: Float, val scale: Float) {
    fun contains(px: Double, py: Double) = px >= x && px < x + width && py >= y && py < y + height
}

internal fun snapHudAxis(position: Float, travel: Float, previous: Float?): Float? {
    if (travel <= 0f) return previous
    val p = position.coerceIn(0f, travel)
    val target = when {
        p < travel / 4f -> 0f
        p > travel * 0.75f -> 1f
        else -> 0.5f
    }
    return if (abs(p - target * travel) <= 6f) target else p / travel
}

internal fun placeHud(
    width: Float, height: Float, screenWidth: Int, screenHeight: Int,
    custom: HudPlacement?, defaultScale: Float, margin: Int = 0,
    defaultX: (Float) -> Float, defaultY: (Float) -> Float,
): HudBounds {
    val sw = screenWidth.coerceAtLeast(1).toFloat()
    val sh = screenHeight.coerceAtLeast(1).toFloat()
    val requested = custom?.scale ?: defaultScale.takeIf { it.isFinite() && it > 0f } ?: 1f
    val scale = minOf(requested, (sw - margin).coerceAtLeast(1f) / width, sh / height)
    val w = width * scale
    val h = height * scale
    val travelX = (sw - w).coerceAtLeast(0f)
    val travelY = (sh - h).coerceAtLeast(0f)
    return HudBounds(
        custom?.x?.let { it * travelX } ?: defaultX(w).takeIf { it.isFinite() }?.coerceIn(0f, travelX) ?: 0f,
        custom?.y?.let { it * travelY } ?: defaultY(h).takeIf { it.isFinite() }?.coerceIn(0f, travelY) ?: 0f,
        w, h, scale,
    )
}

/**
 * 每个 HUD 元素上一帧的布局结果。
 *
 * 布局器每帧都会渲染，而屏幕尺寸、组件尺寸、位置和缩放大多时候不变；
 * 命中缓存后不再重复做缩放/边界计算，也不会调用默认位置 lambda。
 */
internal object HudLayoutCache {
    private class Slot {
        var valid = false
        var width = 0f
        var height = 0f
        var screenWidth = 0
        var screenHeight = 0
        var custom: HudPlacement? = null
        var defaultScale = 0f
        var margin = 0
        var defaultKey = 0L
        var result: HudBounds? = null
    }

    private val slots = arrayOfNulls<Slot>(HudElement.entries.size)

    fun place(
        element: HudElement,
        width: Float,
        height: Float,
        screenWidth: Int,
        screenHeight: Int,
        custom: HudPlacement?,
        defaultScale: Float,
        margin: Int = 0,
        defaultKey: Long = 0L,
        defaultX: (Float) -> Float,
        defaultY: (Float) -> Float,
    ): HudBounds {
        val slot = slots[element.ordinal] ?: Slot().also { slots[element.ordinal] = it }
        if (slot.valid &&
            slot.width == width &&
            slot.height == height &&
            slot.screenWidth == screenWidth &&
            slot.screenHeight == screenHeight &&
            slot.custom == custom &&
            slot.defaultScale == defaultScale &&
            slot.margin == margin &&
            slot.defaultKey == defaultKey
        ) {
            return slot.result!!
        }

        val result = placeHud(width, height, screenWidth, screenHeight, custom, defaultScale, margin, defaultX, defaultY)
        slot.valid = true
        slot.width = width
        slot.height = height
        slot.screenWidth = screenWidth
        slot.screenHeight = screenHeight
        slot.custom = custom
        slot.defaultScale = defaultScale
        slot.margin = margin
        slot.defaultKey = defaultKey
        slot.result = result
        return result
    }
}

internal object HudLayoutStore {
    private val logger = clientLogger("HudLayout")
    private val file get() = ConfigSystem.rootFolder.toPath().resolve("hud-layout.json")
    private var saved: Map<HudElement, HudPlacement>? = null

    fun current(): Map<HudElement, HudPlacement> = saved ?: load().also { saved = it }

    private fun load(): Map<HudElement, HudPlacement> = runCatching {
        if (!Files.isRegularFile(file)) return emptyMap()
        val root = Files.newBufferedReader(file).use { fileGson.fromJson(it, JsonObject::class.java) }
            ?: return emptyMap()
        buildMap {
            for (element in HudElement.entries) {
                val value = root.get(element.id)?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                fun number(key: String) = value.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                    ?.asFloat
                put(element, HudPlacement(number("x"), number("y"), number("scale") ?: 1f).normalized())
            }
        }
    }.onFailure { logger.warn("Unable to load HUD layout", it) }.getOrDefault(emptyMap())

    fun save(layout: Map<HudElement, HudPlacement>): Boolean = runCatching {
        val root = JsonObject()
        for ((element, placement) in layout) {
            val value = JsonObject()
            placement.x?.let { value.addProperty("x", it) }
            placement.y?.let { value.addProperty("y", it) }
            value.addProperty("scale", placement.scale)
            root.add(element.id, value)
        }
        val target = file
        val temp = Files.createTempFile(target.parent, "hud-layout-", ".tmp")
        try {
            Files.newBufferedWriter(temp).use { fileGson.toJson(root, it) }
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
        saved = layout.toMap()
    }.onFailure { logger.warn("Unable to save HUD layout", it) }.isSuccess
}
