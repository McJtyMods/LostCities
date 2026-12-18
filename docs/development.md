# Development setup

The `26.4_neo` branch targets Minecraft 26.4 on NeoForge. Use Java 25 with
Gradle 9.2.1 and NeoGradle 7.1.39. Check out this branch in `LostCities/` inside
the matching MultiWorkspace. Open the root `build.gradle` in IntelliJ, set
the Gradle user home to the workspace's `.gradle-user-home` directory and
reload Gradle. Select **Workspace: Client** to launch the combined development client.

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
4. The legacy sibling `../Multi_neo/gradletools.gradle`
5. A standalone `gradletools.gradle` in the mod checkout
6. [MultiWorkspace's 26.4_neo script](https://raw.githubusercontent.com/McJtyMods/MultiWorkspace/26.4_neo/gradletools.gradle)

Run `./gradlew :LostCities:runServerData` from the workspace root to regenerate
the block tags in `src/generated/resources`. To check the client, open
**Create New World → More → Cities**, select `onlycities`, then choose
**Customize** and cycle to **Transport**. Check the preview and create the
world. Verify buildings, streets and `/lostcities stats` after joining.

The shared script supplies the Minecraft, NeoForge and loader version ranges.
Gradle expands these ranges and the mod version in `neoforge.mods.toml` so
the workspace and packaged jar use identical metadata.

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
