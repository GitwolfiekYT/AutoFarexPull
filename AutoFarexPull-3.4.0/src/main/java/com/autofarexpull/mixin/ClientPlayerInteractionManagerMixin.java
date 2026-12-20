package com.autofarexpull.mixin;

import com.autofarexpull.HubSessionRecorder;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.hit.EntityHitResult;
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
    @Inject(method = "clickButton", at = @At("HEAD"))
    private void autofarexpull$recordButtonClick(int syncId, int buttonId, CallbackInfo ci) {
        HubSessionRecorder.recordButtonClick(syncId, buttonId);
    }

    @Inject(method = "clickSlot", at = @At("HEAD"))
    private void autofarexpull$recordSlotClick(int syncId, int slotId, int button,
                                               SlotActionType actionType, PlayerEntity player,
                                               CallbackInfo ci) {
        HubSessionRecorder.recordSlotClick(syncId, slotId, button, actionType, player);
    }

    @Inject(method = "interactEntity", at = @At("RETURN"))
    private void autofarexpull$recordEntityUse(PlayerEntity player, Entity entity, Hand hand,
                                                CallbackInfoReturnable<ActionResult> cir) {
        if (cir.getReturnValue() != null && cir.getReturnValue().isAccepted())
            HubSessionRecorder.recordEntityUse(entity, hand, entity.getEntityPos(), player, false);
    }

    @Inject(method = "interactEntityAtLocation", at = @At("RETURN"))
    private void autofarexpull$recordEntityUseAtLocation(PlayerEntity player, Entity entity,
                                                          EntityHitResult hit, Hand hand,
                                                          CallbackInfoReturnable<ActionResult> cir) {
        if (cir.getReturnValue() != null && cir.getReturnValue().isAccepted())
            HubSessionRecorder.recordEntityUse(entity, hand, hit.getPos(), player, true);
    }

    @Inject(method = "attackBlock", at = @At("RETURN"))
    private void autofarexpull$recordBlockAttack(net.minecraft.util.math.BlockPos pos,
                                                  net.minecraft.util.math.Direction direction,
                                                  CallbackInfoReturnable<Boolean> cir) {
        net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
        if (cir.getReturnValue() && mc != null && mc.player != null)
            HubSessionRecorder.recordBlockAttack(pos, direction, mc.player);
    }

    @Inject(method = "interactItem", at = @At("RETURN"))
    private void autofarexpull$recordItemUse(PlayerEntity player, Hand hand,
                                             CallbackInfoReturnable<ActionResult> cir) {
        if (cir.getReturnValue() != null && cir.getReturnValue().isAccepted())
            HubSessionRecorder.recordItemUse(hand, player);
    }

    @Inject(method = "interactBlock", at = @At("RETURN"))
    private void autofarexpull$recordBlockUse(ClientPlayerEntity player, Hand hand, BlockHitResult hit,
                                              CallbackInfoReturnable<ActionResult> cir) {
        if (cir.getReturnValue() != null && cir.getReturnValue().isAccepted())
            HubSessionRecorder.recordBlockUse(hand, hit, player);
    }
}
