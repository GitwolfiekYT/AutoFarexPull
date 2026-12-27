package com.autofarexpull.mixin;

import com.autofarexpull.AutoFarexPull;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientPlayerInteractionManager.class)
public abstract class ClientPlayerInteractionManagerMixin {
    @Inject(method = "interactItem", at = @At("RETURN"))
    private void autofarexpull$triggerItemSkill(PlayerEntity player, Hand hand,
                                                CallbackInfoReturnable<ActionResult> cir) {
        if (player instanceof ClientPlayerEntity clientPlayer) {
            AutoFarexPull.onAutoBotItemUsed(clientPlayer, hand, cir.getReturnValue());
        }
    }

    @Inject(method = "interactBlock", at = @At("RETURN"))
    private void autofarexpull$recordAcceptedBlockInteraction(ClientPlayerEntity player, Hand hand,
                                                               BlockHitResult hitResult,
                                                               CallbackInfoReturnable<ActionResult> cir) {
        ActionResult result = cir.getReturnValue();
        if (result != null && result.isAccepted()) {
            AutoFarexPull.recordAutoBotBlockInteraction(hitResult.getBlockPos(), hitResult.getSide(),
                    hitResult.getPos(), hand == Hand.OFF_HAND ? 1 : 0);
        }
    }
}
