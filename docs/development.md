# Development setup

Use Java 25 and the Gradle wrapper for Minecraft 26.1.2 with NeoForge. Run `./gradlew :LostCities:build` from the workspace root, or `./gradlew build` from the Lost Cities checkout with the 26.1.2 NeoForge Gradle user home.

The build looks for `gradletools.gradle` in the workspace root, the legacy sibling `Multi_neo` checkout, the parent directory, and the mod checkout. It uses the MultiWorkspace `26.1.2_neo` branch if those scripts are unavailable.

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
