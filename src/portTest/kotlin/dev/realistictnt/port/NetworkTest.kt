package dev.realistictnt.port

import io.netty.buffer.Unpooled
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.test.*

class NetworkTest {
    @Test fun roundTrip() {
        val player = UUID.randomUUID()
        val server = Receipts()
        val wave = Wave(UUID.randomUUID(), Vec3(-4.25, 62.5, 170.125), 4f)
        val wire = FriendlyByteBuf(Unpooled.buffer())
        try {
            server.sent(player, wave.id)
            Wave.CODEC.encode(wire, wave)
            val received = Wave.CODEC.decode(wire)
            assertEquals(wave, received)
            assertEquals(0, wire.readableBytes())
            Receipt.CODEC.encode(wire, Receipt(received.id))
            val reply = Receipt.CODEC.decode(wire)
            assertEquals(0, wire.readableBytes())
            assertFalse(server.accept(UUID.randomUUID(), reply.id))
            assertTrue(server.accept(player, reply.id))
            assertFalse(server.accept(player, reply.id))
        } finally {
            wire.release()
        }
    }

    @Test fun boundedAndClearedOnDisconnect() {
        val server = Receipts()
        val player = UUID.randomUUID()
        val first = UUID.randomUUID()
        server.sent(player, first)
        repeat(64) { server.sent(player, UUID.randomUUID()) }
        assertFalse(server.accept(player, first))
        server.sent(player, first)
        server.clear(player)
        assertFalse(server.accept(player, first))
    }
}
