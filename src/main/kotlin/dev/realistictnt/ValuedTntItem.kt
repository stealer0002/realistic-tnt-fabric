package dev.realistictnt

import dev.realistictnt.core.BlastMath
import dev.realistictnt.core.DetonatorGpsMath
import net.minecraft.network.chat.Component
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.item.component.TooltipDisplay
import java.util.function.Consumer

/** Item of a valued TNT block: the tooltip shows its yield, crater and how far back to stand. */
class ValuedTntItem(private val valued: ValuedTntBlock, private val worth: Long, properties: Properties) : BlockItem(valued, properties) {
	@Suppress("OVERRIDE_DEPRECATION")
	override fun appendHoverText(
		stack: ItemStack,
		context: TooltipContext,
		tooltipDisplay: TooltipDisplay,
		tooltipAdder: Consumer<Component>,
		flag: TooltipFlag,
	) {
		val y = worth.toFloat()
		val crater = BlastMath.craterRadius(y)
		val safe = DetonatorGpsMath.safeRadiusForBlast(y)
		tooltipAdder.accept(
			Component.translatable("item.realistic_tnt.valued_tnt.yield", BlastMath.formatYield(worth))
				.withStyle { it.withColor(0xFFAA00) }
		)
		tooltipAdder.accept(
			Component.translatable(
				"item.realistic_tnt.valued_tnt.reach",
				String.format(java.util.Locale.ROOT, "%.0f", crater),
				String.format(java.util.Locale.ROOT, "%.0f", safe),
			).withStyle { it.withColor(0xAAAAAA) }
		)
		tooltipAdder.accept(Component.translatable("item.realistic_tnt.valued_tnt.tip").withStyle { it.withColor(0x666666) })
	}
}
