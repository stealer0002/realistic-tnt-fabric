package dev.realistictnt.mixin;

import dev.realistictnt.NuclearWinter;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Under a dark nuclear winter the sun is too weak to burn zombies and skeletons, so they roam the day. */
@Mixin(Mob.class)
public abstract class MobSunMixin {
	@Inject(method = "isSunBurnTick()Z", at = @At("HEAD"), cancellable = true)
	private void realisticTnt$noSunInWinter(CallbackInfoReturnable<Boolean> cir) {
		if (NuclearWinter.hidesSun(((Mob) (Object) this).level())) {
			cir.setReturnValue(false);
		}
	}
}
