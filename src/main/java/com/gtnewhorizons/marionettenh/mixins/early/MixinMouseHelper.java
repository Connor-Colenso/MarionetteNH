package com.gtnewhorizons.marionettenh.mixins.early;

import net.minecraft.util.MouseHelper;

import org.lwjgl.input.Mouse;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnewhorizons.marionettenh.client.input.InputLock;

@Mixin(MouseHelper.class)
public abstract class MixinMouseHelper {

    @Shadow
    public int deltaX;

    @Shadow
    public int deltaY;

    /** Every time the game takes the mouse comes through here. With the lock on the cursor stays the user's. */
    @Inject(method = "grabMouseCursor", at = @At("HEAD"), cancellable = true)
    private void marionette$keepCursorFree(CallbackInfo ci) {
        if (!InputLock.on) return;
        deltaX = 0;
        deltaY = 0;
        ci.cancel();
    }

    /** Opening any screen warps the real cursor to the middle of the window, which would yank it off another app. */
    @Redirect(
        method = "ungrabMouseCursor",
        at = @At(value = "INVOKE", target = "Lorg/lwjgl/input/Mouse;setCursorPosition(II)V", remap = false))
    private void marionette$noCursorWarp(int x, int y) {
        if (!InputLock.on) Mouse.setCursorPosition(x, y);
    }
}
