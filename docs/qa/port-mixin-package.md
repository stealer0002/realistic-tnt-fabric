# Dedicated server rejects regular classes in the mixin package

At 2163e54, src/port/resources/realistic_tnt.port.mixins.json:3 claims the entire port package.
Running `./gradlew runGameTest` throws IllegalClassLoadError for WaveTest before the server starts.
Only put injections under port.mixin. Acceptance requires a dedicated server startup and
one successful oneExplosion test with one wave and one damage event.
