package dev.realistictnt.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.realistictnt.BlastEngine;
import dev.realistictnt.FuseController;
import dev.realistictnt.core.BlastPerfProfiler;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.function.BiConsumer;

@Mixin(Explosion.class)
public abstract class ServerExplosionMixin {
	@Shadow
	@Final
	private Level level;

	@Shadow
	@Final
	private double x;

	@Shadow
	@Final
	private double y;

	@Shadow
	@Final
	private double z;

	@Shadow
	@Final
	private Entity source;

	@Shadow
	@Final
	private float radius;

	@Shadow
	@Final
	private ObjectArrayList<BlockPos> toBlow;

	@Unique
	private Vec3 realisticTnt$center = Vec3.ZERO;

	@Unique
	private float realisticTnt$pendingYield = 1.0f;

	@Unique
	private boolean realisticTnt$pendingBig = false;

	@Unique
	private boolean realisticTnt$pendingDeferVanilla = false;

	@Unique
	private long realisticTnt$explodeStartNs = 0L;

	@Unique
	private boolean realisticTnt$inExplode = false;

	@Unique
	private boolean realisticTnt$detonateHandled = false;

	@Inject(method = "explode()V", at = @At("HEAD"))
	private void realisticTnt$onExplodeHead(CallbackInfo ci) {
		if (!(this.level instanceof ServerLevel sl)) {
			return;
		}
		this.realisticTnt$center = new Vec3(this.x, this.y, this.z);
		this.realisticTnt$inExplode = true;
		this.realisticTnt$detonateHandled = false;
		this.realisticTnt$explodeStartNs = BlastPerfProfiler.beginAuto();
		float yieldTnt = BlastEngine.INSTANCE.onExplosionStart(sl, this.source, this.realisticTnt$center, this.radius);
		boolean interacts = ((Explosion) (Object) this).interactsWithBlocks();
		this.realisticTnt$pendingYield = yieldTnt;
		this.realisticTnt$pendingBig = interacts && BlastEngine.INSTANCE.isBigYield(yieldTnt);
		this.realisticTnt$pendingDeferVanilla = interacts && BlastEngine.INSTANCE.shouldDeferVanillaHit(this.source, yieldTnt);
	}

	@Unique
	private void realisticTnt$finishExplode() {
		if (!this.realisticTnt$inExplode) {
			return;
		}
		BlastEngine.INSTANCE.getVanillaReach().set(0.0);
		this.realisticTnt$inExplode = false;
		BlastPerfProfiler.endAuto(BlastPerfProfiler.Stage.DETONATE, this.realisticTnt$explodeStartNs);
	}

	/**
	 * For big blasts (where vanilla raycast is skipped and vanilla entity hit is deferred to our shockwave),
	 * short-circuit right after GameEvent.EXPLODE so vanilla never runs its 16x16x16 raycast or tick-0 damage.
	 */
	@Inject(
		method = "explode()V",
		at = @At(
			value = "INVOKE",
			target = "Lcom/google/common/collect/Sets;newHashSet()Ljava/util/HashSet;"
		),
		cancellable = true
	)
	private void realisticTnt$fastPathBigBlast(CallbackInfo ci) {
		if (!(this.level instanceof ServerLevel sl) || !((Explosion) (Object) this).interactsWithBlocks()) {
			return;
		}
		if (!this.realisticTnt$pendingBig || !this.realisticTnt$pendingDeferVanilla) {
			return;
		}
		this.realisticTnt$detonateHandled = true;
		BlastEngine.DetonateOutcome outcome = BlastEngine.INSTANCE.onExplosionDetonate(
			sl,
			this.source,
			this.realisticTnt$center,
			this.realisticTnt$pendingYield,
			Collections.emptyList()
		);
		this.realisticTnt$pendingYield = outcome.getYieldTnt();
		this.realisticTnt$pendingBig = outcome.getBig();
		this.realisticTnt$pendingDeferVanilla = outcome.getDeferVanillaHit();
		this.toBlow.addAll(outcome.getBlocks());
		if (this.realisticTnt$pendingDeferVanilla) {
			this.realisticTnt$finishExplode();
			ci.cancel();
		}
	}

	@WrapOperation(
		method = "explode()V",
		at = @At(
			value = "INVOKE",
			target = "Lit/unimi/dsi/fastutil/objects/ObjectArrayList;addAll(Ljava/util/Collection;)Z"
		)
	)
	private boolean realisticTnt$onExplosionDetonate(
		ObjectArrayList<BlockPos> list,
		Collection<? extends BlockPos> blocks,
		Operation<Boolean> original
	) {
		if (!(this.level instanceof ServerLevel sl) || this.realisticTnt$detonateHandled || !((Explosion) (Object) this).interactsWithBlocks()) {
			return original.call(list, blocks);
		}
		this.realisticTnt$detonateHandled = true;
		BlastEngine.DetonateOutcome outcome = BlastEngine.INSTANCE.onExplosionDetonate(
			sl,
			this.source,
			this.realisticTnt$center,
			this.realisticTnt$pendingYield,
			this.realisticTnt$pendingBig ? Collections.emptyList() : new ArrayList<>(blocks)
		);
		this.realisticTnt$pendingYield = outcome.getYieldTnt();
		this.realisticTnt$pendingBig = outcome.getBig();
		this.realisticTnt$pendingDeferVanilla = outcome.getDeferVanillaHit();
		return original.call(list, outcome.getBlocks());
	}

	/**
	 * Vanilla entity hurt/knockback runs in the second half of Explosion.explode(), reaching 2 * radius.
	 * Big blasts and PrimedTnt cancel that tick-0 damage (they hurt through our shockwave); non-deferred
	 * blasts record vanillaReach so BlastEngine.allowDamage knows the exact reach.
	 */
	@Inject(
		method = "explode()V",
		at = @At(
			value = "INVOKE",
			target = "Lit/unimi/dsi/fastutil/objects/ObjectArrayList;addAll(Ljava/util/Collection;)Z",
			shift = At.Shift.AFTER
		),
		cancellable = true
	)
	private void realisticTnt$beforeHurtEntities(CallbackInfo ci) {
		if (!(this.level instanceof ServerLevel)) {
			return;
		}
		if (this.realisticTnt$pendingDeferVanilla) {
			this.realisticTnt$finishExplode();
			ci.cancel();
			return;
		}
		BlastEngine.INSTANCE.getVanillaReach().set((double) (this.radius * 2.0f));
	}

	@Inject(method = "explode()V", at = @At("RETURN"))
	private void realisticTnt$onExplodeReturn(CallbackInfo ci) {
		this.realisticTnt$finishExplode();
	}

	/**
	 * TNT chain-lit by this explosion (TntBlock/ValuedTntBlock.wasExploded via BlockState.onExplosionHit)
	 * keeps vanilla's short random fuse and is not followed as a burning mass.
	 */
	@WrapOperation(
		method = "finalizeExplosion(Z)V",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/world/level/block/state/BlockState;onExplosionHit(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/Explosion;Ljava/util/function/BiConsumer;)V"
		)
	)
	private void realisticTnt$noFollowChainLit(
		BlockState state,
		Level level,
		BlockPos pos,
		Explosion explosion,
		BiConsumer<ItemStack, BlockPos> dropConsumer,
		Operation<Void> original
	) {
		if (!(this.level instanceof ServerLevel)) {
			original.call(state, level, pos, explosion, dropConsumer);
			return;
		}
		FuseController.INSTANCE.withFixedFuseSuppress(() -> {
			original.call(state, level, pos, explosion, dropConsumer);
			return kotlin.Unit.INSTANCE;
		});
	}

	@WrapOperation(
		method = "explode()V",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/world/phys/Vec3;add(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;"
		)
	)
	private Vec3 realisticTnt$wrapPushFromExplosion(
		Vec3 currentVel,
		Vec3 delta,
		Operation<Vec3> original,
		@Local(ordinal = 0) Entity entity
	) {
		if (!(this.level instanceof ServerLevel sl)) {
			return original.call(currentVel, delta);
		}
		Vec3 scaled = BlastEngine.INSTANCE.scaleKnockback(
			sl,
			this.realisticTnt$center,
			entity,
			delta,
			this.realisticTnt$pendingYield,
			this.realisticTnt$pendingDeferVanilla
		);
		if (scaled.equals(Vec3.ZERO)) {
			return currentVel;
		}
		return original.call(currentVel, scaled);
	}

	@WrapOperation(
		method = "explode()V",
		at = @At(
			value = "INVOKE",
			target = "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"
		)
	)
	private Object realisticTnt$wrapHitPlayersPut(
		Map<Player, Vec3> map,
		Object key,
		Object value,
		Operation<Object> original
	) {
		if (this.level instanceof ServerLevel sl && key instanceof Player player && value instanceof Vec3 vec) {
			Vec3 scaled = BlastEngine.INSTANCE.scaleKnockback(
				sl,
				this.realisticTnt$center,
				player,
				vec,
				this.realisticTnt$pendingYield,
				this.realisticTnt$pendingDeferVanilla
			);
			if (scaled.equals(Vec3.ZERO)) {
				return null;
			}
			return original.call(map, player, scaled);
		}
		return original.call(map, key, value);
	}
}
