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

	fun init() {
		// Triggers static initialization.
	}
}
