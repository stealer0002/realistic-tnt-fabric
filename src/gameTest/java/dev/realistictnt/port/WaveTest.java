package dev.realistictnt.port;

import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.world.phys.Vec3;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

public class WaveTest implements FabricGameTest {
    @GameTest(template = EMPTY_STRUCTURE)
    public void oneExplosion(GameTestHelper helper) {
        var level = helper.getLevel();
        var target = helper.spawn(EntityType.IRON_GOLEM, 3, 2, 3);
        var origin = target.position().add(1, 0.5, 0);
        int[] events = new int[2];
        WaveEvent.EVENT.register((world, x, y, z, radius) -> {
            if (world == level && origin.distanceToSqr(x, y, z) < 0.001) events[0]++;
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (entity == target && source.is(DamageTypeTags.IS_EXPLOSION)) events[1]++;
            return true;
        });
        level.explode(null, origin.x, origin.y, origin.z, 2f, Level.ExplosionInteraction.NONE);
        helper.assertTrue(events[0] == 1, "Wave events: " + events[0]);
        helper.assertTrue(events[1] == 1 && target.getHealth() < target.getMaxHealth(),
            "Explosion damage events: " + events[1]);
        helper.succeed();
    }

    @GameTest(template = EMPTY_STRUCTURE)
    public void playPacketRoundTrip(GameTestHelper helper) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        var sent = new Wave(UUID.randomUUID(), new Vec3(-18.5, 64, 450.25), 4f);
        var player = UUID.randomUUID();
        var receipts = new Receipts();
        receipts.sent(player, sent.getId());
        try {
            var outbound = ClientboundCustomPayloadPacket.GAMEPLAY_STREAM_CODEC;
            outbound.encode(buffer, new ClientboundCustomPayloadPacket(sent));
            var received = (Wave) outbound.decode(buffer).payload();
            helper.assertTrue(sent.equals(received) && !buffer.isReadable(), "Incorrect play S2C payload");
            var inbound = ServerboundCustomPayloadPacket.STREAM_CODEC;
            inbound.encode(buffer, new ServerboundCustomPayloadPacket(new Receipt(received.getId())));
            var receipt = (Receipt) inbound.decode(buffer).payload();
            helper.assertTrue(receipts.accept(player, receipt.getId()) && !buffer.isReadable(),
                "Incorrect play C2S receipt");
            helper.succeed();
        } finally {
            buffer.release();
        }
    }
}
