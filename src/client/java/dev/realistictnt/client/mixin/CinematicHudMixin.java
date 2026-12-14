package dev.realistictnt.client.mixin;

import dev.realistictnt.client.CinematicClient;
import dev.realistictnt.client.CinematicOverlayHud;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hides all vanilla HUD elements (hearts, hunger, hotbar, crosshair, chat, subtitles, overlay
 * messages) while the cinematic strike camera is active, rendering only the cinema overlay.
 */
@Mixin(Gui.class)
public abstract class CinematicHudMixin {
	@Inject(method = "render", at = @At("HEAD"), cancellable = true)
	private void realisticTnt$onlyCinemaOverlay(
		GuiGraphics gui,
		DeltaTracker deltaTracker,
		CallbackInfo ci
	) {
		if (!CinematicClient.isActive()) return;
		CinematicOverlayHud.INSTANCE.onHudRender(gui, deltaTracker);
		ci.cancel();
	}
}
