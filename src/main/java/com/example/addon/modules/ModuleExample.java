package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.*;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.chunk.WorldChunk;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class ModuleExample extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgDetection = settings.createGroup("Detection");
    private final SettingGroup sgVisuals = settings.createGroup("Visuals");

    private final Setting<Integer> simulationDistance = sgGeneral.add(new IntSetting.Builder()
        .name("simulation-distance")
        .description("Radius in chunks around you to scan for geodes and player activity.")
        .defaultValue(6)
        .min(2)
        .max(16)
        .sliderRange(2, 16)
        .build()
    );

    private final Setting<Boolean> syncServerSimDist = sgGeneral.add(new BoolSetting.Builder()
        .name("clamp-to-server-distance")
        .description("Limits scan range to the server's active simulation distance.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> sensitivity = sgGeneral.add(new IntSetting.Builder()
        .name("sensitivity")
        .description("Higher = flags chunks with fewer indicators. Lower = stricter player-activity filtering.")
        .defaultValue(6)
        .min(1)
        .max(10)
        .sliderRange(1, 10)
        .build()
    );

    private final Setting<Integer> chunksPerTick = sgGeneral.add(new IntSetting.Builder()
        .name("chunks-per-tick")
        .description("Chunks scanned per tick. Keep at 2-4 on mobile for smooth FPS.")
        .defaultValue(3)
        .min(1)
        .max(16)
        .sliderRange(1, 12)
        .build()
    );

    private final Setting<Boolean> detectGeodes = sgDetection.add(new BoolSetting.Builder()
        .name("amethyst-geodes")
        .description("Scans for amethyst geodes and checks if players have mined into them.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> onlyDisturbedGeodes = sgDetection.add(new BoolSetting.Builder()
        .name("only-disturbed-geodes")
        .description("Only flags geodes that show signs of mining.")
        .defaultValue(false)
        .visible(detectGeodes::get)
        .build()
    );

    private final Setting<Boolean> detectPlayerActivity = sgDetection.add(new BoolSetting.Builder()
        .name("player-activity")
        .description("Scans for storage containers, utility blocks, and underground placed blocks.")
        .defaultValue(true)
        .build()
    );

    private final Setting<VisualMode> visualMode = sgVisuals.add(new EnumSetting.Builder<VisualMode>()
        .name("alignment-mode")
        .description("How the 16x16 chunk overlay is vertically aligned.")
        .defaultValue(VisualMode.FlatGrid)
        .build()
    );

    private final Setting<Integer> flatPlaneY = sgVisuals.add(new IntSetting.Builder()
        .name("grid-y-level")
        .description("Fixed Y level for FlatGrid mode so all flagged chunks align on one plane.")
        .defaultValue(63)
        .min(-64)
        .max(320)
        .sliderRange(-64, 128)
        .visible(() -> visualMode.get() == VisualMode.FlatGrid)
        .build()
    );

    private final Setting<ShapeMode> shapeMode = sgVisuals.add(new EnumSetting.Builder<ShapeMode>()
        .name("shape-mode")
        .description("How the aligned chunk boxes are rendered.")
        .defaultValue(ShapeMode.Both)
        .build()
    );

    private final Setting<SettingColor> geodeColor = sgVisuals.add(new ColorSetting.Builder()
        .name("geode-color")
        .description("Highlight color for chunks containing amethyst geodes.")
        .defaultValue(new SettingColor(180, 70, 255, 75))
        .build()
    );

    private final Setting<SettingColor> activityColor = sgVisuals.add(new ColorSetting.Builder()
        .name("activity-color")
        .description("Highlight color for chunks with player activity or disturbed geodes.")
        .defaultValue(new SettingColor(0, 225, 255, 85))
        .build()
    );

    private final Map<ChunkPos, ChunkResult> flaggedChunks = new ConcurrentHashMap<>();
    private final Queue<ChunkPos> scanQueue = new ArrayDeque<>();
    private final Set<ChunkPos> queuedSet = new HashSet<>();
    private ChunkPos lastPlayerChunk = null;

    public ModuleExample() {
        super(AddonTemplate.VISUALS, "chunk-finder", "Scans loaded chunks for amethyst geodes and player activity.");
    }

    @Override
    public void onActivate() {
        flaggedChunks.clear();
        scanQueue.clear();
        queuedSet.clear();
        lastPlayerChunk = null;
    }

    @Override
    public void onDeactivate() {
        flaggedChunks.clear();
        scanQueue.clear();
        queuedSet.clear();
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.world == null || mc.player == null) return;

        int radius = getEffectiveRadius();
        ChunkPos currentChunk = mc.player.getChunkPos();

        if (!currentChunk.equals(lastPlayerChunk)) {
            lastPlayerChunk = currentChunk;
            flaggedChunks.keySet().removeIf(pos -> pos.getChebyshevDistance(currentChunk) > radius);

            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    ChunkPos target = new ChunkPos(currentChunk.x + dx, currentChunk.z + dz);
                    if (!flaggedChunks.containsKey(target) && queuedSet.add(target)) {
                        scanQueue.add(target);
                    }
                }
            }
        }

        int budget = chunksPerTick.get();
        for (int i = 0; i < budget && !scanQueue.isEmpty(); i++) {
            ChunkPos pos = scanQueue.poll();
            queuedSet.remove(pos);

            if (pos.getChebyshevDistance(currentChunk) > radius) continue;

            WorldChunk chunk = mc.world.getChunkManager().getWorldChunk(pos.x, pos.z);
            if (chunk != null) {
                ChunkResult result = analyzeChunk(chunk);
                if (result != null) {
                    flaggedChunks.put(pos, result);
                }
            }
        }
    }

    private int getEffectiveRadius() {
        int desired = simulationDistance.get();
        if (syncServerSimDist.get() && mc.world != null) {
            int serverDist = mc.world.getSimulationDistance();
            return Math.min(desired, Math.max(2, serverDist));
        }
        return desired;
    }

    private ChunkResult analyzeChunk(WorldChunk chunk) {
        int score = 0;
        boolean hasGeode = false;
        boolean disturbedGeode = false;
        boolean hasActivity = false;
        int sumY = 0;
        int hits = 0;

        if (detectPlayerActivity.get()) {
            for (BlockEntity be : chunk.getBlockEntities().values()) {
                if (be instanceof ChestBlockEntity
                    || be instanceof BarrelBlockEntity
                    || be instanceof ShulkerBoxBlockEntity
                    || be instanceof EnderChestBlockEntity
                    || be instanceof HopperBlockEntity
                    || be instanceof AbstractFurnaceBlockEntity
                    || be instanceof BrewingStandBlockEntity) {
                    score += 4;
                    hasActivity = true;
                    sumY += be.getPos().getY();
                    hits++;
                }
            }
        }

        int minY = mc.world.getBottomY();
        int maxY = minY + mc.world.getHeight();
        int startX = chunk.getPos().getStartX();
        int startZ = chunk.getPos().getStartZ();
        BlockPos.Mutable pos = new BlockPos.Mutable();

        int amethystCount = 0;
        int exposedBuddingCount = 0;
        int undergroundManmadeCount = 0;

        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int y = minY; y < maxY; y++) {
                    pos.set(startX + x, y, startZ + z);
                    BlockState state = chunk.getBlockState(pos);
                    if (state.isAir()) continue;

                    Block block = state.getBlock();

                    if (detectGeodes.get()) {
                        if (block == Blocks.BUDDING_AMETHYST || block == Blocks.AMETHYST_BLOCK || block == Blocks.CALCITE) {
                            amethystCount++;
                            sumY += y;
                            hits++;

                            if (block == Blocks.BUDDING_AMETHYST && isExposedToAir(chunk, pos)) {
                                exposedBuddingCount++;
                            }
                        }
                    }

                    if (detectPlayerActivity.get() && y < 52) {
                        if (block == Blocks.TORCH || block == Blocks.WALL_TORCH
                            || block == Blocks.COBBLESTONE || block == Blocks.OAK_PLANKS
                            || block == Blocks.CRAFTING_TABLE || block == Blocks.ANVIL
                            || block == Blocks.LADDER) {
                            undergroundManmadeCount++;
                            sumY += y;
                            hits++;
                        }
                    }
                }
            }
        }

        if (amethystCount >= 6) {
            hasGeode = true;
            if (exposedBuddingCount >= 2) {
                disturbedGeode = true;
                score += 6;
            } else if (!onlyDisturbedGeodes.get()) {
                score += 4;
            }
        }

        if (undergroundManmadeCount > 0) {
            hasActivity = true;
            score += Math.min(8, undergroundManmadeCount);
        }

        int requiredScore = 12 - sensitivity.get();
        if (score < requiredScore) return null;

        int avgY = hits > 0 ? (sumY / hits) : flatPlaneY.get();
        boolean prioritizeActivityColor = hasActivity || disturbedGeode;
        return new ChunkResult(avgY, prioritizeActivityColor);
    }

    private boolean isExposedToAir(WorldChunk chunk, BlockPos.Mutable pos) {
        int ox = pos.getX();
        int oy = pos.getY();
        int oz = pos.getZ();
        for (Direction dir : Direction.values()) {
            int nx = ox + dir.getOffsetX();
            int ny = oy + dir.getOffsetY();
            int nz = oz + dir.getOffsetZ();
            if ((nx >> 4) == chunk.getPos().x && (nz >> 4) == chunk.getPos().z) {
                pos.set(nx, ny, nz);
                if (chunk.getBlockState(pos).isAir()) {
                    pos.set(ox, oy, oz);
                    return true;
                }
            }
        }
        pos.set(ox, oy, oz);
        return false;
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (flaggedChunks.isEmpty()) return;

        for (Map.Entry<ChunkPos, ChunkResult> entry : flaggedChunks.entrySet()) {
            ChunkPos cPos = entry.getKey();
            ChunkResult res = entry.getValue();

            double x1 = cPos.getStartX();
            double z1 = cPos.getStartZ();
            double x2 = cPos.getEndX() + 1.0;
            double z2 = cPos.getEndZ() + 1.0;

            SettingColor color = res.isPlayerActivity ? activityColor.get() : geodeColor.get();
            SettingColor lineColor = new SettingColor(color.r, color.g, color.b, Math.min(255, color.a + 110));

            switch (visualMode.get()) {
                case FlatGrid -> {
                    double y = flatPlaneY.get() + 0.005;
                    event.renderer.quadHorizontal(x1, y, z1, x2, z2, color);
                    event.renderer.boxLines(x1, y, z1, x2, y, z2, lineColor, 0);
                }
                case TargetYSnap -> {
                    double y = res.targetY + 0.005;
                    event.renderer.box(x1, y, z1, x2, y + 1.0, z2, color, lineColor, shapeMode.get(), 0);
                }
                case FullColumn -> {
                    double minY = mc.world != null ? mc.world.getBottomY() : -64;
                    double maxY = mc.world != null ? (minY + mc.world.getHeight()) : 320;
                    event.renderer.box(x1, minY, z1, x2, maxY, z2, color, lineColor, shapeMode.get(), 0);
                }
            }
        }
    }

    public enum VisualMode {
        FlatGrid,
        TargetYSnap,
        FullColumn
    }

    private record ChunkResult(int targetY, boolean isPlayerActivity) {}
}
