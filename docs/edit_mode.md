# Editing generated parts

Enable **Edit mode** in the Lost Cities customization screen when creating the world. The editing commands need chunks generated with update tracking. Older chunks may still have `/lostcities listparts` information. The editing commands require a chunk that has a recorded generation snapshot.

1. Change blocks or their block-entity data inside one or more generated parts in a loaded chunk. For example, place and configure a SignTastic sign, edit the text on an existing sign, or fill a furnace.
2. Stand in the chunk and run `/lostcities update` with operator permission. The command uses the execution position, so `/execute positioned <x> <y> <z> run lostcities update` also works. The height of the execution position does not limit the scan.
3. Run `/lostcities refreshworld` to preview the current files in all loaded edit-mode chunks across dimensions. Explore or load other chunks and run the command again to preview those copies too.
4. Repeat the edit, update, and refresh cycle. Copy `lostcities-updates/data/` from the Minecraft game directory or dedicated server root into your datapack when ready. Each replacement keeps the original asset ID, including source parts from other datapacks. `example:roads/crossing` is saved as `data/example/lostcities/parts/roads/crossing.json`. Start a world with the datapack enabled to check the replacements in newly generated chunks.

The command compares block states and saved block-entity data with a snapshot from generation. It covers part assets used for building floors and facades, streets, parks, highways, railways, bridges, scattered features, and support parts. If parts overlap, a block edit belongs to the last part to write that block. A transparent cell can receive an addition when no part wrote there. Edits to blocks overwritten by procedural construction, such as a bridge support made from a single material, and edits outside part cells are outside the export. Free-standing entities are outside the export. Natural changes after the snapshot, including changes to container contents, can appear alongside manual edits.

The export preserves the original dimensions, metadata, and untouched palette symbols. It reuses palette symbols that match the edited state and block-entity data in that placement. If an exact mapping needs a new symbol, the command adds it to the part's local palette. This includes an edited state that is otherwise available only as one of several random outcomes, and signs with the same block state but different text. The palette entry stores the block-entity data in `tag`, which accepts a JSON object or an SNBT string to preserve exact NBT types. Every generated block using the entry receives its own copy of the data. When the source part uses `refpalette`, an export that needs new entries includes the referenced entries in its inline palette so the replacement can be loaded by the current asset format.

Edits to different cells of a repeated template can go into one replacement. When different copies change the same template cell in different ways, the command writes alternatives under `variants/edit-*/<number>/data/`. Copy the chosen alternative's `data/` tree into `lostcities-updates/` to activate it. The editor also reads earlier `update-*/data/` exports. When a part has several earlier exports, it uses the most recently modified file. A file under `lostcities-updates/data/` takes precedence. To include an earlier export in the finished datapack, copy its selected file into that tree before packaging.

## Refresh and revert

`/lostcities refreshworld` previews block states and literal block-entity data from the replacement files. It keeps generated blocks and unsaved edits at positions whose preview stays the same. The preview is saved in the chunk so a subsequent `/lostcities update` detects new edits, including after a server restart. Files with the same template dimensions can change slices and palette mappings, including weighted entries. The preview uses a stable choice for each position. Procedural generation settings and special palette hooks for spawners and loot run when the datapack generates a chunk.

`/lostcities revert` restores the recorded part blocks in the chunk at the execution position, including unsaved edits there. It moves active JSON files for those part IDs into `lostcities-updates/archive/revert-*/`, preserving their paths. Templates are shared. Run `/lostcities refreshworld` afterward to remove the reverted part overrides from other loaded copies. To recover archived edits, copy the files from the archive back to their matching paths in `lostcities-updates/` and refresh again.

Earlier edit-mode chunks recorded only block states. For those chunks, the editor uses the original palette to recover authored block-entity data. Recovering the exact original contents of dynamically generated block entities requires a snapshot from this version.

## Edit a palette in chat

Look at a generated part block and run `/lostcities palette inspect`. Use `/lostcities palette inspect <x> <y> <z>` to select a cell by coordinates, including an empty cell. The inspector shows the part ID, its palette symbol, the current world block, and the states and weights in the active palette. On a rotated placement, the palette states use the template's orientation.

Click a chat action to fill the command bar. Each suggestion keeps the inspected dimension and coordinates. Complete the suggested arguments and press Enter.

- **Set** gives every use of that symbol in the part a single block state.
- **Add choice** adds another block state with a weight from 1 to 127. For example, `/lostcities palette add <x> <y> <z> minecraft:cracked_stone_bricks 32` gives cracked stone bricks 32 of 128 slots.
- **Weight** changes an existing choice's share. **Remove** drops that choice. Both redistribute the remaining slots among the other choices.
- **Split cell** gives the selected template cell its own symbol and block state. This works for empty cells and applies to that cell in each copy of the template.

Palette commands accept block IDs and properties, such as `minecraft:oak_stairs[facing=north]`. Symbols with loot, spawner, torch, or block-entity hooks keep their setup and accept states of their existing blocks. Split a cell to give it an independent material. Edits live in the part's local palette in `lostcities-updates/data/`, including overrides of inherited symbols. Earlier edits to other symbols and cells carry forward into the same replacement file.

Run `/lostcities refreshworld` or use the suggested **Refresh world** command to preview the saved edits. The normal edit workflow still uses `/lostcities revert` to archive a part's override. To edit the JSON by hand, use a `blocks` array with `random` weights totaling 128, such as `"blocks": [{"block":"minecraft:stone_bricks","random":96},{"block":"minecraft:cracked_stone_bricks","random":32}]`.

## Edit a shared palette

When a named palette supplies the inspected symbol, **Edit shared palette** opens a second inspector that shows the exact palette ID. You can also use `/lostcities palette shared inspect <x> <y> <z>`. Use the same **Set**, **Add choice**, **Weight**, and **Remove** actions to edit the shared entry. The suggested commands include the palette ID and symbol so an old suggestion cannot change a different entry if you edit the part in the meantime.

Shared edits are saved under `lostcities-updates/data/<namespace>/lostcities/palettes/`. After `/lostcities refreshworld`, loaded parts that inherit the entry show the new material. Each chunk uses its selected city-style palettes, with building and part overrides applied in generation order. Inline entries belong to their building or part, and named palette references can be edited through the shared inspector. The preview covers recorded part cells. The finished datapack also supplies the new palette to procedural generation.

`/lostcities revert` continues to archive part files for the current chunk. To undo a shared palette replacement, move its JSON out of the active `data/` tree and run `/lostcities refreshworld` again.
