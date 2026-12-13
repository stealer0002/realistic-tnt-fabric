package dev.realistictnt

import com.mojang.brigadier.CommandDispatcher
import net.minecraft.commands.arguments.FloatArgument
import net.minecraft.commands.arguments.DoubleArgument
import net.minecraft.commands.arguments.LongArgument
import dev.realistictnt.core.FalloutMath
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.CommandPermissionLevels
import net.minecraft.commands.Commands
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.world.level.Level
import net.minecraft.world.phys.HitResult
import kotlin.math.cbrt

object TntCommand {
	fun register(dispatcher: CommandDispatcher<CommandSourceStack>) {
		dispatcher.register(
			Commands.literal("tnt")
				.requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
				.then(
					Commands.literal("winter")
						.executes { ctx ->
							val v = NuclearWinter.overworldIntensity(ctx.source.level)
							ctx.source.sendSuccess({ Component.literal("Nuclear winter: %.0f%%".format(v * 100.0f)) }, false)
							1
						}
						.then(
							Commands.literal("clear").executes { ctx ->
								NuclearWinter.set(ctx.source.level, 0.0f)
								ctx.source.sendSuccess({ Component.literal("Nuclear winter cleared.") }, true)
								1
							}
						)
						.then(
							Commands.argument("intensity", FloatArgument.floatArg(0.0f, 1.0f)).executes { ctx ->
								val v = FloatArgument.getFloat(ctx, "intensity")
								NuclearWinter.set(ctx.source.level, v)
								ctx.source.sendSuccess({ Component.literal("Nuclear winter set to %.0f%%".format(v * 100.0f)) }, true)
								1
							}
						)
				)
				.then(
					Commands.literal("air")
						.then(
							Commands.argument("n", LongArgument.longArg(1L, BlastConstants.COMMAND_MAX_YIELD))
								.executes { ctx ->
									val n = LongArgument.getLong(ctx, "n")
									execute(ctx.source, n, airburst = true)
								}
						)
				)
				.then(
					Commands.argument("n", LongArgument.longArg(1L, BlastConstants.COMMAND_MAX_YIELD))
						.executes { ctx ->
							val n = LongArgument.getLong(ctx, "n")
							execute(ctx.source, n)
						}
				)
				.then(
					Commands.literal("fallout")
						.then(Commands.literal("status").executes { ctx -> falloutStatus(ctx.source) })
						.then(Commands.literal("clear").executes { ctx ->
							val n = FalloutEngine.clear(ctx.source.level)
							ctx.source.sendSuccess({ Component.literal("Cleared $n fallout event(s) in this dimension.") }, true)
							1
						})
						.then(Commands.literal("cure").executes { ctx ->
							val player = ctx.source.player ?: return@executes 0
							FalloutEngine.resetDose(player)
							ctx.source.sendSuccess({ Component.literal("Radiation dose reset.") }, false)
							1
						})
						.then(
							Commands.literal("test").then(
								Commands.argument("megatons", DoubleArgument.doubleArg(0.001, 50.0))
									.executes { ctx ->
										val player = ctx.source.player ?: return@executes 0
										val mt = DoubleArgument.getDouble(ctx, "megatons")
										FalloutEngine.onNuclearBlast(
											ctx.source.level,
											doubleArrayOf(player.x, player.y, player.z),
											(mt * 1.0e9).toFloat(),
										)
										ctx.source.sendSuccess({ Component.literal("Fallout plume of $mt Mt released here (no blast).") }, true)
										1
									}
							)
						)
				)
		)
	}

	private fun falloutStatus(source: CommandSourceStack): Int {
		val level = source.level
		val field = FalloutData.get(level).field
		val wind = FalloutEngine.wind(level)
		val now = level.gameTime
		source.sendSuccess({
			Component.literal(
				"Fallout: ${field.events.size} event(s), ${field.events.sumOf { it.cells.size }} contaminated chunks, " +
					"${field.events.sumOf { it.puffs.size }} puffs airborne. Wind ${GeigerCounterItem.compass(wind.headingDeg())} " +
					String.format(java.util.Locale.ROOT, "%.1f blocks/s", wind.speed)
			)
		}, false)
		val pos = source.position
		val (rain, ash) = field.precipitationAt(pos.x, pos.z)
		source.sendSuccess({
			Component.literal(
				"Here: ${FalloutMath.formatRate(field.rateAt(pos.x, pos.z, now))} outdoors, " +
					String.format(java.util.Locale.ROOT, "black rain %.2f, ash %.2f", rain, ash)
			)
		}, false)
		return 1
	}

	private fun execute(source: CommandSourceStack, n: Long, airburst: Boolean = false): Int {
		val player = source.player ?: run {
			source.sendFailure(Component.literal("This command requires a player."))
			return 0
		}
		val hit = player.pick(BlastConstants.COMMAND_REACH, 0.0f, false)
		if (hit.type == HitResult.Type.MISS) {
			source.sendFailure(Component.literal("Aim at a block within 128 blocks."))
			return 0
		}
		val level = source.level
		val loc = hit.location
		if (!level.worldBorder.isWithinBounds(BlockPos.containing(loc))) {
			source.sendFailure(Component.literal("That spot is outside the world border."))
			return 0
		}
		val radius = 4.0f * cbrt(n.toDouble()).toFloat()
		val y = if (airburst) BlastMath.airburstPointY(loc.y) else loc.y
		if (airburst) {
			val burstPos = BlockPos.containing(loc.x, y, loc.z)
			if (!level.isInWorldBounds(burstPos)) {
				source.sendFailure(Component.literal("The airburst point is outside the world bounds."))
				return 0
			}
			val burstSpace = level.getBlockState(burstPos)
			if (!BlastMath.isClearAirburstPoint(burstSpace.isAir, burstSpace.fluidState.isEmpty) ||
				!level.worldBorder.isWithinBounds(burstPos)
			) {
				source.sendFailure(Component.literal("The airburst point is blocked; aim at a clear spot above the terrain."))
				return 0
			}
		}
		val explode = {
			level.explode(
				null,
				loc.x,
				y,
				loc.z,
				radius,
				false,
				Level.ExplosionInteraction.TNT
			)
		}
		if (airburst) BlastEngine.withAirburst(explode) else explode()
		return 1
	}
}
