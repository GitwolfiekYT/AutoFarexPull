package com.autofarexpull.mixin;

import net.minecraft.client.gui.screen.SplashTextRenderer;
import net.minecraft.client.resource.SplashTextResourceSupplier;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.ThreadLocalRandom;

@Mixin(SplashTextResourceSupplier.class)
public abstract class SplashTextResourceSupplierMixin {
    @Inject(method = "get", at = @At("RETURN"), cancellable = true)
    private void autofarexpull$rareFarexSplash(CallbackInfoReturnable<SplashTextRenderer> cir) {
        // A 1% chance whenever Minecraft selects the main-menu splash text.
        if (ThreadLocalRandom.current().nextInt(100) == 0) {
            cir.setReturnValue(new SplashTextRenderer(Text.literal("Farex pull my pearl!")));
        }
    }
}
