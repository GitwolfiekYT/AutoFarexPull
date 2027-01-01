package com.autofarexpull.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftClient.class)
public abstract class MinecraftClientMixin {
    @Unique
    private boolean autofarexpull$windowUnfocused;

    @Inject(method = "onWindowFocusChanged", at = @At("HEAD"))
    private void autofarexpull$trackWindowFocus(boolean focused, CallbackInfo ci) {
        this.autofarexpull$windowUnfocused = !focused;
    }

    @Inject(method = "setScreen", at = @At("HEAD"), cancellable = true)
    private void autofarexpull$preventScreensOnFocusLoss(Screen screen, CallbackInfo ci) {
        if (this.autofarexpull$windowUnfocused
                && (screen instanceof GameMenuScreen || screen instanceof ChatScreen)) {
            ci.cancel();
        }
    }
}
