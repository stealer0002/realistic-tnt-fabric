package dev.realistictnt.port;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.server.level.ServerLevel;

@FunctionalInterface
public interface WaveEvent {
    Event<WaveEvent> EVENT = EventFactory.createArrayBacked(WaveEvent.class,
        listeners -> (level, x, y, z, radius) -> {
            for (WaveEvent listener : listeners) listener.onWave(level, x, y, z, radius);
        });

    void onWave(ServerLevel level, double x, double y, double z, float radius);
}
