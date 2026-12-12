package dev.realistictnt

import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import team.reborn.energy.api.EnergyStorage

/** Loaded only when Team Reborn Energy is present. Pull from the same chunk, once per charge step. */
internal object DroneEnergy {
	fun boost(level: ServerLevel, pad: BlockPos): Boolean {
		val source = EnergyStorage.SIDED.find(level, pad.below(), Direction.UP) ?: return false
		if (!source.supportsExtraction()) return false
		Transaction.openOuter().use {
			if (source.extract(20L, it) != 20L) return false
			it.commit()
			return true
		}
	}
}
