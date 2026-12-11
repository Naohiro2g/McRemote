package club.code2create.mcremote;

import org.bukkit.World;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * hello 応答の {@code world_constants} と {@code dimension_constants} を組み立てる
 * （00-hub/world-constants-facts_ja.md / wire-format-design §6.2 / DECISIONS 2026-12-09-04）。
 */
final class WorldConstants {
    private static final Terrain UNKNOWN_TERRAIN = new Terrain(null, null, null, null);
    private static final Map<String, Terrain> MODERN_TERRAIN = Map.of(
            "minecraft:overworld", new Terrain(63, 62, null, 192),
            "minecraft:the_nether", new Terrain(32, null, 31, null),
            "minecraft:the_end", new Terrain(null, null, null, null)
    );

    private WorldConstants() {}

    record Terrain(Integer yGround, Integer ySea, Integer yLava, Integer yCloud) {}

    static Terrain terrainFor(String dimensionKey) {
        return MODERN_TERRAIN.getOrDefault(dimensionKey, UNKNOWN_TERRAIN);
    }

    /** 24.0 互換のため {@code world_constants} は表由来の {@code y_sea} のみを返す（world_type 非依存）。 */
    static Map<String, Object> worldConstants(World helloWorld) {
        Integer ySea = (helloWorld != null && helloWorld.getKey() != null)
                ? terrainFor(DimensionResolver.canonical(helloWorld)).ySea()
                : null;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("y_sea", ySea);
        return result;
    }

    static Map<String, Object> dimensionEntry(World world) {
        int yMin = world.getMinHeight();
        int yMax = world.getMaxHeight() - 1;
        Terrain terrain = terrainFor(DimensionResolver.canonical(world));
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("y_min", yMin);
        entry.put("y_max", yMax);
        entry.put("y_steve_min", yMin);
        entry.put("y_steve_max", yMax + 1);
        entry.put("y_ground", terrain.yGround());
        entry.put("y_sea", terrain.ySea());
        entry.put("y_lava", terrain.yLava());
        entry.put("y_cloud", terrain.yCloud());
        return entry;
    }

    /** hello の {@code dimension} を先頭にし、稼働中の全 dimension の 8 定数を返す。 */
    static Map<String, Map<String, Object>> dimensionConstants(World helloWorld, Iterable<? extends World> serverWorlds) {
        Map<String, Map<String, Object>> result = new LinkedHashMap<>();
        if (helloWorld != null && helloWorld.getKey() != null) {
            result.put(DimensionResolver.canonical(helloWorld), dimensionEntry(helloWorld));
        }
        if (serverWorlds != null) {
            for (World world : serverWorlds) {
                if (world != null && world.getKey() != null) {
                    result.putIfAbsent(DimensionResolver.canonical(world), dimensionEntry(world));
                }
            }
        }
        return result;
    }
}
