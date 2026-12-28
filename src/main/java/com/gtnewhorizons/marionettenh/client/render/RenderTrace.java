package com.gtnewhorizons.marionettenh.client.render;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

import net.minecraft.client.Minecraft;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.client.MinecraftForgeClient;

/**
 * Records special renderer draws while render-list runs. The mixin on TileEntityRendererDispatcher calls in on every
 * draw, so outside a recording this is one static boolean read.
 */
public final class RenderTrace {

    /** Read by the mixin on every TESR draw. */
    public static volatile boolean active;

    private static final int MAX_ROWS = 50_000;
    private static final int STACK_FRAMES = 14;
    private static final Method SHADOWS = shadowCheck();

    private static Pattern filter;
    private static double radiusSq;
    private static boolean stacks;
    private static long draws;
    private static boolean overflow;
    private static final Map<String, Long> byPass = new TreeMap<>();
    private static final Map<String, Long> byRenderer = new TreeMap<>();
    private static final Map<TileEntity, Map<String, Row>> rows = new IdentityHashMap<>();
    private static final Map<String, Long> stackIds = new LinkedHashMap<>();
    private static int rowCount;

    private RenderTrace() {}

    private static final class Row {

        long draws;
        int pass;
        boolean shadow;
        String renderer;
        double distance;
        Boolean stale;
        String staleWhy;
        Long stack;
    }

    public static void start(Pattern classFilter, Double radius, boolean withStacks) {
        filter = classFilter;
        radiusSq = radius == null ? Double.POSITIVE_INFINITY : radius * radius;
        stacks = withStacks;
        draws = 0;
        overflow = false;
        byPass.clear();
        byRenderer.clear();
        rows.clear();
        stackIds.clear();
        rowCount = 0;
        active = true;
    }

    public static void stop() {
        active = false;
    }

    /** From the mixin, on the render thread. x, y and z are relative to the camera. */
    public static void onDraw(TileEntity tile, Object renderer, double x, double y, double z) {
        if (tile == null) return;
        try {
            double distSq = x * x + y * y + z * z;
            if (distSq > radiusSq) return;
            String rendererName = renderer == null ? "none"
                : renderer.getClass()
                    .getName();
            String tileName = tile.getClass()
                .getName();
            if (filter != null && !filter.matcher(tileName)
                .find()
                && !filter.matcher(rendererName)
                    .find())
                return;
            int pass = MinecraftForgeClient.getRenderPass();
            boolean shadow = shadowPass();
            String passName = shadow ? "shadow" : Integer.toString(pass);
            draws++;
            byPass.merge(passName, 1L, Long::sum);
            byRenderer.merge(rendererName, 1L, Long::sum);
            Map<String, Row> perPass = rows.get(tile);
            Row row = perPass == null ? null : perPass.get(passName);
            if (row != null) {
                row.draws++;
                return;
            }
            if (rowCount >= MAX_ROWS) {
                overflow = true;
                return;
            }
            row = new Row();
            row.draws = 1;
            row.pass = pass;
            row.shadow = shadow;
            row.renderer = rendererName;
            row.distance = Math.sqrt(distSq);
            stale(tile, row);
            if (stacks) row.stack = stackId();
            if (perPass == null) {
                perPass = new LinkedHashMap<>();
                rows.put(tile, perPass);
            }
            perPass.put(passName, row);
            rowCount++;
        } catch (Throwable t) {
            // Never take a frame down over a debug list.
        }
    }

    /** Reads the chunk's own map, since World.getTileEntity would create a tile where one is missing. */
    private static void stale(TileEntity tile, Row row) {
        World world = Minecraft.getMinecraft().theWorld;
        if (tile.getWorldObj() != world) {
            row.stale = true;
            row.staleWhy = "tile belongs to another world object";
            return;
        }
        if (!world.getChunkProvider()
            .chunkExists(tile.xCoord >> 4, tile.zCoord >> 4)) {
            row.stale = true;
            row.staleWhy = "chunk is not loaded";
            return;
        }
        Chunk chunk = world.getChunkFromBlockCoords(tile.xCoord, tile.zCoord);
        Object there = chunk.chunkTileEntityMap.get(new ChunkPosition(tile.xCoord & 15, tile.yCoord, tile.zCoord & 15));
        if (there == tile) {
            row.stale = false;
        } else {
            row.stale = true;
            row.staleWhy = there == null ? "no tile at that position any more"
                : "a different tile is there: " + there.getClass()
                    .getName();
        }
    }

    private static Long stackId() {
        StackTraceElement[] frames = Thread.currentThread()
            .getStackTrace();
        int start = 0;
        // Skip down to the first frame below the dispatcher, which is the caller that matters.
        for (int i = 0; i < frames.length; i++) {
            String cls = frames[i].getClassName();
            if (cls.contains("TileEntityRendererDispatcher") || cls.equals(RenderTrace.class.getName())
                || cls.startsWith("java.lang.Thread")) start = i + 1;
        }
        StringBuilder key = new StringBuilder();
        for (int i = start; i < Math.min(frames.length, start + STACK_FRAMES); i++) {
            key.append(frames[i])
                .append('\n');
        }
        String text = key.toString();
        Long id = stackIds.get(text);
        if (id == null) {
            id = (long) stackIds.size();
            stackIds.put(text, id);
        }
        return id;
    }

    private static boolean shadowPass() {
        if (SHADOWS == null) return false;
        try {
            return (Boolean) SHADOWS.invoke(null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    private static Method shadowCheck() {
        try {
            return Class
                .forName("net.coderbot.iris.shadows.ShadowRenderingState", false, RenderTrace.class.getClassLoader())
                .getMethod("areShadowsCurrentlyBeingRendered");
        } catch (ReflectiveOperationException | LinkageError e) {
            return null;
        }
    }

    public static Map<String, Object> result(int frames, int limit) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map.Entry<TileEntity, Map<String, Row>> entry : rows.entrySet()) {
            TileEntity tile = entry.getKey();
            for (Row row : entry.getValue()
                .values()) {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("x", (long) tile.xCoord);
                out.put("y", (long) tile.yCoord);
                out.put("z", (long) tile.zCoord);
                out.put("pass", (long) row.pass);
                if (row.shadow) out.put("shadow", Boolean.TRUE);
                out.put(
                    "tile",
                    tile.getClass()
                        .getName());
                out.put("renderer", row.renderer);
                out.put("distance", Math.round(row.distance * 10) / 10.0);
                out.put("draws", row.draws);
                out.put("invalid", tile.isInvalid());
                out.put("stale", row.stale);
                if (row.staleWhy != null) out.put("staleWhy", row.staleWhy);
                if (row.stack != null) out.put("stack", row.stack);
                list.add(out);
            }
        }
        // Stale and invalid first, they're what someone asking this usually hunts for, then nearest.
        list.sort((a, b) -> {
            int sa = Boolean.TRUE.equals(a.get("stale")) || Boolean.TRUE.equals(a.get("invalid")) ? 0 : 1;
            int sb = Boolean.TRUE.equals(b.get("stale")) || Boolean.TRUE.equals(b.get("invalid")) ? 0 : 1;
            if (sa != sb) return sa - sb;
            return Double.compare((Double) a.get("distance"), (Double) b.get("distance"));
        });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("frames", (long) frames);
        out.put("draws", draws);
        out.put("tilesListed", (long) Math.min(limit, list.size()));
        out.put("tilesSeen", (long) list.size());
        long staleCount = 0;
        for (Map<String, Object> row : list) {
            if (Boolean.TRUE.equals(row.get("stale")) || Boolean.TRUE.equals(row.get("invalid"))) staleCount++;
        }
        out.put("staleOrInvalid", staleCount);
        out.put("byPass", new LinkedHashMap<>(byPass));
        out.put("byRenderer", new LinkedHashMap<>(byRenderer));
        if (overflow) out.put("overflow", "stopped listing new tiles at " + MAX_ROWS + ", counts are still complete");
        out.put("tiles", new ArrayList<Object>(list.subList(0, Math.min(limit, list.size()))));
        if (!stackIds.isEmpty()) {
            List<Object> stacksOut = new ArrayList<>();
            for (Map.Entry<String, Long> entry : stackIds.entrySet()) {
                Map<String, Object> s = new LinkedHashMap<>();
                s.put("id", entry.getValue());
                List<Object> lines = new ArrayList<>();
                for (String line : entry.getKey()
                    .split("\n")) {
                    if (!line.isEmpty()) lines.add(line);
                }
                s.put("frames", lines);
                stacksOut.add(s);
            }
            out.put("stacks", stacksOut);
        }
        rows.clear();
        return out;
    }
}
