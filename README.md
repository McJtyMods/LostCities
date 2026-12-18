# LostCities

Developer documentation:

- [Asset system and custom expansions](https://mcjty.eu/docs/mods/lost-cities/asset_structure)
- [City generation](https://mcjty.eu/docs/mods/lost-cities/city_generation)
- [Profile options](https://mcjty.eu/docs/mods/lost-cities/profile_options)
- [Exporting edits to generated parts](docs/edit_mode.md)
- [Cavern spawn behavior](docs/profile_options.md#cavern-spawn)
- [Street layouts and deferred generation work](docs/development.md#parallel-world-generation)
- [World-generation thread safety](https://mcjty.eu/docs/mods/lost-cities/thread_safety)
- [Changelog](changelog.txt)

### Decoration palette warnings

Every character in a `stuff` asset's `column` must resolve in the chunk palette, including when a style randomly chooses between palette variants. To resolve a skipped-decoration warning in `latest.log`, use the asset ID and city style in the message to find the affected `stuff` definition and supply the missing mapping in the palettes used by that decoration. A part's local palette applies to the part itself.
