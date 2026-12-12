package dev.realistictnt.client.mixin;

import dev.realistictnt.client.CinematicClient;
import dev.realistictnt.client.DroneClient;
import dev.realistictnt.client.CinematicOverlayHud;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hides all vanilla HUD elements (hearts, hunger, hotbar, crosshair, chat, subtitles, overlay
 * messages) while the cinematic strike camera is active, rendering only the cinema overlay.
 */
@Mixin(Hud.class)
public abstract class CinematicHudMixin {
	@Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
	private void realisticTnt$onlyCinemaOverlay(
		GuiGraphicsExtractor gui,
		DeltaTracker deltaTracker,
		CallbackInfo ci
	) {
		if (DroneClient.isActive()) {
			DroneClient.hud(gui);
			ci.cancel();
			return;
		}
		if (!CinematicClient.isActive()) return;
		CinematicOverlayHud.INSTANCE.extractRenderState(gui, deltaTracker);
		ci.cancel();
	}
}
