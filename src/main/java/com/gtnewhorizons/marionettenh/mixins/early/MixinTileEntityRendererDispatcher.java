package com.gtnewhorizons.marionettenh.mixins.early;

import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.tileentity.TileEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnewhorizons.marionettenh.client.render.RenderTrace;

@Mixin(TileEntityRendererDispatcher.class)
public abstract class MixinTileEntityRendererDispatcher {

    /** Every TESR draw goes through here, from vanilla, Angelica's terrain renderer and shader shadow passes alike. */
    @Inject(method = "renderTileEntityAt(Lnet/minecraft/tileentity/TileEntity;DDDF)V", at = @At("HEAD"))
    private void marionette$recordDraw(TileEntity tile, double x, double y, double z, float partialTicks,
        CallbackInfo ci) {
        if (!RenderTrace.active) return;
        RenderTrace.onDraw(tile, ((TileEntityRendererDispatcher) (Object) this).getSpecialRenderer(tile), x, y, z);
    }
}
