package dev.realistictnt

import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastPerfProfiler
import dev.realistictnt.core.GlobalBlastBudget
import net.fabricmc.api.ModInitializer
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerWorldEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.server.level.FullChunkStatus
import org.slf4j.LoggerFactory

object RealisticTnt : ModInitializer {
	const val MOD_ID = "realistic_tnt"
	val LOGGER = LoggerFactory.getLogger(MOD_ID)

	override fun onInitialize() {
		BlastConfig.load(FabricLoader.getInstance().configDir) { msg ->
			LOGGER.warn("[realistic_tnt] {}", msg)
		}
		ModAttachments.init()
		ModContent.init()
		ModSoundEvents.init()
		RadiationEffects.init()
		ModNetworking.init()
		FalloutNetworking.init()
		LodMap.init()
		FuseController.initTicketType()

		CommandRegistrationCallback.EVENT.register { dispatcher, _, _ ->
			TntCommand.register(dispatcher)
		}
		ServerEntityEvents.ENTITY_LOAD.register { entity, level ->
			FuseController.onEntityLoad(entity, level)
		}
		ServerChunkEvents.CHUNK_UNLOAD.register { level, chunk ->
			BlastEngine.onChunkUnload(level, chunk)
			TsunamiEngine.onChunkUnload(level, chunk)
		}
		ServerChunkEvents.CHUNK_LEVEL_TYPE_CHANGE.register { level, chunk, _, newStatus ->
			if (newStatus.isOrAfter(FullChunkStatus.FULL)) {
				DeferredBlastEngine.onChunkLoad(level, chunk)
			}
		}
		ServerLivingEntityEvents.ALLOW_DAMAGE.register { entity, source, _ ->
			BlastEngine.allowDamage(entity, source)
		}
		ServerTickEvents.END_WORLD_TICK.register { level ->
			if (level === level.server.overworld()) TargetPreload.onServerTick(level.server)
			BlastPerfProfiler.beginLevelTick()
			val tickStartNs = System.nanoTime()
			try {
				// When the server is already behind, the crater takes a smaller slice so the game keeps 20 TPS.
				// Combine the 100-tick average with the faster EMA so spikes trim the budget within ~3 ticks.
				val serverMs = maxOf(
					level.server.averageTickTimeNanos / 1_000_000.0,
					level.server.currentSmoothedTickTime.toDouble(),
				)
				val budgetNs = (GlobalBlastBudget.deadlineNs(tickStartNs, BlastConfig.get()) - tickStartNs) *
					GlobalBlastBudget.loadScale(serverMs)
				val deadlineNs = tickStartNs + budgetNs.toLong()
				BlastPerfProfiler.measure(BlastPerfProfiler.Stage.FUSES) {
					FuseController.onLevelTick(level)
				}
				BlastPerfProfiler.measure(BlastPerfProfiler.Stage.HOLDS) {
					StrikeChunkHolds.onLevelTick(level)
				}
				BlastEngine.onLevelTick(level, deadlineNs)
				if (StructuralCollapse.hasWork(level) && System.nanoTime() < deadlineNs) {
					BlastPerfProfiler.measure(BlastPerfProfiler.Stage.FALLING) {
						StructuralCollapse.tick(level, deadlineNs)
					}
				}
				BlastPerfProfiler.measure(BlastPerfProfiler.Stage.CINEMATIC) {
					CinematicSessions.onLevelTick(level)
				}
				BlastPerfProfiler.measure(BlastPerfProfiler.Stage.WINTER) { NuclearWinter.onLevelTick(level) }
				if (TsunamiEngine.hasPendingWork(level) && System.nanoTime() < deadlineNs) {
					BlastPerfProfiler.measure(BlastPerfProfiler.Stage.TSUNAMI) {
						TsunamiEngine.onLevelTick(level, deadlineNs)
					}
				}
				if (System.nanoTime() < deadlineNs) {
					BlastPerfProfiler.measure(BlastPerfProfiler.Stage.RELIGHT) {
						ChunkRelightQueue.tick(level, deadlineNs)
					}
				}
				// Fallout runs every tick regardless of the blast budget: it is cheap and the plume must keep moving.
				BlastPerfProfiler.measure(BlastPerfProfiler.Stage.FALLOUT) { FalloutEngine.onLevelTick(level) }
				BlastPerfProfiler.measure(BlastPerfProfiler.Stage.FIRE_ENGINE) { FireEngine.onLevelTick(level) }
				if (System.nanoTime() < deadlineNs) {
					BlastPerfProfiler.measure(BlastPerfProfiler.Stage.DEFERRED) {
						DeferredBlastEngine.onLevelTick(level, deadlineNs)
					}
				}
			} finally {
				BlastPerfProfiler.endLevelTick(WorldOps.dimensionId(level), System.nanoTime() - tickStartNs)
				if (level === level.server.overworld()) PerfWatch.onOverworldTick(level)
			}
		}
		ServerWorldEvents.UNLOAD.register { _, level ->
			CinematicSessions.onLevelUnload(level)
			StrikeChunkHolds.onLevelUnload(level)
			FuseController.onLevelUnload(level)
			BlastEngine.onLevelUnload(level)
			DeferredBlastEngine.onLevelUnload(level)
			TsunamiEngine.onLevelUnload(level)
			ChunkRelightQueue.onLevelUnload(level)
			StructuralCollapse.onLevelUnload(level)
		}
		ServerLifecycleEvents.SERVER_STOPPING.register { server ->
			StrikeRules.clear()
			CinematicSessions.onServerStopping()
			LodMap.onServerStopping()
			StrikeChunkHolds.onServerStopping()
			FuseController.onServerStopping()
			BlastEngine.onServerStopping()
			DeferredBlastEngine.onServerStopping()
			TsunamiEngine.onServerStopping(server)
			ChunkRelightQueue.onServerStopping()
			StructuralCollapse.clearAll()
			NuclearWinter.onServerStopping()
			FireEngine.onServerStopping()
		}
		ServerPlayConnectionEvents.JOIN.register { handler, _, _ ->
			NuclearWinter.sendTo(handler.player)
		}
		// The winter is only synced to players in its dimension: resend on arrival, or a winter that cleared
		// while the player was in the Nether keeps its dark sky until they relog.
		ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register { player, _, _ ->
			NuclearWinter.sendTo(player)
		}
		ServerPlayConnectionEvents.DISCONNECT.register { handler, _ ->
			CinematicSessions.onDisconnect(handler.player)
			TargetPreload.release(handler.player.uuid)
			FuseController.onPlayerDisconnect(handler.player)
		}
		LOGGER.info("Realistic TNT initialized")
	}
}
