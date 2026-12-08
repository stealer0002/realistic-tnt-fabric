package dev.realistictnt.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * What the Tactical Notebook shows before a strike: the damage rings around the target and, for
 * nuclear devices, where the fallout plume will drift. Pure math from the same formulas the blast
 * uses, so the rings match the real damage under the given [Tuning]. On a server with another config
 * the client's rings are an estimate.
 */
object StrikePreview {
	/** Damage zones from the inside out. */
	enum class Zone(val label: String) {
		CRATER("Crater"),
		SCORCH("Fireball"),
		BLAST("Blast"),
		GLASS("Windows"),
	}

	data class Ring(val zone: Zone, val radius: Double)

	data class Preview(
		/** Rings sorted from the smallest radius, zero-size rings left out. */
		val rings: List<Ring>,
		val nuclear: Boolean,
		/** Downwind length of the fallout plume in blocks, 0 when there is none. */
		val plumeLength: Double,
		/** Width of the plume at its far end (cloud radius), in blocks. */
		val plumeRadius: Double,
	) {
		/** Biggest ring: the radius inside which the player should not stand. */
		val dangerRadius: Double get() = rings.filter { it.zone != Zone.GLASS }.maxOfOrNull { it.radius } ?: 0.0
	}

	fun of(entry: OrdnanceEntry, yieldTnt: Float, tuning: Tuning = BlastConfig.get()): Preview {
		if (yieldTnt <= 0f || !yieldTnt.isFinite()) return Preview(emptyList(), false, 0.0, 0.0)
		val size = BlastMath.visualSize(yieldTnt, tuning)
		val crater = if (entry.opensCrater) BlastMath.craterRadius(yieldTnt, tuning, entry.blastProfile) else 0.0
		val scorch = if (entry.opensCrater) BlastMath.scorchEnd(yieldTnt, tuning, entry.blastProfile) else 0.0
		val blast = BlastMath.destructionShockRange(yieldTnt, size, entry.shockProfile, tuning)
		val glass = BlastMath.glassRange(yieldTnt, size, entry.shockProfile, tuning)
		val rings = listOf(
			Ring(Zone.CRATER, crater),
			Ring(Zone.SCORCH, scorch),
			Ring(Zone.BLAST, blast),
			Ring(Zone.GLASS, glass),
		).filter { it.radius >= 0.5 }.sortedBy { it.radius }
		// Only the nuclear shock profile seeds fallout, the same test BlastEngine makes.
		val nuclear = entry.shockProfile === OrdnanceSpec.MOAB_SHOCK
		val mt = FalloutMath.megatonsOf(yieldTnt)
		val plume = if (nuclear && tuning.fallout) FalloutMath.plumeLength(mt) else 0.0
		val cloud = if (plume > 0.0) FalloutMath.cloudRadius(mt) else 0.0
		return Preview(rings, nuclear, plume, cloud)
	}

	/** The innermost zone a point [dist] blocks from ground zero falls in, or null when it is outside them all. */
	fun zoneAt(preview: Preview, dist: Double): Zone? = preview.rings.firstOrNull { dist <= it.radius }?.zone

	/** Unit vector (x, z) the wind blows towards for a compass [headingDeg] (0 = north, -Z; 90 = east, +X). */
	fun windVector(headingDeg: Double): Pair<Double, Double> {
		val r = headingDeg * PI / 180.0
		return sin(r) to -cos(r)
	}

	/**
	 * Whether ([x], [z]) is under the fallout plume that a blast at ([tx], [tz]) would lay down with
	 * the wind blowing towards [headingDeg]: a cone that widens from the cloud to [Preview.plumeRadius].
	 */
	fun underPlume(preview: Preview, tx: Double, tz: Double, headingDeg: Double, x: Double, z: Double): Boolean {
		if (preview.plumeLength <= 0.0) return false
		val (wx, wz) = windVector(headingDeg)
		val dx = x - tx
		val dz = z - tz
		val along = dx * wx + dz * wz
		if (along < -preview.plumeRadius * 0.5 || along > preview.plumeLength) return false
		val across = kotlin.math.abs(-dx * wz + dz * wx)
		val t = (along / preview.plumeLength).coerceIn(0.0, 1.0)
		return across <= preview.plumeRadius * (0.5 + 0.5 * t) || hypot(dx, dz) <= preview.plumeRadius * 0.5
	}
}
