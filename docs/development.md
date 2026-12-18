# Development setup

This branch targets Minecraft 26.2 with NeoForge and Java 25. Set `JAVA_HOME` to a Java 25 installation and use the Gradle wrapper.

From the multiworkspace root, run `./gradlew :LostCities:build`. From the Lost Cities checkout, run `./gradlew build`.

The build uses the workspace root's `gradletools.gradle` when included in a multiworkspace. Standalone checkouts also support the sibling `../Multi_neo/gradletools.gradle`, the parent script in a nested checkout, and a local script. If no local script is available, the fallback is the `26.2_neo` branch of MultiWorkspace. Keep the fallback on the matching Minecraft branch: the `1.21_neo` script supplies an incompatible classpath and causes missing classes such as `net.minecraft.resources.Identifier`.

After changing build configuration, reload the Gradle project in IntelliJ to refresh dependencies and generated run configurations. Use the workspace client run to check Lost Cities world creation with the default profile and confirm the configuration screen opens. Compilation does not replace visual testing in Minecraft.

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
