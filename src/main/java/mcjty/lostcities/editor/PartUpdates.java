package mcjty.lostcities.editor;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import mcjty.lostcities.setup.CustomRegistries;
import mcjty.lostcities.worldgen.lost.regassets.BuildingPartRE;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/** Files that can be previewed in edit-mode chunks and copied into a datapack. */
public final class PartUpdates {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public record Archive(Path directory, int files) {
    }

    private final Path root;
    private final List<Path> oldExports;

    private PartUpdates(Path root, List<Path> oldExports) {
        this.root = root;
        this.oldExports = oldExports;
    }

    public static PartUpdates open() throws IOException {
        Path root = FMLPaths.GAMEDIR.get().resolve("lostcities-updates");
        if (Files.notExists(root)) {
            return new PartUpdates(root, List.of());
        }
        try (Stream<Path> entries = Files.list(root)) {
            return new PartUpdates(root, entries.filter(p -> p.getFileName().toString().startsWith("update-"))
                    .filter(Files::isDirectory).sorted().toList());
        }
    }

    public Path root() {
        return root;
    }

    public BuildingPartRE read(ResourceLocation id) throws IOException {
        Path asset = assetPath(id);
        Path path = root.resolve(asset);
        if (Files.notExists(path)) {
            path = latestExport(asset);
        }
        if (path == null) {
            return null;
        }
        try (var reader = Files.newBufferedReader(path)) {
            BuildingPartRE part = BuildingPartRE.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseReader(reader))
                    .getOrThrow(false, error -> { throw new IllegalArgumentException(error); });
            return part.setRegistryName(id);
        } catch (RuntimeException e) {
            throw new IOException("Invalid part in " + root.relativize(path) + ": " + e.getMessage(), e);
        }
    }

    private Path latestExport(Path asset) throws IOException {
        Path latest = null;
        FileTime time = null;
        for (Path export : oldExports) {
            Path file = export.resolve(asset);
            if (Files.isRegularFile(file)) {
                FileTime modified = Files.getLastModifiedTime(file);
                if (time == null || modified.compareTo(time) >= 0) {
                    latest = file;
                    time = modified;
                }
            }
        }
        return latest;
    }

    public void write(ResourceLocation id, BuildingPartRE part) throws IOException {
        writePart(root.resolve(assetPath(id)), part);
    }

    public Path writeAlternatives(ResourceLocation id, List<BuildingPartRE> parts) throws IOException {
        Path directory = Files.createTempDirectory(Files.createDirectories(root.resolve("variants")), "edit-");
        Path asset = assetPath(id);
        for (int i = 0; i < parts.size(); i++) {
            writePart(directory.resolve(Integer.toString(i + 1)).resolve(asset), parts.get(i));
        }
        return directory;
    }

    public Archive archive(Collection<ResourceLocation> parts) throws IOException {
        Set<Path> files = new LinkedHashSet<>();
        for (ResourceLocation part : parts) {
            Path asset = assetPath(part);
            Path canonical = root.resolve(asset);
            if (Files.isRegularFile(canonical)) {
                files.add(canonical);
            }
            for (Path export : oldExports) {
                Path file = export.resolve(asset);
                if (Files.isRegularFile(file)) {
                    files.add(file);
                }
            }
        }
        if (files.isEmpty()) {
            return new Archive(null, 0);
        }

        Path directory = Files.createTempDirectory(Files.createDirectories(root.resolve("archive")), "revert-");
        List<Path> moved = new ArrayList<>();
        try {
            for (Path file : files) {
                Path destination = directory.resolve(root.relativize(file));
                Files.createDirectories(destination.getParent());
                Files.move(file, destination);
                moved.add(file);
            }
        } catch (IOException e) {
            for (Path file : moved) {
                try {
                    Files.move(directory.resolve(root.relativize(file)), file);
                } catch (IOException rollback) {
                    e.addSuppressed(rollback);
                }
            }
            throw e;
        }
        return new Archive(directory, moved.size());
    }

    private static Path assetPath(ResourceLocation id) {
        String path = id.getPath();
        for (String segment : path.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("invalid datapack resource path");
            }
        }
        if (id.getNamespace().equals(".") || id.getNamespace().equals("..")) {
            throw new IllegalArgumentException("invalid datapack namespace");
        }
        ResourceLocation registry = CustomRegistries.PART_REGISTRY_KEY.location();
        return Path.of("data", id.getNamespace(), registry.getNamespace(), registry.getPath(), path + ".json");
    }

    private static void writePart(Path file, BuildingPartRE part) throws IOException {
        var json = BuildingPartRE.CODEC.encodeStart(JsonOps.INSTANCE, part).result()
                .orElseThrow(() -> new IllegalStateException("part could not be encoded"));
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), "part-", ".tmp");
        try {
            Files.writeString(temporary, GSON.toJson(json) + System.lineSeparator());
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
