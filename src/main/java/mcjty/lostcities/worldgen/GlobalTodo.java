package mcjty.lostcities.worldgen;

import com.google.common.collect.MapMaker;
import mcjty.lostcities.setup.Config;
import mcjty.lostcities.varia.TodoQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

import java.util.Collections;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Consumer;

public class GlobalTodo {

    // A replacement level can reuse the same dimension ID. Never carry deferred growth into it.
    private static final ConcurrentMap<Level, GlobalTodo> INSTANCES = new MapMaker().weakKeys().makeMap();
    private static final int UNTICKETED_GRACE_TICKS = 200;
    private static final int MIN_CHUNK_CHECKS = 64;

    private static final class ChunkTodos {
        private final TodoQueue<Consumer<ServerLevel>> tasks = new TodoQueue<>();
        private volatile long unticketedSince = -1;
    }

    private final Map<ChunkPos, ChunkTodos> todoQueues = new ConcurrentHashMap<>();
    // Only the level tick advances this cursor. Resume next tick so waiting chunks cannot starve ready ones.
    private Iterator<Map.Entry<ChunkPos, ChunkTodos>> pending = Collections.emptyIterator();

    public static GlobalTodo get(Level world) {
        return INSTANCES.computeIfAbsent(world, key -> new GlobalTodo());
    }

    public void addTodo(BlockPos pos, Consumer<ServerLevel> code) {
        ChunkPos chunkPos = ChunkPos.containing(pos);
        todoQueues.compute(chunkPos, (key, existing) -> {
            ChunkTodos queue = existing == null ? new ChunkTodos() : existing;
            queue.unticketedSince = -1;
            queue.tasks.add(pos, code);
            return queue;
        });
    }

    public void executeAndClearTodo(ServerLevel level) {
        if (todoQueues.isEmpty()) {
            return;
        }
        if (!pending.hasNext()) {
            pending = todoQueues.entrySet().iterator();
        }
        ServerChunkCache chunks = level.getChunkSource();
        int remaining = Config.TODO_QUEUE_SIZE.get();
        int checks = Math.max(MIN_CHUNK_CHECKS, remaining);
        while (remaining > 0 && checks-- > 0 && pending.hasNext()) {
            Map.Entry<ChunkPos, ChunkTodos> entry = pending.next();
            ChunkPos pos = entry.getKey();
            ChunkTodos queue = entry.getValue();

            // A FULL ticket only means the chunk was requested. Abandoned generation may never get one.
            if (!chunks.hasChunk(pos.x(), pos.z())) {
                expireUnticketed(pos, level.getGameTime());
                continue;
            }
            queue.unticketedSince = -1;
            if (!isTreeAreaReady(chunks, pos)) {
                continue;
            }

            // Poll only after the whole area is ready. Never run tree growth inside a map operation.
            remaining -= queue.tasks.forEach(remaining, (blockPos, code) -> code.accept(level));
            if (queue.tasks.isEmpty()) {
                todoQueues.computeIfPresent(pos, (key, current) -> current.tasks.isEmpty() ? null : current);
            }
        }
    }

    private void expireUnticketed(ChunkPos pos, long now) {
        // Serialize expiry with addTodo so a new submission gets its own grace period.
        todoQueues.computeIfPresent(pos, (key, queue) -> {
            if (queue.unticketedSince < 0) {
                queue.unticketedSince = now;
            }
            return now - queue.unticketedSince >= UNTICKETED_GRACE_TICKS ? null : queue;
        });
    }

    private static boolean isTreeAreaReady(ServerChunkCache chunks, ChunkPos pos) {
        // Flower scans and tree placement can cross chunk borders, including diagonals.
        for (int x = pos.x() - 1; x <= pos.x() + 1; x++) {
            for (int z = pos.z() - 1; z <= pos.z() + 1; z++) {
                if (chunks.getChunkNow(x, z) == null) {
                    return false;
                }
            }
        }
        return true;
    }
}
