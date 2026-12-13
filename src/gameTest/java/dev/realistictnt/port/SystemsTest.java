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
}
