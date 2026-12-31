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
package net.ccbluex.liquidbounce.injection.mixins.minecraft.gui;

import net.ccbluex.liquidbounce.integration.title.LiquidMenuTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 把原版普通按钮与开关按钮（Button$Plain / CycleButton）的底图换成
 * LiquidBounce 官方主题样式（黑色半透明圆角 → 悬停强调色 #4677ff）。
 * 只替换 extractDefaultSprite 的调用，文字与状态指示仍由原版绘制。
 *
 * 注意：extractDefaultSprite 并不是在 AbstractButton.extractWidgetRenderState
 * 里调用的，而是在具体子类的 extractContents 中调用，所以这里直接定位到
 * Button$Plain 与 CycleButton 的 extractContents。
 */
@Mixin(targets = {
        "net.minecraft.client.gui.components.Button$Plain",
        "net.minecraft.client.gui.components.CycleButton"
})
public abstract class MixinAbstractButtonTheme {

    @Redirect(
            method = "extractContents",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/components/AbstractButton;extractDefaultSprite(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"
            )
    )
    private void liquidbounce$themeButtonSprite(AbstractButton button, GuiGraphicsExtractor context) {
        LiquidMenuTheme.INSTANCE.drawVanillaButton(
                context,
                button.getX(),
                button.getY(),
                button.getWidth(),
                button.getHeight(),
                button.active,
                button.isHovered()
        );
    }
}
