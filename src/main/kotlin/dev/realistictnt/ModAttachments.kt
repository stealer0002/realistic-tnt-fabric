package dev.realistictnt

import com.mojang.serialization.Codec
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.minecraft.resources.Identifier

object ModAttachments {
	@JvmField
	val WORTH: AttachmentType<Long> = AttachmentRegistry.createPersistent(
		Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "worth"),
		Codec.LONG
	)

	@JvmField
	val APPLIED_BLASTS: AttachmentType<List<Long>> = AttachmentRegistry.createPersistent(
		Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "applied_blasts"),
		Codec.LONG.listOf()
	)

	/** Whole-body radiation dose in sievert. Not copied on death: a respawn starts clean. */
	@JvmField
	val RADIATION_DOSE: AttachmentType<Double> = AttachmentRegistry.createPersistent(
		Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, "radiation_dose"),
		Codec.DOUBLE
	)

	fun init() {
		// Triggers static initialization.
	}
}
