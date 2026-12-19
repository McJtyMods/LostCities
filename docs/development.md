# Development setup

Lost Cities targets Minecraft 26.3 with Fabric Loader and Java 25. The Gradle
wrapper uses Gradle 9.6.0. Its checked-in
`gradle/gradle-daemon-jvm.properties` requires Java 25 for the Gradle daemon,
even when the wrapper is launched from a Java 17 shell. Gradle detects a local
Java 25 installation or provisions one through the Foojay resolver, then uses
the same Java version for the compiler toolchain.

IntelliJ game run configurations must also use Java 25. Set the Project SDK to
Java 25 before launching a generated run configuration. The Gradle JVM itself
is selected by the daemon criteria file when the IDE delegates to Gradle.

When changing the project's `java_version`, regenerate and commit the daemon
criteria file with:

```bash
./gradlew updateDaemonJvm
```

When included in the workspace, Lost Cities configures `updateDaemonJvm`
only if the task exists; Gradle creates it on the root project. To check
the combined workspace configuration, run `./gradlew help` from the workspace root
with Java 25. The access-widener path in `fabric.mod.json` uses the literal
`META-INF/lostcities.accesswidener` because Loom reads it before resource
placeholders are expanded.

Use the wrapper for normal checks:

```bash
./gradlew compileJava
./gradlew build
```

Fabric Loom defines `client`, `server`, and `datagen` run configurations. Run
data generation with:

```bash
./gradlew runDatagen
```

Generated tags are written to `src/generated/resources`, which is included in
the main resource source set. Do not edit build output or Loom's generated run
directories as source.

The build uses official Minecraft names, Fabric Loader, Fabric API, and Forge
Config API Port. The latter keeps the existing `ModConfigSpec` definitions and
the `config/lostcities/*.toml` file format compatible. NeoForge access
transformers are represented by `META-INF/lostcities.accesswidener`.

## Publishing

The Mod Publisher integration retains the release workflow used by the
NeoForge project:

```bash
./gradlew publishMod
```

It publishes the Fabric `jar` artifact to the configured CurseForge and
Modrinth projects, labels it for the Fabric loader, and declares Fabric API and
Forge Config API Port as required dependencies. Supply `CURSEFORGE_TOKEN` (or
`CURSE_TOKEN`) and/or `MODRINTH_TOKEN` for the destinations to enable. Do not
invoke the task merely to verify configuration; use `./gradlew help --task
publishMod` instead.

Lost Cities' world-level caches use Minecraft's global `SavedDataStorage` with
namespaced `SavedDataType` identifiers. New saved data is written below the
world data directory in the `lostcities` namespace.

Shared publishing helpers come from the integrated workspace, sibling
`../Multi_fabric/gradletools.gradle`, nested parent, or the remote
`26.3_fabric` script. No local `gradletools.gradle` copy is required.

## Parallel world generation

Each `HierarchicalStreetPlanner` caches up to 4,096 immutable layouts. Chunks
in the same primary road candidate cell share a layout. The planner checks both
cell coordinates on every lookup, so a collision or concurrent replacement can
only cause a recalculation. The seed, dimension and settings belong to the
planner. The cache expires with it and never enters the world save.

`GlobalTodo` keeps a separate queue for each chunk, scoped to the level
instance. With `forceSaplingGrowth` enabled, the server checks the sapling's
chunk and its eight neighbors with `getChunkNow` before polling the queue.
This covers flower searches and tree placement across chunk borders. Waiting
chunks keep their work without using the `todoQueueSize` callback budget.
Each tick checks up to the larger of 64 chunks and `todoQueueSize`, resuming
where the last tick stopped.

A full chunk ticket keeps work pending for as long as generation takes.
If the sapling's own chunk goes without a full ticket for 200 ticks, the
queue expires and the sapling can grow naturally. Adding work and removing
queues are atomic per chunk. Growth runs outside the map operations.
