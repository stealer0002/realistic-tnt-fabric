package dev.realistictnt.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.realistictnt.BlastEngine;
import dev.realistictnt.FuseController;
import dev.realistictnt.core.BlastPerfProfiler;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.phys.Vec3;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityMotionPacket;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Map;

@Mixin(ServerExplosion.class)
public abstract class ServerExplosionMixin {
	@Shadow
	@Final
	private ServerLevel level;

	@Shadow
	@Final
	private Vec3 center;

	@Shadow
	@Final
	private Entity source;

	@Shadow
	@Final
	private float radius;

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
	private long realisticTnt$hurtStartNs = 0L;

	@Inject(method = "explode()I", at = @At("HEAD"))
	private void realisticTnt$onExplodeHead(CallbackInfoReturnable<Integer> cir) {
		this.realisticTnt$inExplode = true;
		this.realisticTnt$explodeStartNs = BlastPerfProfiler.beginAuto();
		float yieldTnt = BlastEngine.INSTANCE.onExplosionStart(this.level, this.source, this.center, this.radius);
		this.realisticTnt$pendingYield = yieldTnt;
		this.realisticTnt$pendingBig = BlastEngine.INSTANCE.isBigYield(yieldTnt);
		this.realisticTnt$pendingDeferVanilla = BlastEngine.INSTANCE.shouldDeferVanillaHit(this.source, yieldTnt);
	}

	@Inject(method = "explode()I", at = @At("RETURN"))
	private void realisticTnt$onExplodeReturn(CallbackInfoReturnable<Integer> cir) {
		this.realisticTnt$inExplode = false;
		BlastPerfProfiler.endAuto(BlastPerfProfiler.Stage.DETONATE, this.realisticTnt$explodeStartNs);
	}

	@WrapOperation(
		method = "explode()I",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/world/level/ServerExplosion;calculateExplodedPositions()Ljava/util/List;"
		)
	)
	private List<BlockPos> realisticTnt$onExplosionDetonate(ServerExplosion self, Operation<List<BlockPos>> original) {
		List<BlockPos> positions = this.realisticTnt$pendingBig
			? java.util.Collections.emptyList()
			: original.call(self);
		BlastEngine.DetonateOutcome outcome = BlastEngine.INSTANCE.onExplosionDetonate(
			this.level,
			this.source,
			this.center,
			this.realisticTnt$pendingYield,
			positions
		);
		this.realisticTnt$pendingYield = outcome.getYieldTnt();
		this.realisticTnt$pendingBig = outcome.getBig();
		this.realisticTnt$pendingDeferVanilla = outcome.getDeferVanillaHit();
		return outcome.getBlocks();
	}

	/**
	 * Vanilla hurtEntities reaches 2 * radius. Big blasts cancel that tick-0 damage (they hurt through
	 * their own shockwave), so BlastEngine.allowDamage must know how far this explosion reaches,
	 * otherwise e.g. /tnt 1000 (radius 40) still hits everything from 10 to 80 blocks twice.
	 */
	@Inject(method = "hurtEntities()V", at = @At("HEAD"), cancellable = true)
	private void realisticTnt$hurtEntitiesHead(CallbackInfo ci) {
		if (this.realisticTnt$pendingDeferVanilla) {
			ci.cancel();
			return;
		}
		if (!this.realisticTnt$inExplode) {
			this.realisticTnt$hurtStartNs = BlastPerfProfiler.beginAuto();
		}
		BlastEngine.INSTANCE.getVanillaReach().set((double) (this.radius * 2.0f));
	}

	@Inject(method = "hurtEntities()V", at = @At("RETURN"))
	private void realisticTnt$hurtEntitiesReturn(CallbackInfo ci) {
		BlastEngine.INSTANCE.getVanillaReach().set(0.0);
		if (!this.realisticTnt$inExplode) {
			BlastPerfProfiler.endAuto(BlastPerfProfiler.Stage.DETONATE, this.realisticTnt$hurtStartNs);
		}
	}

	/**
	 * TNT chain-lit by this explosion (TntBlock/ValuedTntBlock.wasExploded) keeps vanilla's short random
	 * fuse and is not followed as a burning mass (Rust: tnt_primed is not raised for TNT set off by a blast).
	 */
	@WrapOperation(
		method = "explode()I",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/world/level/ServerExplosion;interactWithBlocks(Ljava/util/List;)V"
		)
	)
	private void realisticTnt$noFollowChainLit(ServerExplosion self, List<BlockPos> blocks, Operation<Void> original) {
		FuseController.INSTANCE.withFixedFuseSuppress(() -> {
			original.call(self, blocks);
			return kotlin.Unit.INSTANCE;
		});
	}

	@WrapOperation(
		method = "hurtEntities()V",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/world/entity/Entity;pushFromExplosion(Lnet/minecraft/world/phys/Vec3;)V"
		)
	)
	private void realisticTnt$wrapPushFromExplosion(Entity entity, Vec3 vec, Operation<Void> original) {
		Vec3 scaled = BlastEngine.INSTANCE.scaleKnockback(
			this.level,
			this.center,
			entity,
			vec,
			this.realisticTnt$pendingYield,
			this.realisticTnt$pendingDeferVanilla
		);
		if (!scaled.equals(Vec3.ZERO)) {
			original.call(entity, scaled);
		}
	}

	/**
	 * 26.4 dropped the hitPlayers map: a player's knockback now goes straight out as a motion packet,
	 * so the same scaling is applied to the packet's impulse before it is sent.
	 */
	@WrapOperation(
		method = "hurtEntities()V",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;send(Lnet/minecraft/network/protocol/Packet;)V"
		)
	)
	private void realisticTnt$wrapPlayerKnockbackPacket(
		ServerGamePacketListenerImpl connection,
		Packet<?> packet,
		Operation<Void> original
	) {
		if (packet instanceof ClientboundAddEntityMotionPacket motion) {
			Entity hit = this.level.getEntity(motion.id());
			if (hit != null) {
				Vec3 scaled = BlastEngine.INSTANCE.scaleKnockback(
					this.level,
					this.center,
					hit,
					motion.impulse(),
					this.realisticTnt$pendingYield,
					this.realisticTnt$pendingDeferVanilla
				);
				if (scaled.equals(Vec3.ZERO)) {
					return;
				}
				original.call(connection, new ClientboundAddEntityMotionPacket(motion.id(), scaled));
				return;
			}
		}
		original.call(connection, packet);
	}
}
