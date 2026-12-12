package dev.realistictnt.core

/** Stable item and save ids. Ordinals only travel between matching clients and servers. */
enum class DroneKind(val id: String, val paint: Int, val lamp: Int, val speed: Double = 1.0) {
	SCOUT("drone", 0x496378, 0x3CEFFF),
	MINI("mini_drone", 0xE4EFF5, 0x79CAFF, 0.85),
	CARTOGRAPHER("cartographer_drone", 0x15B0A7, 0x49FFDC),
	ENVIRONMENT("environment_drone", 0xFFB32C, 0xA6FF43, 0.8),
	CINEMA("cinema_drone", 0xECF4FC, 0xFF812A, 0.75),
	CARGO("cargo_drone", 0xBF7041, 0xFFDC68, 0.7),
	RESCUE("rescue_drone", 0xF1EBE3, 0xFF503C),
	INDUSTRIAL("industrial_drone", 0xC96B42, 0x59EBDD, 0.75),
	RACING("racing_drone", 0x933BF0, 0xFF5EEB, 1.45),
	FPV("kamikaze_drone", 0xB74439, 0xFF674F);

	companion object {
		fun fromId(id: String) = entries.firstOrNull { it.id == id } ?: SCOUT
	}
}
