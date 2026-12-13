package dev.realistictnt.port;

import dev.realistictnt.*;
import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

public class SystemsTest implements FabricGameTest {
    @GameTest(template = EMPTY_STRUCTURE)
    public void equipment(GameTestHelper helper) {
        var meter = new ItemStack(ModContent.INSTANCE.getDOSIMETER());
        var tag = new CompoundTag();
        tag.putInt("other", 42);
        meter.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        DosimeterItem.Companion.setDose(meter, 0.75);
        helper.assertTrue(DosimeterItem.Companion.doseOf(meter.copy()) == 0.75, "Dose lost on copy");
        DosimeterItem.Companion.setDose(meter, 0);
        helper.assertTrue(meter.get(DataComponents.CUSTOM_DATA).copyTag().getInt("other") == 42, "Unrelated data lost");
        var geiger = new ItemStack(ModContent.INSTANCE.getGEIGER_COUNTER());
        GeigerCounterItem.Companion.setAlarm(geiger, 2);
        helper.assertTrue(GeigerCounterItem.Companion.alarmOf(geiger.copy()) == 2, "Alarm lost on copy");
        helper.succeed();
    }

    @GameTest(template = EMPTY_STRUCTURE)
    public void environmentSave(GameTestHelper helper) {
        var winter = new NuclearWinterData(0.75f, 0.25f);
        var tag = winter.save(new CompoundTag(), helper.getLevel().registryAccess());
        var copy = NuclearWinterData.Companion.getCODEC().parse(NbtOps.INSTANCE, tag).getOrThrow();
        helper.assertTrue(copy.getIntensity() == 0.75f && copy.getPending() == 0.25f, "Winter save");
        var fallout = new FalloutData();
        fallout.getField().setNextId(37);
        var saved = fallout.save(new CompoundTag(), helper.getLevel().registryAccess());
        var restored = FalloutData.Companion.getCODEC().parse(NbtOps.INSTANCE, saved).getOrThrow();
        helper.assertTrue(restored.getField().getNextId() == 37, "Fallout save");
        helper.succeed();
    }

    @GameTest(template = EMPTY_STRUCTURE, timeoutTicks = 200)
    public void craterAndGlass(GameTestHelper helper) {
        var level = helper.getLevel();
        var base = helper.absolutePos(new BlockPos(2, 2, 2)).above(50);
        var window = base.east(14);
        var high = base.above(60);
        for (var p : new BlockPos[]{base, high}) {
            level.setBlock(p, Blocks.BEDROCK.defaultBlockState(), 2);
            for (int i = 1; i <= 3; i++) level.setBlock(p.above(i), Blocks.DIRT.defaultBlockState(), 2);
        }
        level.setBlock(window, Blocks.GLASS.defaultBlockState(), 2);
        Blasts.start(level, Vec3.atCenterOf(base.above(4)), 8f, false);
        Blasts.start(level, Vec3.atCenterOf(high.above(6)), 8f, true);
        helper.succeedWhen(() -> {
            helper.assertTrue(level.getBlockState(base).is(Blocks.BEDROCK), "Bedrock changed");
            helper.assertTrue(level.getBlockState(base.above()).isAir(), "Ground crater missed bottom dirt");
            helper.assertTrue(level.getBlockState(high.above()).is(Blocks.DIRT), "Airburst cut too deep");
            helper.assertTrue(level.getBlockState(high.above(2)).isAir(), "Airburst missed second layer");
            helper.assertTrue(level.getBlockState(window).isAir(), "Window outside crater did not break");
        });
    }

    @GameTest(template = EMPTY_STRUCTURE, timeoutTicks = 200)
    public void waveFromDeepWater(GameTestHelper helper) {
        var level = helper.getLevel();
        var center = helper.absolutePos(new BlockPos(3, 2, 3)).above(185);
        // Keep the test pool above other fixtures. The first sampling ring for 16 TNT is ~6.8 blocks.
        var pool = new java.util.HashSet<BlockPos>();
        for (int i = 0; i < 72; i++) {
            double theta = (i + 0.5) * 2 * Math.PI / 72 - Math.PI;
            double r = 4.5 * Math.cbrt(16) * 0.6;
            var p = BlockPos.containing(center.getX() + 0.5 + Math.cos(theta) * r,
                center.getY(), center.getZ() + 0.5 + Math.sin(theta) * r);
            for (int y = 0; y < 4; y++) pool.add(p.below(y));
        }
        for (var p : pool) level.setBlock(p, Blocks.WATER.defaultBlockState(), 18);
        Blasts.start(level, Vec3.atCenterOf(center), 16f, false);
        helper.assertTrue(TsunamiEngine.INSTANCE.hasPendingWork(level), "No wave after sampling deep water");
        for (var p : pool) level.setBlock(p, Blocks.AIR.defaultBlockState(), 18);
        helper.runAfterDelay(3, helper::succeed);
    }

    @GameTest(template = EMPTY_STRUCTURE, timeoutTicks = 160)
    public void valuedTnt(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(2, 2, 2)).above(240);
        var block = ModContent.INSTANCE.getVALUED_BLOCKS().get(0);
        level.setBlock(pos, block.defaultBlockState(), 2);
        net.minecraft.world.level.block.TntBlock.explode(level, pos);
        level.removeBlock(pos, false);
        var primed = level.getEntitiesOfClass(net.minecraft.world.entity.item.PrimedTnt.class,
            new net.minecraft.world.phys.AABB(pos).inflate(1));
        helper.assertTrue(primed.size() == 1, "Expected one primed TNT");
        var tnt = primed.getFirst();
        helper.assertTrue(Long.valueOf(2L).equals(tnt.getAttached(ModAttachments.WORTH)), "x2 lost its worth");
        // A native 1.21.1 block_state can survive when the Fabric attachment is missing.
        tnt.removeAttached(ModAttachments.WORTH);
        var saved = tnt.saveWithoutId(new CompoundTag());
        tnt.discard();
        var restored = new net.minecraft.world.entity.item.PrimedTnt(
            net.minecraft.world.entity.EntityType.TNT, level);
        restored.load(saved);
        restored.setUUID(java.util.UUID.randomUUID());
        helper.assertTrue(restored.getBlockState().is(block), "Native TNT block_state failed to load");
        helper.assertTrue(level.addFreshEntity(restored), "Failed to reload primed TNT");
        level.setBlock(pos.east(), block.defaultBlockState(), 2);
        int[] waves = new int[1];
        WaveEvent.EVENT.register((world, x, y, z, power) -> {
            if (world == level && Math.abs(y - pos.getY()) < 2 && Math.abs(power - 4 * Math.cbrt(4)) < 0.001)
                waves[0]++;
        });
        restored.setFuse(1);
        helper.runAfterDelay(6, () -> {
            helper.assertTrue(waves[0] == 1, "Two x2 blocks must give one wave of mass 4");
            helper.assertTrue(level.getBlockState(pos.east()).isAir(), "Folded block was left behind");
            helper.succeed();
        });
    }

    @GameTest(template = EMPTY_STRUCTURE)
    public void valuedFireProperties(GameTestHelper helper) {
        var registry = net.fabricmc.fabric.api.registry.FlammableBlockRegistry.getDefaultInstance();
        for (var block : ModContent.INSTANCE.getVALUED_BLOCKS()) {
            var entry = registry.get(block);
            helper.assertTrue(entry != null && entry.getBurnChance() == 15 && entry.getSpreadChance() == 100,
                "Missing native TNT fire properties for " + block);
        }
        helper.succeed();
    }

    @GameTest(template = EMPTY_STRUCTURE)
    public void links(GameTestHelper helper) {
        var stack = new ItemStack(ModContent.INSTANCE.getDETONATOR());
        var links = DetonatorItem.Companion.readLinks(stack);
        var pos = new dev.realistictnt.core.Int3(-237, 5, 82);
        links.toggle("minecraft:overworld", pos, 10000L);
        DetonatorItem.Companion.writeLinks(stack, links);
        helper.assertTrue(DetonatorItem.Companion.readLinks(stack.copy()).worthOf("minecraft:overworld", pos)
            == 10000L, "Lost detonator link or worth");
        helper.succeed();
    }

    @GameTest(template = EMPTY_STRUCTURE)
    public void notebookState(GameTestHelper helper) {
        var stack = new ItemStack(ModContent.INSTANCE.getTACTICAL_REMOTE());
        var state = TacticalRemoteItem.Companion.readState(stack).sanitized();
        var buf = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(),
            helper.getLevel().registryAccess());
        try {
            var codec = SaveTacticalRemotePayload.Companion.getCODEC();
            codec.encode(buf, new SaveTacticalRemotePayload(true, state));
            var decoded = codec.decode(buf);
            TacticalRemoteItem.Companion.writeState(stack, decoded.getState());
            helper.assertTrue(decoded.getOffHand() && !buf.isReadable(), "Notebook packet mismatch");
            helper.assertTrue(stack.has(DataComponents.CUSTOM_DATA) &&
                TacticalRemoteItem.Companion.readState(stack.copy()).equals(state), "Notebook lost its settings");
            helper.succeed();
        } finally {
            buf.release();
        }
    }

    @GameTest(template = EMPTY_STRUCTURE)
    public void assembly(GameTestHelper helper) {
        var player = helper.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        var table = helper.absolutePos(new BlockPos(1, 2, 1));
        helper.getLevel().setBlock(table, ModContent.INSTANCE.getBOMB_ASSEMBLY_TABLE().defaultBlockState(), 2);
        player.setPos(table.getX() + 1, table.getY(), table.getZ());
        var bag = player.getInventory();
        bag.add(new ItemStack(Blocks.IRON_BLOCK, 2));
        bag.add(new ItemStack(Blocks.REDSTONE_BLOCK, 2));
        bag.add(new ItemStack(net.minecraft.world.item.Items.COMPASS));
        var request = new AssembleOrdnancePayload(table, "tactical_remote");
        NotebookNetwork.INSTANCE.handleAssembleOrdnance(player, request);
        helper.assertTrue(bag.countItem(Blocks.IRON_BLOCK.asItem()) == 2, "Incomplete craft spent materials");
        bag.add(new ItemStack(ModContent.INSTANCE.getDETONATOR()));
        player.setPos(table.getX() + 7.5, table.getY(), table.getZ());
        NotebookNetwork.INSTANCE.handleAssembleOrdnance(player, request);
        helper.assertTrue(bag.countItem(Blocks.IRON_BLOCK.asItem()) == 2, "Out-of-reach craft spent materials");
        player.setPos(table.getX() + 1, table.getY(), table.getZ());
        NotebookNetwork.INSTANCE.handleAssembleOrdnance(player, request);
        helper.assertTrue(bag.countItem(ModContent.INSTANCE.getTACTICAL_REMOTE()) == 1, "Notebook missing");
        helper.assertTrue(bag.countItem(Blocks.IRON_BLOCK.asItem()) == 0, "Ingredients not consumed");
        helper.succeed();
    }

    @GameTest(template = EMPTY_STRUCTURE)
    public void damagedQueue(GameTestHelper helper) {
        var level = helper.getLevel();
        var entry = new Blasts.Job(level, new Vec3(32, 78, -24), 8f, false, 94L, 0.5f).snapshot();
        var records = new net.minecraft.nbt.ListTag();
        var missing = entry.copy();
        missing.remove("x");
        records.add(missing);
        var corrupt = entry.copy();
        corrupt.putDouble("front", Double.NEGATIVE_INFINITY);
        records.add(corrupt);
        var invalidMass = entry.copy();
        invalidMass.putFloat("mass", Float.MAX_VALUE);
        records.add(invalidMass);
        entry.putInt("throws", -1);
        entry.getCompound("waiting").putLongArray("12", new long[]{1, 0, 0, 0, 0});
        records.add(entry);
        var tag = new CompoundTag();
        tag.put("jobs", records);
        var restored = Blasts.Work.Companion.load(level, tag);
        helper.assertTrue(restored.getQueue().size() == 1, "Damaged records should be isolated");
        helper.assertTrue(restored.getQueue().get(0).getThrowsLeft() == 0, "Negative budget");
        helper.assertTrue(restored.getWaiting().isEmpty(), "Oversized chunk column mask");
        helper.succeed();
    }

    @GameTest(template = EMPTY_STRUCTURE)
    public void pendingChunks(GameTestHelper helper) {
        var level = helper.getLevel();
        var work = new Blasts.Work();
        var chunk = new net.minecraft.world.level.ChunkPos(-11, 7);
        var job = new Blasts.Job(level, new Vec3(-169, 75, 114), 8f, false, 42L, 0.75f);
        job.setFront(job.getReach());
        job.setQueued(false);
        var bits = new java.util.BitSet(256);
        bits.set(255);
        bits.set(0);
        work.getWaiting().put(chunk.toLong(), java.util.Map.of(job, bits));
        var tag = work.save(new CompoundTag(), level.registryAccess());
        var restored = Blasts.Work.Companion.load(level, tag);
        restored.claim(chunk);
        restored.claim(chunk);
        helper.assertTrue(restored.getQueue().size() == 1 && restored.getWaiting().isEmpty(), "Chunk replayed twice");
        var active = Blasts.Work.Companion.load(level, restored.save(new CompoundTag(), level.registryAccess()));
        var resumed = active.getQueue().get(0);
        helper.assertTrue(resumed.getColumns().size() == 2 && resumed.getState().getId() == 42L, "Lost wave identity or pending columns");
        helper.assertTrue(resumed.getColumns().get(0).getX() == -176 && resumed.getColumns().get(1).getZ() == 127, "Incorrect world coordinates");
        helper.succeed();
    }

    @GameTest(template = EMPTY_STRUCTURE)
    public void savedDataOnDisk(GameTestHelper helper) throws java.io.IOException {
        var folder = java.nio.file.Files.createTempDirectory(java.nio.file.Path.of("."), "rtnt-test-");
        var registries = helper.getLevel().registryAccess();
        var fixer = net.minecraft.util.datafix.DataFixers.getDataFixer();
        try {
            var first = new net.minecraft.world.level.storage.DimensionDataStorage(folder.toFile(), fixer, registries);
            var winter = new NuclearWinterData(0.875f, 0.125f);
            var fallout = new FalloutData();
            fallout.getField().setNextId(83);
            first.set("winter", winter);
            first.set("fallout", fallout);
            winter.setDirty();
            fallout.setDirty();
            first.save();
            var second = new net.minecraft.world.level.storage.DimensionDataStorage(folder.toFile(), fixer, registries);
            var restored = second.get(NuclearWinterData.Companion.getTYPE(), "winter");
            var field = second.get(FalloutData.Companion.getTYPE(), "fallout");
            helper.assertTrue(restored != null && restored.getIntensity() == 0.875f, "Winter reset after disk load");
            helper.assertTrue(field != null && field.getField().getNextId() == 83, "Fallout reset after disk load");
            helper.succeed();
        } finally {
            java.nio.file.Files.deleteIfExists(folder.resolve("winter.dat"));
            java.nio.file.Files.deleteIfExists(folder.resolve("fallout.dat"));
            java.nio.file.Files.deleteIfExists(folder);
        }
    }
}
