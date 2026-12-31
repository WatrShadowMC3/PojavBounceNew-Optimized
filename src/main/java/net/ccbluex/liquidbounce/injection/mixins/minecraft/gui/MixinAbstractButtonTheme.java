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
 * 把所有原版按钮的底图换成 LiquidBounce 官方主题样式
 * （黑色半透明圆角 → 悬停强调色 #4677ff），只替换底图，
 * 按钮文字/图标仍由原版 extractContents 绘制。
 */
@Mixin(AbstractButton.class)
public abstract class MixinAbstractButtonTheme {

    @Redirect(
            method = "extractWidgetRenderState",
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
