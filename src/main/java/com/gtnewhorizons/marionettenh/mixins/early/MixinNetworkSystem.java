package com.gtnewhorizons.marionettenh.mixins.early;

import net.minecraft.network.NetworkManager;
import net.minecraft.network.NetworkSystem;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

/**
 * Fixes a 1.7.10 race that leaves a singleplayer world loading forever on the main menu, now and then. A new
 * connection goes into networkManagers from initChannel on a Netty thread, but its channel is only set a moment
 * later, in channelActive. A networkTick on the server thread in between sees no open channel and drops the
 * connection for good. Its handler's onDisconnect does nothing, so nothing is logged, and the client's end stays
 * open and waits for a login that never comes. 1.8 fixed it by passing over a connection with no channel yet until
 * the next tick, and so does this.
 */
@Mixin(NetworkSystem.class)
public abstract class MixinNetworkSystem {

    /** Not open yet isn't closed, so it stays in the list. */
    @WrapOperation(
        method = "networkTick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/network/NetworkManager;isChannelOpen()Z"))
    private boolean marionette$keepUntilActive(NetworkManager manager, Operation<Boolean> original) {
        return manager.channel() == null || original.call(manager);
    }

    /** And it waits for its channel before it reads anything, since that needs the channel. */
    @WrapOperation(
        method = "networkTick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/network/NetworkManager;processReceivedPackets()V"))
    private void marionette$readOnceActive(NetworkManager manager, Operation<Void> original) {
        if (manager.channel() != null) original.call(manager);
    }
}
