package dev.realistictnt.port

import net.fabricmc.fabric.api.event.EventFactory
import net.minecraft.server.level.ServerLevel

fun interface WaveEvent {
    fun onWave(level: ServerLevel, x: Double, y: Double, z: Double, radius: Float)

    companion object {
        @JvmField val EVENT = EventFactory.createArrayBacked(WaveEvent::class.java) { listeners ->
            WaveEvent { level, x, y, z, radius ->
                for (listener in listeners) listener.onWave(level, x, y, z, radius)
            }
        }
    }
}
