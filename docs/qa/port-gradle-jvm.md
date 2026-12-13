# Gradle exits before compiling on JDK 21

At 9d54a2c, .github/workflows/build.yml:20 selected only Java 21.
With only JDK 21 available, run `./gradlew help`. Loom 1.19.4 (build.gradle:2)
requires a Java 25 Gradle JVM, even when targeting Minecraft 1.21.1.

Use JDK 25 as JAVA_HOME and a JDK 21 toolchain (JAVA_HOME_21_X64 or a
Gradle-discoverable installation). Run `./gradlew --no-configuration-cache build runGameTest`.
Accept when Gradle resolves Loom, mod classes target major 65, and Fabric reports
Java 21 on the dedicated test server.
