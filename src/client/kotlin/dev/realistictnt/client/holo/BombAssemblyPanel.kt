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
 * Bomb Assembly Table recipes as a floating panel above the table. Each recipe is a card: a header
 * with the output name, one row per ingredient (OK or -- plus have/need), and the ASSEMBLE button on
 * its own line at the bottom right. Ingredient counts come from the player's inventory. In survival,
 * a recipe with missing items shows a disabled "MISSING ITEMS" button. ASSEMBLE sends
 * [AssembleOrdnancePayload].
 */
class BombAssemblyPanel(
	val tablePos: BlockPos,
	origin: Vec3,
	facing: Vec3,
) : HoloPanel("BOMB ASSEMBLY TABLE", origin, facing) {

	private companion object {
		const val CARD_X = 8
		const val CARD_W = HoloLayout.WIDTH_PX - 16
		const val CARD_GAP = 6
		const val CARDS_TOP = 26
		/** Vertical pitch of ingredient rows inside a card. */
		const val ROW_PITCH = 12
		const val BUTTON_W = 110
		const val BUTTON_H = 16
	}

	override fun stillValid(level: ClientLevel): Boolean =
		level.getBlockState(tablePos).block is BombAssemblyBlock

	override fun build(ui: HoloUi) {
		ui.frame(title)
		val player = Minecraft.getInstance().player
		val creative = player?.isCreative == true
		var y = CARDS_TOP
		for (recipe in OrdnanceRegistry.ASSEMBLY_RECIPES) {
			y = card(ui, recipe, player, creative, y) + CARD_GAP
		}
	}

	/** Draws one recipe card starting at [top] and returns the y of its bottom edge. */
	private fun card(ui: HoloUi, recipe: AssemblyRecipe, player: LocalPlayer?, creative: Boolean, top: Int): Int {
		val inv = player?.inventory
		val n = recipe.ingredients.size
		// Header (17 px), n rows on ROW_PITCH, a 4 px gap, the button row (16 px), 4 px bottom pad.
		val h = 17 + ROW_PITCH * n + 4 + BUTTON_H + 4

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

		ui.fill(CARD_X, top, CARD_W, h, HoloColors.CARD_BG)
		ui.frameRect(CARD_X, top, CARD_W, h, 1, if (allMet) HoloColors.GREEN else HoloColors.EDGE)

		val title = Component.translatable(recipe.titleKey).string
		ui.text(CARD_X + 8, top + 5, ui.ellipsize(title, CARD_W - 16), HoloColors.AMBER)

		var rowY = top + 17
		for ((name, counts, met) in lines) {
			// Status is a word as well as a colour: OK when enough, -- when short.
			val symbol = if (met) "OK" else "--"
			val symbolColor = if (met) HoloColors.GREEN else HoloColors.RED
			ui.text(CARD_X + 8, rowY, symbol, symbolColor)
			ui.text(CARD_X + CARD_W - 8, rowY, counts, symbolColor, HoloUi.Align.RIGHT)
			val nameMax = CARD_W - 32 - ui.width(counts) - 10
			ui.text(CARD_X + 30, rowY, ui.ellipsize(name, nameMax), HoloColors.TEXT)
			rowY += ROW_PITCH
		}

		// Button row: own line at the bottom of the card, right-aligned. Disabled when items are missing.
		val enabled = allMet
		val label = if (enabled) "ASSEMBLE" else "MISSING ITEMS"
		val recipeId = recipe.id
		ui.button(
			CARD_X + CARD_W - 8 - BUTTON_W, top + h - 4 - BUTTON_H, BUTTON_W, BUTTON_H,
			label, HoloColors.BTN_ORANGE, enabled, id = "assemble:$recipeId",
		) {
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
