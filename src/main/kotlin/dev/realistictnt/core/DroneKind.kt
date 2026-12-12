package dev.realistictnt.core

/**
 * Stable item and save ids. Ordinals only travel between matching clients and servers.
 * [agility] scales how hard the motors can push: cinema glides, the FPV kamikaze snaps.
 */
enum class DroneKind(val id: String, val paint: Int, val lamp: Int, val speed: Double = 1.0, val agility: Double = 1.0) {
	SCOUT("drone", 0x496378, 0x3CEFFF),
	CINEMA("cinema_drone", 0xECF4FC, 0xFF812A, 0.75, 0.5),
	FPV("kamikaze_drone", 0xB74439, 0xFF674F, 1.35, 1.7);

	companion object {
		fun fromId(id: String) = entries.firstOrNull { it.id == id } ?: SCOUT
	}
}
