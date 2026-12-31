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
 * 把原版普通按钮（Button.Plain）的底图换成 LiquidBounce 官方主题样式
 * （黑色半透明圆角 → 悬停强调色 #4677ff）。
 *
 * 注意：extractDefaultSprite 在子类中调用时，常量池里的方法引用 owner 是
 * 子类自己（这里就是 Button$Plain），不是 AbstractButton，所以 target
 * 必须写成 Button$Plain。
 */
@Mixin(targets = "net.minecraft.client.gui.components.Button$Plain")
public abstract class MixinAbstractButtonTheme {

    @Redirect(
            method = "extractContents",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/components/Button$Plain;extractDefaultSprite(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"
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
