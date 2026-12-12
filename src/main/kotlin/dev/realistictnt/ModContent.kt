package dev.realistictnt

import dev.realistictnt.core.DroneKind
import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab
import net.fabricmc.fabric.api.particle.v1.FabricParticleTypes
import net.fabricmc.fabric.api.registry.FlammableBlockRegistry
import net.minecraft.core.Registry
import net.minecraft.core.particles.SimpleParticleType
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.TicketType
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.MobCategory
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.CreativeModeTab
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.RotatedPillarBlock
import net.minecraft.world.level.block.SoundType
import net.minecraft.world.level.block.state.BlockBehaviour
import net.minecraft.world.level.material.MapColor

object ModContent {
	val TNT_X2: ValuedTntBlock = registerValuedTnt("tnt_x2", 2L)
	val TNT_X10: ValuedTntBlock = registerValuedTnt("tnt_x10", 10L)
	val TNT_X100: ValuedTntBlock = registerValuedTnt("tnt_x100", 100L)
	val TNT_X1000: ValuedTntBlock = registerValuedTnt("tnt_x1000", 1_000L)
	val TNT_X10000: ValuedTntBlock = registerValuedTnt("tnt_x10000", 10_000L)
	val TNT_X100000: ValuedTntBlock = registerValuedTnt("tnt_x100000", 100_000L)
	val TNT_X1000000: ValuedTntBlock = registerValuedTnt("tnt_x1000000", 1_000_000L)

	val VALUED_BLOCKS: List<ValuedTntBlock> = listOf(
		TNT_X2,
		TNT_X10,
		TNT_X100,
		TNT_X1000,
		TNT_X10000,
		TNT_X100000,
		TNT_X1000000
	)

	val DETONATOR: Item = registerItem("detonator") { key ->
		DetonatorItem(Item.Properties().setId(key).stacksTo(1))
	}

	val DRONE_ITEMS = DroneKind.entries.associateWith { kind ->
		registerItem(kind.id) { key -> DroneItem(Item.Properties().setId(key).stacksTo(1), kind) }
	}
	val DRONE = DRONE_ITEMS.getValue(DroneKind.SCOUT)
	val KAMIKAZE_DRONE = DRONE_ITEMS.getValue(DroneKind.FPV)
	val DRONE_CONTROLLER = registerItem("drone_controller") { key -> Item(Item.Properties().setId(key).stacksTo(1)) }
	val DRONE_ENTITY = registerEntityType("drone") { key ->
		EntityType.Builder.of(::DroneEntity, MobCategory.MISC)
			.sized(0.9f, 0.38f).clientTrackingRange(18).updateInterval(1).build(key)
	}

	val TACTICAL_REMOTE: Item = registerItem("tactical_remote") { key ->
		TacticalRemoteItem(Item.Properties().setId(key).stacksTo(1))
	}

	val GEIGER_COUNTER: Item = registerItem("geiger_counter") { key ->
		GeigerCounterItem(Item.Properties().setId(key).stacksTo(1))
	}

	val DOSIMETER: Item = registerItem("dosimeter") { key ->
		DosimeterItem(Item.Properties().setId(key).stacksTo(1))
	}

	val POTASSIUM_IODIDE: Item = registerItem("potassium_iodide") { key ->
		RadiationPillItem(
			Item.Properties().setId(key).stacksTo(16), "potassium_iodide",
			{ ModAttachments.IODINE_UNTIL }, dev.realistictnt.core.RadiationMath.IODINE_TICKS,
		)
	}

	val PRUSSIAN_BLUE: Item = registerItem("prussian_blue") { key ->
		RadiationPillItem(
			Item.Properties().setId(key).stacksTo(16), "prussian_blue",
			{ ModAttachments.PRUSSIAN_UNTIL }, dev.realistictnt.core.RadiationMath.PRUSSIAN_TICKS,
		)
	}

	val MOAB: MoabBlock = registerBlock("moab") { key ->
		MoabBlock(
			BlockBehaviour.Properties.of()
				.setId(key)
				.strength(2.0f)
				.noOcclusion()
				.sound(SoundType.METAL)
		)
	}

	val RDS37: Rds37Block = registerBlock("rds37") { key ->
		Rds37Block(ordnanceBlockProperties(key, strength = 2.0f))
	}

	val SC500: Sc500Block = registerBlock("sc500") { key ->
		Sc500Block(ordnanceBlockProperties(key, strength = 1.5f))
	}

	val TROCANO: TrocanoBlock = registerBlock("trocano") { key ->
		TrocanoBlock(ordnanceBlockProperties(key, strength = 2.0f))
	}

	val CASTLE_BRAVO: CastleBravoBlock = registerBlock("castle_bravo") { key ->
		CastleBravoBlock(ordnanceBlockProperties(key, strength = 2.0f))
	}

	val GBU43: Gbu43Block = registerBlock("gbu43") { key ->
		Gbu43Block(ordnanceBlockProperties(key, strength = 2.0f))
	}

	val MK16: Mk16Block = registerBlock("mk16") { key ->
		Mk16Block(ordnanceBlockProperties(key, strength = 2.0f))
	}

	val DRONE_BATTERY = registerItem("drone_battery") { key -> ChargedItem(Item.Properties().setId(key).stacksTo(1)) }
	val DRONE_STATION = registerBlock("drone_station") { key ->
		DroneStation(BlockBehaviour.Properties.of().setId(key).strength(2f).noOcclusion().sound(SoundType.METAL)
			.lightLevel { if (it.getValue(DroneStation.METER) > 0) 8 else 3 })
	}
	val STATION_DRAWER: net.minecraft.world.level.block.entity.BlockEntityType<StationDrawer> = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, id("drone_station"),
		net.fabricmc.fabric.api.`object`.builder.v1.block.entity.FabricBlockEntityTypeBuilder.create(::StationDrawer, DRONE_STATION).build())

	val BOMB_ASSEMBLY_TABLE: BombAssemblyBlock = registerBlock("bomb_assembly_table") { key ->
		BombAssemblyBlock(
			BlockBehaviour.Properties.of()
				.setId(key)
				.strength(3.5f)
				.noOcclusion()
				.sound(SoundType.METAL)
		)
	}

	/** Log the fire ate but left standing: black, brittle, drops charcoal. Keeps the log's axis. */
	val CHARRED_LOG: RotatedPillarBlock = registerBlock("charred_log") { key ->
		RotatedPillarBlock(charredProperties(key, 1.0f))
	}

	val CHARRED_PLANKS: Block = registerBlock("charred_planks") { key ->
		Block(charredProperties(key, 0.8f))
	}

	private val MOAB_ENTITY_KEY: ResourceKey<EntityType<*>> = ResourceKey.create(
		Registries.ENTITY_TYPE,
		id("moab")
	)

	val MOAB_ENTITY: EntityType<MoabEntity> = Registry.register(
		BuiltInRegistries.ENTITY_TYPE,
		MOAB_ENTITY_KEY,
		EntityType.Builder.of(::MoabEntity, MobCategory.MISC)
			.sized(1.4f, 1.0f)
			.clientTrackingRange(12)
			.updateInterval(1)
			.build(MOAB_ENTITY_KEY)
	)

	private val MOAB_CRADLE_ENTITY_KEY: ResourceKey<EntityType<*>> = ResourceKey.create(
		Registries.ENTITY_TYPE,
		id("moab_cradle")
	)

	/** Empty MOAB cradle and its extraction chute, left behind at separation. Never saved. */
	val MOAB_CRADLE_ENTITY: EntityType<MoabCradleEntity> = Registry.register(
		BuiltInRegistries.ENTITY_TYPE,
		MOAB_CRADLE_ENTITY_KEY,
		EntityType.Builder.of(::MoabCradleEntity, MobCategory.MISC)
			.sized(3.4f, 1.0f)
			.clientTrackingRange(12)
			.updateInterval(2)
			.noSave()
			.build(MOAB_CRADLE_ENTITY_KEY)
	)

	/** Keeps chunks around the MC-130 loaded and ticking while it crosses them. */
	val CARGO_PLANE_TICKET: TicketType = Registry.register(
		BuiltInRegistries.TICKET_TYPE,
		id("cargo_plane"),
		TicketType(
			0L,
			TicketType.FLAG_LOADING or TicketType.FLAG_SIMULATION or TicketType.FLAG_KEEP_DIMENSION_ACTIVE
		)
	)

	/** Loads (without ticking) the chunks around a cinematic camera's anchor so they can be sent to the viewer. */
	val CINEMATIC_TICKET: TicketType = Registry.register(
		BuiltInRegistries.TICKET_TYPE,
		id("cinematic"),
		TicketType(0L, TicketType.FLAG_LOADING)
	)

	private val CARGO_PLANE_ENTITY_KEY: ResourceKey<EntityType<*>> = ResourceKey.create(
		Registries.ENTITY_TYPE,
		id("mc130")
	)

	val CARGO_PLANE_ENTITY: EntityType<CargoPlaneEntity> = Registry.register(
		BuiltInRegistries.ENTITY_TYPE,
		CARGO_PLANE_ENTITY_KEY,
		EntityType.Builder.of(::CargoPlaneEntity, MobCategory.MISC)
			.sized(40.0f, 14.0f)
			.clientTrackingRange(40)
			.updateInterval(1)
			.noSave()
			.build(CARGO_PLANE_ENTITY_KEY)
	)

	val RDS37_ENTITY: EntityType<Rds37Entity> = registerEntityType("rds37") { key ->
		EntityType.Builder.of(::Rds37Entity, MobCategory.MISC)
			.sized(1.4f, 1.0f)
			.clientTrackingRange(12)
			.updateInterval(1)
			.build(key)
	}

	val SC500_ENTITY: EntityType<Sc500Entity> = registerEntityType("sc500") { key ->
		EntityType.Builder.of(::Sc500Entity, MobCategory.MISC)
			.sized(0.9f, 0.9f)
			.clientTrackingRange(12)
			.updateInterval(1)
			.build(key)
	}

	val TROCANO_ENTITY: EntityType<TrocanoEntity> = registerEntityType("trocano") { key ->
		EntityType.Builder.of(::TrocanoEntity, MobCategory.MISC)
			.sized(1.4f, 1.0f)
			.clientTrackingRange(12)
			.updateInterval(1)
			.build(key)
	}

	val CASTLE_BRAVO_ENTITY: EntityType<CastleBravoEntity> = registerEntityType("castle_bravo") { key ->
		EntityType.Builder.of(::CastleBravoEntity, MobCategory.MISC)
			.sized(1.4f, 1.0f)
			.clientTrackingRange(12)
			.updateInterval(1)
			.build(key)
	}

	val GBU43_ENTITY: EntityType<Gbu43Entity> = registerEntityType("gbu43") { key ->
		EntityType.Builder.of(::Gbu43Entity, MobCategory.MISC)
			.sized(1.4f, 1.0f)
			.clientTrackingRange(12)
			.updateInterval(1)
			.build(key)
	}

	val MK16_ENTITY: EntityType<Mk16Entity> = registerEntityType("mk16") { key ->
		EntityType.Builder.of(::Mk16Entity, MobCategory.MISC)
			.sized(1.4f, 1.0f)
			.clientTrackingRange(12)
			.updateInterval(1)
			.build(key)
	}

	val B36_ENTITY: EntityType<B36BomberEntity> = registerEntityType("b36") { key ->
		EntityType.Builder.of(::B36BomberEntity, MobCategory.MISC)
			.sized(50.0f, 12.0f)
			.clientTrackingRange(40)
			.updateInterval(1)
			.noSave()
			.build(key)
	}

	val TU16_ENTITY: EntityType<Tu16BomberEntity> = registerEntityType("tu16") { key ->
		EntityType.Builder.of(::Tu16BomberEntity, MobCategory.MISC)
			.sized(35.0f, 10.0f)
			.clientTrackingRange(40)
			.updateInterval(1)
			.noSave()
			.build(key)
	}

	val JU87_ENTITY: EntityType<StukaEntity> = registerEntityType("ju87") { key ->
		EntityType.Builder.of(::StukaEntity, MobCategory.MISC)
			.sized(14.0f, 5.0f)
			.clientTrackingRange(40)
			.updateInterval(1)
			.noSave()
			.build(key)
	}

	/** Black rain streak: soot and fallout washed out of a young nuclear cloud. Client-side only. */
	val BLACK_RAIN_PARTICLE: SimpleParticleType = Registry.register(
		BuiltInRegistries.PARTICLE_TYPE,
		id("black_rain"),
		FabricParticleTypes.simple()
	)

	/** Grey fallout ash sifting down from an older cloud. Client-side only. */
	val FALLOUT_ASH_PARTICLE: SimpleParticleType = Registry.register(
		BuiltInRegistries.PARTICLE_TYPE,
		id("fallout_ash"),
		FabricParticleTypes.simple()
	)

	/** Snow greyed by soot, falling through a nuclear winter. Client-side only. */
	val SOOTY_SNOW_PARTICLE: SimpleParticleType = Registry.register(
		BuiltInRegistries.PARTICLE_TYPE,
		id("sooty_snow"),
		FabricParticleTypes.simple()
	)

	/** Soft white puff left behind the MC-130 engines and wingtips. Client-side only. */
	val CONTRAIL_PARTICLE: SimpleParticleType = Registry.register(
		BuiltInRegistries.PARTICLE_TYPE,
		id("contrail"),
		FabricParticleTypes.simple()
	)

	val CREATIVE_TAB_KEY: ResourceKey<CreativeModeTab> = ResourceKey.create(
		Registries.CREATIVE_MODE_TAB,
		id("tnt")
	)

	val CREATIVE_TAB: CreativeModeTab = Registry.register(
		BuiltInRegistries.CREATIVE_MODE_TAB,
		CREATIVE_TAB_KEY,
		FabricCreativeModeTab.builder()
			.title(Component.translatable("itemGroup.realistic_tnt.tnt"))
			.icon { ItemStack(TNT_X1000000) }
			.displayItems { _, output ->
				output.accept(Items.TNT)
				output.accept(DETONATOR)
				output.accept(TACTICAL_REMOTE)
				for (item in DRONE_ITEMS.values) output.accept(item)
				output.accept(DRONE_CONTROLLER)
				output.accept(DRONE_BATTERY)
				output.accept(DRONE_STATION)
				output.accept(GEIGER_COUNTER)
				output.accept(DOSIMETER)
				output.accept(POTASSIUM_IODIDE)
				output.accept(PRUSSIAN_BLUE)
				output.accept(MOAB)
				output.accept(RDS37)
				output.accept(SC500)
				output.accept(TROCANO)
				output.accept(CASTLE_BRAVO)
				output.accept(GBU43)
				output.accept(MK16)
				output.accept(BOMB_ASSEMBLY_TABLE)
				output.accept(CHARRED_LOG)
				output.accept(CHARRED_PLANKS)
				for (block in VALUED_BLOCKS) {
					output.accept(block)
				}
			}
			.build()
	)

	fun init() {
		val flammable = FlammableBlockRegistry.getDefaultInstance()
		for (block in VALUED_BLOCKS) {
			flammable.add(block, 15, 100)
		}
	}

	private fun id(path: String): Identifier =
		Identifier.fromNamespaceAndPath(RealisticTnt.MOD_ID, path)

	private fun registerValuedTnt(path: String, worth: Long): ValuedTntBlock {
		val blockId = id(path)
		val blockKey = ResourceKey.create(Registries.BLOCK, blockId)
		val props = BlockBehaviour.Properties.ofFullCopy(Blocks.TNT).setId(blockKey)
		val block = Registry.register(
			BuiltInRegistries.BLOCK,
			blockKey,
			ValuedTntBlock(worth, props)
		)
		val itemKey = ResourceKey.create(Registries.ITEM, blockId)
		val itemProps = Item.Properties().setId(itemKey).useBlockDescriptionPrefix()
		Registry.register(
			BuiltInRegistries.ITEM,
			itemKey,
			ValuedTntItem(block, worth, itemProps)
		)
		return block
	}

	private fun <T : Block> registerBlock(path: String, factory: (ResourceKey<Block>) -> T): T {
		val blockId = id(path)
		val blockKey = ResourceKey.create(Registries.BLOCK, blockId)
		val block = Registry.register(BuiltInRegistries.BLOCK, blockKey, factory(blockKey))
		val itemKey = ResourceKey.create(Registries.ITEM, blockId)
		val itemProps = Item.Properties().setId(itemKey).useBlockDescriptionPrefix()
		Registry.register(BuiltInRegistries.ITEM, itemKey, BlockItem(block, itemProps))
		return block
	}

	private fun <T : Item> registerItem(path: String, factory: (ResourceKey<Item>) -> T): T {
		val itemKey = ResourceKey.create(Registries.ITEM, id(path))
		return Registry.register(BuiltInRegistries.ITEM, itemKey, factory(itemKey))
	}

	private fun charredProperties(key: ResourceKey<Block>, strength: Float): BlockBehaviour.Properties =
		BlockBehaviour.Properties.of()
			.setId(key)
			.mapColor(MapColor.COLOR_BLACK)
			.strength(strength)
			.sound(SoundType.WOOD)

	private fun ordnanceBlockProperties(key: ResourceKey<Block>, strength: Float): BlockBehaviour.Properties =
		BlockBehaviour.Properties.of()
			.setId(key)
			.strength(strength)
			.noOcclusion()
			.sound(SoundType.METAL)

	private fun <T : Entity> registerEntityType(
		path: String,
		factory: (ResourceKey<EntityType<*>>) -> EntityType<T>,
	): EntityType<T> {
		val entityKey = ResourceKey.create(Registries.ENTITY_TYPE, id(path))
		return Registry.register(BuiltInRegistries.ENTITY_TYPE, entityKey, factory(entityKey))
	}
}
