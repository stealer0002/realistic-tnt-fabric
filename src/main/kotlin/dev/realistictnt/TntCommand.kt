package dev.realistictnt

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.IntegerArgumentType
import dev.realistictnt.core.BlastConstants
import dev.realistictnt.core.BlastMath
import net.minecraft.commands.CommandSourceStack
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
				.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
				.then(
					Commands.literal("air")
						.then(
							Commands.argument("n", IntegerArgumentType.integer(1, BlastConstants.COMMAND_MAX_YIELD))
								.executes { ctx ->
									val n = IntegerArgumentType.getInteger(ctx, "n")
									execute(ctx.source, n, airburst = true)
								}
						)
				)
				.then(
					Commands.argument("n", IntegerArgumentType.integer(1, BlastConstants.COMMAND_MAX_YIELD))
						.executes { ctx ->
							val n = IntegerArgumentType.getInteger(ctx, "n")
							execute(ctx.source, n)
						}
				)
		)
	}

	private fun execute(source: CommandSourceStack, n: Int, airburst: Boolean = false): Int {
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
			source.sendFailure(Component.literal("Aim at a block within 128 blocks."))
			return 0
		}
		val radius = 4.0f * cbrt(n.toFloat())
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
