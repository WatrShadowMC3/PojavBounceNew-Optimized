package net.ccbluex.liquidbounce.render.hudlayout

import kotlin.test.Test
import kotlin.test.assertEquals

class HudLayoutCacheTest {
    @Test
    fun `same inputs reuse cached bounds`() {
        var calls = 0
        val first = HudLayoutCache.place(HudElement.ISLAND, 100f, 30f, 800, 600,
            HudPlacement(0.5f, 0.5f, 1f), 1f, 16, 0L,
            { calls++; it }, { calls++; it })
        val second = HudLayoutCache.place(HudElement.ISLAND, 100f, 30f, 800, 600,
            HudPlacement(0.5f, 0.5f, 1f), 1f, 16, 0L,
            { calls++; it }, { calls++; it })
        assertEquals(first, second)
        assertEquals(2, calls)
    }

    @Test
    fun `changing size or placement recomputes bounds`() {
        val first = HudLayoutCache.place(HudElement.SCOREBOARD, 120f, 80f, 800, 600,
            HudPlacement(null, null, 1f), 1f, 3,
            defaultX = { 800f - it - 3f }, defaultY = { (600f - it) / 2f })
        val resized = HudLayoutCache.place(HudElement.SCOREBOARD, 140f, 80f, 800, 600,
            HudPlacement(null, null, 1f), 1f, 3,
            defaultX = { 800f - it - 3f }, defaultY = { (600f - it) / 2f })
        val moved = HudLayoutCache.place(HudElement.SCOREBOARD, 140f, 80f, 800, 600,
            HudPlacement(0.25f, 0.5f, 1f), 1f, 3,
            defaultX = { 800f - it - 3f }, defaultY = { (600f - it) / 2f })
        assertEquals(first.width, 120f)
        assertEquals(resized.width, 140f)
        assertEquals(moved.x, (800f - moved.width) * 0.25f)
    }
}
