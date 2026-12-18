# Development setup

The `26.4_fabric` branch targets Minecraft 26.4 on Fabric. Use Java 25 with
Gradle 9.8.0 and Loom 1.19.7. Check out this branch in `LostCities/` inside
the matching MultiWorkspace. Open the root `build.gradle` in IntelliJ, set
the Gradle user home to the workspace's `.gradle-user-home` directory and
reload Gradle. Use `./gradlew :workspace:ideaSyncTask` to generate the combined **Client** and **Server** run configurations.

From the workspace root, build both jars and launch the included mods together.

```sh
./gradlew :LostCities:build :LostCities:apiJar :workspace:classes
./gradlew :workspace:runClient
```

For a standalone build from the nested Lost Cities checkout, use
`./gradlew --gradle-user-home ../.gradle-user-home build apiJar`. Both build
modes write the mod and API jars to `LostCities/build/libs/`.

The build loads the first available shared script in this order.

1. The file specified by `-Pgradletools_path=<path>`
2. The integrated workspace's root `gradletools.gradle`
3. The parent `../gradletools.gradle`
4. The legacy sibling `../Multi_fabric/gradletools.gradle`
5. A standalone `gradletools.gradle` in the mod checkout
6. [MultiWorkspace's 26.4_fabric script](https://raw.githubusercontent.com/McJtyMods/MultiWorkspace/26.4_fabric/gradletools.gradle)

Run `./gradlew :LostCities:runDatagen` from the workspace root to regenerate
the block tags in `src/generated/resources`. To check the client, open
**Create New World → More → Cities**, select `onlycities`, then choose
**Customize** and cycle to **Transport**. Check the preview and create the
world. Verify buildings, streets and `/lostcities stats` after joining.

Loom reads the literal `META-INF/lostcities.accesswidener` path in
`fabric.mod.json` before resource expansion. The shared script supplies
Minecraft, Fabric Loader, Fabric API and Forge Config API Port versions.

The standalone wrapper uses `gradle/gradle-daemon-jvm.properties` to select
or provision a Java 25 daemon. If `java_version` changes, regenerate that
file with `./gradlew --gradle-user-home ../.gradle-user-home updateDaemonJvm`.
Gradle creates this task only on the root project.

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
