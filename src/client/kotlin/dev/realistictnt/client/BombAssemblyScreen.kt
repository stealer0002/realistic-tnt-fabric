package dev.realistictnt.client

import dev.realistictnt.AssembleOrdnancePayload
import dev.realistictnt.core.AssemblyRecipe
import dev.realistictnt.core.OrdnanceRegistry
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack

class BombAssemblyScreen(private val tablePos: BlockPos) :
	Screen(Component.translatable("block.realistic_tnt.bomb_assembly_table")) {

	private var selectedRecipeId: String =
		OrdnanceRegistry.ASSEMBLY_RECIPES.firstOrNull()?.id ?: OrdnanceRegistry.MOAB.id
	private val recipeHitboxes = ArrayList<Pair<AssemblyRecipe, UiRect>>()
	private var assembleButtonRect: UiRect? = null
	private var assembleEnabled: Boolean = false

	override fun isPauseScreen(): Boolean = false

	override fun extractBackground(gui: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
		gui.fill(0, 0, width, height, 0x28000000)
	}

	override fun extractRenderState(gui: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
		super.extractRenderState(gui, mouseX, mouseY, delta)

		val recipes = OrdnanceRegistry.ASSEMBLY_RECIPES
		val selected = recipes.firstOrNull { it.id == selectedRecipeId } ?: recipes.firstOrNull() ?: return

		val leftW = 148
		val gap = 18
		val rightW = 216
		val totalW = leftW + gap + rightW
		val originX = (width - totalW) / 2
		val centerX = width / 2

		val ingRowH = 20
		val rightCardH = 74 + selected.ingredients.size * ingRowH + 34
		val leftColumnH = 18 + 8 + recipes.size * 38 + 40
		val bodyH = maxOf(leftColumnH, rightCardH)
		val totalH = 26 + bodyH + 12 + 18
		val originY = ((height - totalH) / 2).coerceAtLeast(8)

		TacticalUiDraw.drawHeader(gui, font, centerX, originY, "B O M B   A S S E M B L Y   T A B L E")

		val contentY = originY + 26
		renderLeftRecipes(gui, originX, contentY, leftW, recipes, selected, mouseX, mouseY)
		renderRightDetail(gui, originX + leftW + gap, contentY, rightW, rightCardH, selected, mouseX, mouseY)

		val footerY = contentY + bodyH + 12
		TacticalUiDraw.drawFooterPill(
			gui,
			font,
			centerX,
			footerY,
			"Realistic TNT 0.1.4 · Bomb Assembly Table",
		)
	}

	private fun renderLeftRecipes(
		gui: GuiGraphicsExtractor,
		x: Int,
		startY: Int,
		w: Int,
		recipes: List<AssemblyRecipe>,
		selected: AssemblyRecipe,
		mouseX: Int,
		mouseY: Int,
	) {
		recipeHitboxes.clear()
		var y = startY

		// Section header pill matching Configuration pill style
		TacticalUiDraw.drawShadowCard(gui, x, y, w, 18, 6)
		TacticalUiDraw.drawGearBadge(gui, x + 6, y + 4)
		gui.text(font, "Ordnance Blueprints", x + 21, y + 5, TacticalUiDraw.TEXT_DARK, false)
		y += 26

		for (recipe in recipes) {
			val cardH = 34
			val isSelected = recipe.id == selected.id
			val rect = UiRect(x, y, w, cardH)
			recipeHitboxes.add(recipe to rect)

			val hovered = rect.contains(mouseX.toDouble(), mouseY.toDouble())
			TacticalUiDraw.drawShadowCard(gui, x, y, w, cardH, 6)
			if (hovered && !isSelected) {
				TacticalUiDraw.fillRoundedRect(gui, x, y, w, cardH, 6, 0xFFF9FAFC.toInt())
			}
			TacticalUiDraw.drawLeftAccentStripe(
				gui,
				x,
				y,
				cardH,
				6,
				if (isSelected) TacticalUiDraw.ACCENT_ORANGE else TacticalUiDraw.BORDER_LIGHT,
			)

			val medX = x + 9
			val medY = y + 5
			TacticalUiDraw.fillRoundedRect(gui, medX, medY, 24, 24, 5, TacticalUiDraw.MEDALLION_BG)
			val outStack = resolveItemStack(recipe.outputItemId)
			gui.item(outStack, medX + 4, medY + 4)

			val titleX = medX + 30
			val titleStr = TacticalUiDraw.ellipsize(
				font,
				Component.translatable(recipe.titleKey).string,
				x + w - titleX - 8,
			)
			gui.text(font, titleStr, titleX, y + 8, TacticalUiDraw.TEXT_DARK, false)

			val countStr = "${recipe.ingredients.size} components"
			gui.text(font, countStr, titleX, y + 19, TacticalUiDraw.TEXT_SUBTLE, false)

			y += cardH + 6
		}
	}

	private fun renderRightDetail(
		gui: GuiGraphicsExtractor,
		x: Int,
		y: Int,
		w: Int,
		h: Int,
		selected: AssemblyRecipe,
		mouseX: Int,
		mouseY: Int,
	) {
		TacticalUiDraw.drawShadowCard(gui, x, y, w, h, 6)
		TacticalUiDraw.drawTopAccentStripe(gui, x, y, w, 6, TacticalUiDraw.ACCENT_ORANGE)

		val padX = 12
		val innerX = x + padX
		val innerW = w - padX * 2

		// Showcase header
		val medX = innerX
		val medY = y + 11
		TacticalUiDraw.fillRoundedRect(gui, medX, medY, 28, 28, 7, TacticalUiDraw.MEDALLION_BG)
		val outStack = resolveItemStack(selected.outputItemId)
		gui.item(outStack, medX + 6, medY + 6)

		val titleX = medX + 35
		val titleMaxW = x + w - padX - titleX
		val title = TacticalUiDraw.ellipsize(font, Component.translatable(selected.titleKey).string, titleMaxW)
		gui.text(font, title, titleX, y + 12, TacticalUiDraw.TEXT_DARK, false)
		gui.textWithWordWrap(font, Component.literal(selected.summary), titleX, y + 23, titleMaxW, TacticalUiDraw.TEXT_SUBTLE, false)

		val dividerY = y + 48
		gui.fill(innerX, dividerY, innerX + innerW, dividerY + 1, 0xFFE6EAF0.toInt())
		gui.text(font, "Required Components", innerX, dividerY + 7, TacticalUiDraw.TEXT_SUBTLE, false)

		var rowY = dividerY + 20
		val player = minecraft?.player
		val inv = player?.inventory
		val isCreative = player?.isCreative == true
		var allMet = true

		for (ing in selected.ingredients) {
			val item = resolveItem(ing.itemId)
			val stack = if (item != null) ItemStack(item) else ItemStack.EMPTY
			val have = if (item != null && inv != null) {
				var count = 0
				for (slot in 0 until inv.containerSize) {
					val s = inv.getItem(slot)
					if (!s.isEmpty && s.`is`(item)) {
						count += s.count
					}
				}
				count
			} else {
				0
			}
			val met = isCreative || have >= ing.count
			if (!met) allMet = false

			TacticalUiDraw.fillRoundedRect(gui, innerX, rowY, innerW, 18, 4, 0xFFF7F8FA.toInt())
			gui.item(stack, innerX + 2, rowY + 1)

			val countText = "$have / ${ing.count}"
			val countW = font.width(countText)
			val countColor = if (met) TacticalUiDraw.PILL_GREEN_TEXT else TacticalUiDraw.PILL_RED_TEXT
			gui.text(font, countText, innerX + innerW - countW - 6, rowY + 5, countColor, false)

			val nameX = innerX + 22
			val nameMaxW = (innerX + innerW - countW - 12) - nameX
			val itemName = if (stack.isEmpty) ing.itemId else stack.hoverName.string
			gui.text(font, TacticalUiDraw.ellipsize(font, itemName, nameMaxW), nameX, rowY + 5, TacticalUiDraw.TEXT_DARK, false)

			rowY += 20
		}

		assembleEnabled = allMet
		val btnY = y + h - 28
		val btnRect = UiRect(innerX, btnY, innerW, 20)
		assembleButtonRect = btnRect
		val btnHover = btnRect.contains(mouseX.toDouble(), mouseY.toDouble())
		val btnColor = when {
			!allMet -> TacticalUiDraw.SWITCH_OFF
			btnHover -> TacticalUiDraw.ACCENT_ORANGE_HOVER
			else -> TacticalUiDraw.ACCENT_ORANGE
		}
		val btnTextColor = if (allMet) 0xFFFFFFFF.toInt() else TacticalUiDraw.TEXT_SUBTLE
		TacticalUiDraw.fillRoundedRect(gui, btnRect.x, btnRect.y, btnRect.w, btnRect.h, 5, btnColor)
		TacticalUiDraw.drawCenteredText(gui, font, "Assemble", btnRect.x + btnRect.w / 2, btnRect.y + 6, btnTextColor)
	}

	override fun mouseClicked(event: MouseButtonEvent, isDoubleClick: Boolean): Boolean {
		if (event.button() != 0) {
			return super.mouseClicked(event, isDoubleClick)
		}
		val mx = event.x()
		val my = event.y()

		for ((recipe, rect) in recipeHitboxes) {
			if (rect.contains(mx, my)) {
				TacticalUiDraw.playClickSound()
				selectedRecipeId = recipe.id
				return true
			}
		}

		val btn = assembleButtonRect
		if (btn != null && btn.contains(mx, my) && assembleEnabled) {
			TacticalUiDraw.playClickSound()
			ClientPlayNetworking.send(AssembleOrdnancePayload(tablePos, selectedRecipeId))
			return true
		}

		return super.mouseClicked(event, isDoubleClick)
	}

	private fun resolveItem(itemId: String): Item? {
		val id = Identifier.tryParse(itemId) ?: return null
		if (!BuiltInRegistries.ITEM.containsKey(id)) return null
		return BuiltInRegistries.ITEM.getValue(id)
	}

	private fun resolveItemStack(itemId: String): ItemStack {
		val item = resolveItem(itemId) ?: return ItemStack.EMPTY
		return ItemStack(item)
	}
}
