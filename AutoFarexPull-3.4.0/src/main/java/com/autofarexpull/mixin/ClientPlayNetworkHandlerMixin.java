package com.autofarexpull.mixin;

import com.autofarexpull.AutoFarexPull;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.s2c.play.CommandSuggestionsS2CPacket;
import net.minecraft.network.packet.s2c.play.BlockBreakingProgressS2CPacket;
import net.minecraft.network.packet.s2c.play.BlockUpdateS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayNetworkHandler.class)
public abstract class ClientPlayNetworkHandlerMixin {
    @Inject(method = "onCommandSuggestions", at = @At("HEAD"))
    private void autofarexpull$receiveServerSuggestions(CommandSuggestionsS2CPacket packet, CallbackInfo ci) {
        AutoFarexPull.onServerHomeRecoverySuggestions(packet.id(), packet.getSuggestions());
        AutoFarexPull.onServerReconnectHubSuggestions(packet.id(), packet.getSuggestions());
        AutoFarexPull.onServerCreativeSuggestions(packet.id(), packet.getSuggestions());
    }

    @Inject(method = "onBlockBreakingProgress", at = @At("HEAD"))
    private void autofarexpull$trackBlockBreaker(BlockBreakingProgressS2CPacket packet, CallbackInfo ci) {
        AutoFarexPull.onServerBlockBreakingProgress(packet.getEntityId(), packet.getPos(), packet.getProgress());
    }

    @Inject(method = "onBlockUpdate", at = @At("HEAD"))
    private void autofarexpull$confirmBlockUpdate(BlockUpdateS2CPacket packet, CallbackInfo ci) {
        AutoFarexPull.onServerBlockUpdate(packet.getPos(), packet.getState().isAir());
    }
}
