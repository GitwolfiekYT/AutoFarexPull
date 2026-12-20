package com.autofarexpull.mixin;

import com.autofarexpull.HubSessionRecorder;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientPlayerInteractionManager.class)
public abstract class ClientPlayerInteractionManagerMixin {
    @Unique private HubSessionRecorder.Capture autofarexpull$attackCapture;
    @Unique private HubSessionRecorder.Capture autofarexpull$itemUseCapture;
    @Unique private HubSessionRecorder.Capture autofarexpull$blockUseCapture;
    @Unique private HubSessionRecorder.Capture autofarexpull$entityUseCapture;
    @Unique private HubSessionRecorder.Capture autofarexpull$entityAtLocationCapture;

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

    @Inject(method = "attackBlock", at = @At("HEAD"))
    private void autofarexpull$beginBlockAttack(BlockPos pos, Direction direction,
                                                 CallbackInfoReturnable<Boolean> cir) {
        net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
        if (mc != null && mc.player != null)
            autofarexpull$attackCapture = HubSessionRecorder.beginBlockAttack(pos, direction, mc.player);
    }

    @Inject(method = "attackBlock", at = @At("RETURN"))
    private void autofarexpull$finishBlockAttack(BlockPos pos, Direction direction,
                                                  CallbackInfoReturnable<Boolean> cir) {
        HubSessionRecorder.finishCapture(autofarexpull$attackCapture, cir.getReturnValue());
        autofarexpull$attackCapture = null;
    }

    @Inject(method = "interactItem", at = @At("HEAD"))
    private void autofarexpull$beginItemUse(PlayerEntity player, Hand hand,
                                             CallbackInfoReturnable<ActionResult> cir) {
        autofarexpull$itemUseCapture = HubSessionRecorder.beginItemUse(hand, player);
    }

    @Inject(method = "interactItem", at = @At("RETURN"))
    private void autofarexpull$finishItemUse(PlayerEntity player, Hand hand,
                                              CallbackInfoReturnable<ActionResult> cir) {
        HubSessionRecorder.finishCapture(autofarexpull$itemUseCapture,
                cir.getReturnValue() != null && cir.getReturnValue().isAccepted());
        autofarexpull$itemUseCapture = null;
    }

    @Inject(method = "interactBlock", at = @At("HEAD"))
    private void autofarexpull$beginBlockUse(ClientPlayerEntity player, Hand hand, BlockHitResult hit,
                                              CallbackInfoReturnable<ActionResult> cir) {
        autofarexpull$blockUseCapture = HubSessionRecorder.beginBlockUse(hand, hit, player);
    }

    @Inject(method = "interactBlock", at = @At("RETURN"))
    private void autofarexpull$finishBlockUse(ClientPlayerEntity player, Hand hand, BlockHitResult hit,
                                               CallbackInfoReturnable<ActionResult> cir) {
        HubSessionRecorder.finishCapture(autofarexpull$blockUseCapture,
                cir.getReturnValue() != null && cir.getReturnValue().isAccepted());
        autofarexpull$blockUseCapture = null;
    }

    @Inject(method = "interactEntity", at = @At("HEAD"))
    private void autofarexpull$beginEntityUse(PlayerEntity player, Entity entity, Hand hand,
                                               CallbackInfoReturnable<ActionResult> cir) {
        autofarexpull$entityUseCapture = HubSessionRecorder.beginEntityUse(
                entity, hand, entity.getEntityPos(), player, false);
    }

    @Inject(method = "interactEntity", at = @At("RETURN"))
    private void autofarexpull$finishEntityUse(PlayerEntity player, Entity entity, Hand hand,
                                                CallbackInfoReturnable<ActionResult> cir) {
        HubSessionRecorder.finishCapture(autofarexpull$entityUseCapture,
                cir.getReturnValue() != null && cir.getReturnValue().isAccepted());
        autofarexpull$entityUseCapture = null;
    }

    @Inject(method = "interactEntityAtLocation", at = @At("HEAD"))
    private void autofarexpull$beginEntityUseAtLocation(PlayerEntity player, Entity entity,
                                                         EntityHitResult hit, Hand hand,
                                                         CallbackInfoReturnable<ActionResult> cir) {
        autofarexpull$entityAtLocationCapture = HubSessionRecorder.beginEntityUse(
                entity, hand, hit.getPos(), player, true);
    }

    @Inject(method = "interactEntityAtLocation", at = @At("RETURN"))
    private void autofarexpull$finishEntityUseAtLocation(PlayerEntity player, Entity entity,
                                                          EntityHitResult hit, Hand hand,
                                                          CallbackInfoReturnable<ActionResult> cir) {
        HubSessionRecorder.finishCapture(autofarexpull$entityAtLocationCapture,
                cir.getReturnValue() != null && cir.getReturnValue().isAccepted());
        autofarexpull$entityAtLocationCapture = null;
    }
}
