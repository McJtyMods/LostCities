# Profile options

## Cavern spawn

`cavern` and `cavernspheres` landscapes place new players and players who respawn at world spawn at the saved underground position. A safe position has solid ground other than bedrock or magma and two air blocks for the player. Saved player positions and valid bed and respawn anchor positions still apply.

`spawnCheckAttempts` defaults to 20,000 chunks and accepts values from 1 to 1,000,000. The initial search honors profile rules such as `spawnSphere` and forced building spawns. If that search runs out of attempts, cavern landscapes search nearby columns for safe ground without those restrictions. A world spawn that becomes unsafe also uses this nearby search.

If no natural location works, Lost Cities builds a small cobblestone shelter underground. The shelter search skips bedrock and blocks with stored data. The chosen position becomes world spawn for later players. If the surrounding terrain or world border prevents placing a shelter, Lost Cities reports a spawn error.

## Sphere spawn

For `spheres` and `space` landscapes, `spawnSphere: "<in>"` requires dry, solid ground and two blocks of air inside the glass shell. New players and players who respawn at world spawn use that exact position. Saved player positions and valid beds or respawn anchors still apply. If the saved world spawn lies within the horizontal footprint of a sphere and becomes unsafe, Lost Cities searches nearby columns for a safe position inside that sphere and updates the world spawn.

## Minimum city height

`cities.cityMinHeight` sets the lowest terrain height that can qualify for city generation. It accepts values from -1024 to 2048 and defaults to 50. The built-in `cavern` profile uses 40, which matches its fallback ground level when the height check encounters the cave roof.

## Flooded cities

When the sea is above `groundLevel`, lowering terrain inside a city or along its edge fills the cleared space with `liquidBlock` up to the water surface unless `avoidWater` is enabled. Clearing terrain above roofs and generating ruins also preserve the waterline. The `atlantis` profile sets `seaLevel` to 89, so water reaches Y=89. The default `seaLevel` of -1 uses the world generator's water surface.

In newly generated flooded cities, clearing space for an elevated building starts at its lowest floor. The foundation between the waterline and that floor stays in place. In normal terrain the exterior border extends at least to the waterline even along a steep shore. Existing chunks keep their saved blocks.
