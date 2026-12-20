package com.autofarexpull.mixin;

import com.autofarexpull.HubSessionRecorder;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.ActionResult;
import net.minecraft.util.hit.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientPlayerInteractionManager.class)
public abstract class ClientPlayerInteractionManagerMixin {
    @Inject(method = "clickSlot", at = @At("HEAD"))
    private void autofarexpull$recordSlotClick(int syncId, int slotId, int button,
                                               SlotActionType actionType, PlayerEntity player,
                                               CallbackInfo ci) {
        HubSessionRecorder.recordSlotClick(syncId, slotId, button, actionType, player);
    }

    @Inject(method = "interactItem", at = @At("HEAD"))
    private void autofarexpull$recordItemUse(PlayerEntity player, Hand hand,
                                             CallbackInfoReturnable<ActionResult> cir) {
        HubSessionRecorder.recordItemUse(hand, player);
    }

    @Inject(method = "interactBlock", at = @At("HEAD"))
    private void autofarexpull$recordBlockUse(PlayerEntity player, Hand hand, BlockHitResult hit,
                                              CallbackInfoReturnable<ActionResult> cir) {
        HubSessionRecorder.recordBlockUse(hand, hit, player);
    }
}
