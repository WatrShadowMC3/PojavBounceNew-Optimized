package net.ccbluex.liquidbounce.features.module.modules.movement.telly.host;

import java.awt.Color;

/** 纯视觉替身：移植版不绘制激活提示，只保证脚本能编译运行。 */
public final class TextRenderer {
    private TextRenderer() { }

    public static TextRenderer create(int capacity) { return new TextRenderer(); }

    public float getWidth(String text, float scale) { return text.length() * 6.0f * scale; }

    public void addText(String text, float x, float y, float scale, Color color) { }

    public void drawAndClear() { }
}
