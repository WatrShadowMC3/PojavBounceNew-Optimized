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
 * 选项页等处的开关按钮（CycleButton）同样套用 LiquidBounce 主题底图。
 * 仍然只替换 extractDefaultSprite 调用（有自定义 sprite 的分支不受影响）。
 */
@Mixin(targets = "net.minecraft.client.gui.components.CycleButton")
public abstract class MixinCycleButtonTheme {

    @Redirect(
            method = "extractContents",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/components/CycleButton;extractDefaultSprite(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"
            )
    )
    private void liquidbounce$themeCycleButtonSprite(AbstractButton button, GuiGraphicsExtractor context) {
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
