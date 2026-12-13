package dev.realistictnt

import dev.realistictnt.core.RadiationMath
import net.minecraft.core.Registry
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.network.chat.Component
import net.minecraft.world.item.Item
import net.minecraft.world.item.BlockItem
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.RotatedPillarBlock
import net.minecraft.world.level.block.state.BlockBehaviour
import net.minecraft.world.level.levelgen.Heightmap

internal fun ServerPlayer.sendOverlayMessage(text: Component) = displayClientMessage(text, true)

object WorldOps {
    fun blockName(level: ServerLevel, x: Int, y: Int, z: Int): String {
        val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: return ""
        return BuiltInRegistries.BLOCK.getKey(chunk.getBlockState(net.minecraft.core.BlockPos(x, y, z)).block).toString()
    }
    fun dimensionId(level: Level) = level.dimension().location().toString()
    fun surfaceHeight(level: ServerLevel, type: Heightmap.Types, x: Int, z: Int): Int? {
        val chunk = level.chunkSource.getChunkNow(x shr 4, z shr 4) ?: return null
        return chunk.getHeight(type, x and 15, z and 15) + 1
    }
}

object ModContent {
    private fun id(name: String) = ResourceLocation.fromNamespaceAndPath("realistic_tnt", name)
    private fun item(name: String, item: Item) = Registry.register(BuiltInRegistries.ITEM, id(name), item)
    private fun block(name: String, block: Block): Block {
        Registry.register(BuiltInRegistries.BLOCK, id(name), block)
        item(name, BlockItem(block, Item.Properties()))
        return block
    }
    val CHARRED_LOG = block("charred_log", RotatedPillarBlock(BlockBehaviour.Properties.of().strength(1f)))
    val CHARRED_PLANKS = block("charred_planks", Block(BlockBehaviour.Properties.of().strength(0.8f)))
    val GEIGER_COUNTER = item("geiger_counter", GeigerCounterItem(Item.Properties().stacksTo(1)))
    val DOSIMETER = item("dosimeter", DosimeterItem(Item.Properties().stacksTo(1)))
    val POTASSIUM_IODIDE = item("potassium_iodide", RadiationPillItem(Item.Properties().stacksTo(16),
        "potassium_iodide", { ModAttachments.IODINE_UNTIL }, RadiationMath.IODINE_TICKS))
    val PRUSSIAN_BLUE = item("prussian_blue", RadiationPillItem(Item.Properties().stacksTo(16),
        "prussian_blue", { ModAttachments.PRUSSIAN_UNTIL }, RadiationMath.PRUSSIAN_TICKS))
    private fun particle(name: String) = Registry.register(BuiltInRegistries.PARTICLE_TYPE, id(name),
        net.fabricmc.fabric.api.particle.v1.FabricParticleTypes.simple())
    val BLACK_RAIN_PARTICLE = particle("black_rain")
    val FALLOUT_ASH_PARTICLE = particle("fallout_ash")
    val SOOTY_SNOW_PARTICLE = particle("sooty_snow")
    val CONTRAIL_PARTICLE = particle("contrail")
    val BOMB_ASSEMBLY_TABLE = block("bomb_assembly_table", BombAssemblyBlock(BlockBehaviour.Properties.of().strength(3.5f).noOcclusion()))
    val TACTICAL_REMOTE = item("tactical_remote", TacticalRemoteItem(Item.Properties().stacksTo(1)))
    val DETONATOR = item("detonator", DetonatorItem(Item.Properties().stacksTo(1)))
    val VALUED_BLOCKS = dev.realistictnt.core.BlastConstants.VALUED_TNT.map { (name, worth) ->
        block(name.substringAfter(':'), ValuedTntBlock(worth,
            BlockBehaviour.Properties.ofFullCopy(net.minecraft.world.level.block.Blocks.TNT)))
    }
    fun init() {
        val fire = net.fabricmc.fabric.api.registry.FlammableBlockRegistry.getDefaultInstance()
        VALUED_BLOCKS.forEach { fire.add(it, 15, 100) }
        net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents.modifyEntriesEvent(
            net.minecraft.world.item.CreativeModeTabs.REDSTONE_BLOCKS
        ).register { entries ->
            VALUED_BLOCKS.forEach { entries.accept(it) }
            entries.accept(DETONATOR)
            entries.accept(TACTICAL_REMOTE)
            entries.accept(BOMB_ASSEMBLY_TABLE)
        }
        net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents.modifyEntriesEvent(
            net.minecraft.world.item.CreativeModeTabs.TOOLS_AND_UTILITIES
        ).register { entries ->
            listOf(GEIGER_COUNTER, DOSIMETER, POTASSIUM_IODIDE, PRUSSIAN_BLUE).forEach { entries.accept(it) }
        }
    }
}
