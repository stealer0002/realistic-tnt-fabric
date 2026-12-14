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
import net.minecraft.resources.ResourceLocation
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3

/**
 * Bomb Assembly Table recipes as a 3-column floating panel above the table. Each recipe is a card:
 * a header with the output name, one row per ingredient (OK or -- plus have/need), and the ASSEMBLE
 * button at the bottom right. `moab` is rendered first so `"assemble:moab"` stays first in region order.
 */
class BombAssemblyPanel(
	val tablePos: BlockPos,
	origin: Vec3,
	facing: Vec3,
) : HoloPanel("BOMB ASSEMBLY TABLE", origin, facing) {

	private companion object {
		const val PANEL_W = 476
		const val PANEL_H = 296
		const val MARGIN_X = 8
		const val COL_GAP = 8
		/** Three columns: with eight recipes, two columns ran the last row off the bottom of the panel. */
		const val COLUMNS = 3
		const val CARD_W = (PANEL_W - MARGIN_X * 2 - COL_GAP * (COLUMNS - 1)) / COLUMNS
		const val CARD_GAP = 6
		const val CARDS_TOP = 26
		/** Vertical pitch of ingredient rows inside a card. */
		const val ROW_PITCH = 11
		const val BUTTON_W = 104
		const val BUTTON_H = 16
	}

	override val widthPx: Int get() = PANEL_W
	override val heightPx: Int get() = PANEL_H

	override fun stillValid(level: ClientLevel): Boolean =
		level.getBlockState(tablePos).block is BombAssemblyBlock

	override fun build(ui: HoloUi) {
		ui.frame(title)
		val player = Minecraft.getInstance().player
		val creative = player?.isCreative == true
		val recipes = OrdnanceRegistry.ASSEMBLY_RECIPES
		var rowTop = CARDS_TOP
		var idx = 0
		while (idx < recipes.size) {
			var rowBottom = rowTop
			for (col in 0 until COLUMNS) {
				if (idx >= recipes.size) break
				val cardX = MARGIN_X + col * (CARD_W + COL_GAP)
				val bottom = card(ui, recipes[idx], player, creative, cardX, rowTop)
				if (bottom > rowBottom) rowBottom = bottom
				idx++
			}
			rowTop = rowBottom + CARD_GAP
		}
	}

	/** Draws one recipe card at ([cardX], [top]) and returns the y of its bottom edge. */
	private fun card(
		ui: HoloUi,
		recipe: AssemblyRecipe,
		player: LocalPlayer?,
		creative: Boolean,
		cardX: Int,
		top: Int,
	): Int {
		val inv = player?.inventory
		val n = recipe.ingredients.size
		val h = 16 + ROW_PITCH * n + 4 + BUTTON_H + 4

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

		ui.fill(cardX, top, CARD_W, h, HoloColors.CARD_BG)
		ui.frameRect(cardX, top, CARD_W, h, 1, if (allMet) HoloColors.GREEN else HoloColors.EDGE)

		val title = Component.translatable(recipe.titleKey).string
		ui.text(cardX + 6, top + 4, ui.ellipsize(title, CARD_W - 12), HoloColors.AMBER)

		var rowY = top + 16
		for ((name, counts, met) in lines) {
			// Status is a word as well as a colour: OK when enough, -- when short.
			val symbol = if (met) "OK" else "--"
			val symbolColor = if (met) HoloColors.GREEN else HoloColors.RED
			ui.text(cardX + 6, rowY, symbol, symbolColor)
			ui.text(cardX + CARD_W - 6, rowY, counts, symbolColor, HoloUi.Align.RIGHT)
			val nameMax = CARD_W - 28 - ui.width(counts) - 10
			ui.text(cardX + 26, rowY, ui.ellipsize(name, nameMax), HoloColors.TEXT)
			rowY += ROW_PITCH
		}

		// Button row: own line at the bottom of the card, right-aligned. Disabled when items are missing.
		val enabled = allMet
		val label = if (enabled) "ASSEMBLE" else "MISSING ITEMS"
		val recipeId = recipe.id
		ui.button(
			cardX + CARD_W - 6 - BUTTON_W, top + h - 4 - BUTTON_H, BUTTON_W, BUTTON_H,
			label, HoloColors.BTN_ORANGE, enabled, id = "assemble:$recipeId",
		) {
			if (ClientPlayNetworking.canSend(AssembleOrdnancePayload.TYPE)) {
				ClientPlayNetworking.send(AssembleOrdnancePayload(tablePos, recipeId))
			}
		}
		return top + h
	}

	private fun resolveItem(itemId: String): Item? {
		val id = ResourceLocation.tryParse(itemId) ?: return null
		if (!BuiltInRegistries.ITEM.containsKey(id)) return null
		return BuiltInRegistries.ITEM.get(id)
	}
}
