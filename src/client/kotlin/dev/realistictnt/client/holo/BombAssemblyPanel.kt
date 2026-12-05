package dev.realistictnt.client.holo

import dev.realistictnt.AssembleOrdnancePayload
import dev.realistictnt.BombAssemblyBlock
import dev.realistictnt.core.AssemblyRecipe
import dev.realistictnt.core.OrdnanceRegistry
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3

/**
 * Bomb Assembly Table recipes as a floating panel above the table. Ingredient counts come from the
 * player's inventory (green when enough, red when short). ASSEMBLE sends [AssembleOrdnancePayload].
 */
class BombAssemblyPanel(
	val tablePos: BlockPos,
	origin: Vec3,
	facing: Vec3,
) : HoloPanel("BOMB ASSEMBLY TABLE", origin, facing) {

	override fun stillValid(level: ClientLevel): Boolean =
		level.getBlockState(tablePos).block is BombAssemblyBlock

	override fun build(ui: HoloUi) {
		ui.frame(title)
		val player = Minecraft.getInstance().player
		val creative = player?.isCreative == true
		var y = 26
		for (recipe in OrdnanceRegistry.ASSEMBLY_RECIPES) {
			y = card(ui, recipe, player, creative, y) + 6
		}
	}

	private fun card(ui: HoloUi, recipe: AssemblyRecipe, player: LocalPlayer?, creative: Boolean, top: Int): Int {
		val x = 8
		val w = HoloLayout.WIDTH_PX - 16
		val h = 80
		val inv = player?.inventory

		var allMet = true
		val lines = recipe.ingredients.map { ing ->
			val item = resolveItem(ing.itemId)
			val have = if (item != null && inv != null) {
				var count = 0
				for (slot in 0 until inv.containerSize) {
					val s = inv.getItem(slot)
					if (!s.isEmpty && s.`is`(item)) count += s.count
				}
				count
			} else {
				0
			}
			val met = creative || have >= ing.count
			if (!met) allMet = false
			val name = if (item != null) ItemStack(item).hoverName.string else ing.itemId
			Triple(name, "$have/${ing.count}", met)
		}

		ui.fill(x, top, w, h, HoloColors.CARD_BG)
		ui.frameRect(x, top, w, h, 1, if (allMet) HoloColors.GREEN else HoloColors.EDGE)

		val title = Component.translatable(recipe.titleKey).string
		ui.text(x + 8, top + 5, ui.ellipsize(title, w - 16), HoloColors.AMBER)

		var rowY = top + 18
		for ((name, counts, met) in lines) {
			val countColor = if (met) HoloColors.GREEN else HoloColors.RED
			ui.text(x + w - 8, rowY, counts, countColor, HoloUi.Align.RIGHT)
			val nameMax = w - 16 - ui.width(counts) - 8
			ui.text(x + 10, rowY, ui.ellipsize(name, nameMax), HoloColors.TEXT)
			rowY += 11
		}

		val recipeId = recipe.id
		ui.button(x + w - 8 - 100, top + h - 17, 100, 14, "ASSEMBLE", HoloColors.BTN_ORANGE, allMet) {
			ClientPlayNetworking.send(AssembleOrdnancePayload(tablePos, recipeId))
		}
		return top + h
	}

	private fun resolveItem(itemId: String): Item? {
		val id = Identifier.tryParse(itemId) ?: return null
		if (!BuiltInRegistries.ITEM.containsKey(id)) return null
		return BuiltInRegistries.ITEM.getValue(id)
	}
}
