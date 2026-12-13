package dev.realistictnt

import com.mojang.serialization.Codec
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.minecraft.resources.ResourceLocation

object ModAttachments {
	@JvmField
	val WORTH: AttachmentType<Long> = AttachmentRegistry.createPersistent(
		ResourceLocation.fromNamespaceAndPath("realistic_tnt", "worth"),
		Codec.LONG
	)

	@JvmField
	val APPLIED_BLASTS: AttachmentType<List<Long>> = AttachmentRegistry.createPersistent(
		ResourceLocation.fromNamespaceAndPath("realistic_tnt", "applied_blasts"),
		Codec.LONG.listOf()
	)

	/** Whole-body radiation dose in sievert. Not copied on death: a respawn starts clean. */
	@JvmField
	val RADIATION_DOSE: AttachmentType<Double> = AttachmentRegistry.createPersistent(
		ResourceLocation.fromNamespaceAndPath("realistic_tnt", "radiation_dose"),
		Codec.DOUBLE
	)

	/** Game time until which potassium iodide protects the thyroid. */
	@JvmField
	val IODINE_UNTIL: AttachmentType<Long> = AttachmentRegistry.createPersistent(
		ResourceLocation.fromNamespaceAndPath("realistic_tnt", "iodine_until"),
		Codec.LONG
	)

	/** Game time until which Prussian blue speeds up decorporation. */
	@JvmField
	val PRUSSIAN_UNTIL: AttachmentType<Long> = AttachmentRegistry.createPersistent(
		ResourceLocation.fromNamespaceAndPath("realistic_tnt", "prussian_until"),
		Codec.LONG
	)

	fun init() {
		// Triggers static initialization.
	}
}
