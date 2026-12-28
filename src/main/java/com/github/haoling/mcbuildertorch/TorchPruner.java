package com.github.haoling.mcbuildertorch;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 完成後に、要らない松明を選ぶ。
 * 「設計図に無い松明」を全部外したと仮定して、残った光源（設計図の松明、グロウストーンなど、枠の外の光）だけで明るさを計算する。
 * 暗いままの床を、松明が 1 本ずつ明るくできる数の多い順に選び直し、選ばれなかった松明を撤去の対象にする。
 * 明るさの伝わり方は、バニラと同じく「1 歩ごとに 1（不透明なブロックは、その分だけ）下がる」で近似している。
 */
final class TorchPruner {
    private static final int MAX_VOLUME = 400_000;
    private static final Direction[] DIRS = Direction.values();

    private TorchPruner() {}

    static boolean isTorch(BlockState state) {
        return state.is(Blocks.TORCH) || state.is(Blocks.WALL_TORCH);
    }

    private record Source(long pos, int level) {}

    static List<BlockPos> plan(Level level, TorchPlanner.Box box, Predicate<BlockPos> removableAt, BlockPos from,
            int threshold, int maxRemovals) {
        int pad = 14;
        long volume = (long) (box.maxX() - box.minX() + 2 * pad) * (box.maxY() - box.minY() + 2 * pad)
                * (box.maxZ() - box.minZ() + 2 * pad);
        if (volume > MAX_VOLUME) return List.of();

        // 1. 光源を集める。
        List<BlockPos> removable = new ArrayList<>();
        List<Source> fixed = new ArrayList<>();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int x = box.minX() - pad; x < box.maxX() + pad; x++) {
            for (int z = box.minZ() - pad; z < box.maxZ() + pad; z++) {
                for (int y = box.minY() - pad; y < box.maxY() + pad; y++) {
                    p.set(x, y, z);
                    if (!level.hasChunkAt(p)) continue;
                    BlockState state = level.getBlockState(p);
                    int emit = state.getLightEmission(level, p);
                    if (emit <= 0) continue;
                    boolean inside = x >= box.minX() && x < box.maxX() && y >= box.minY() && y < box.maxY()
                            && z >= box.minZ() && z < box.maxZ();
                    if (inside && isTorch(state) && removableAt.test(p)) {
                        removable.add(p.immutable());
                    } else {
                        fixed.add(new Source(p.asLong(), emit));
                    }
                }
            }
        }
        if (removable.isEmpty()) return List.of();

        // 2. 外した後の、残りの光源だけの明るさ。
        Long2IntOpenHashMap baseline = flood(level, fixed);

        // 3. 湧く場所（空気で、足元が上から立てる）のうち、いま暗いもの。
        List<Long> dark = new ArrayList<>();
        for (int x = box.minX(); x < box.maxX(); x++) {
            for (int z = box.minZ(); z < box.maxZ(); z++) {
                for (int y = box.minY(); y < box.maxY(); y++) {
                    p.set(x, y, z);
                    if (!level.hasChunkAt(p) || !level.getBlockState(p).isAir()) continue;
                    BlockPos below = p.below();
                    if (!level.getBlockState(below).isFaceSturdy(level, below, Direction.UP)) continue;
                    if (baseline.get(p.asLong()) < threshold) dark.add(p.asLong());
                }
            }
        }

        // 4. 松明 1 本ずつの明るさ。暗い場所の分だけ覚える。
        int n = removable.size();
        List<Long2IntOpenHashMap> reach = new ArrayList<>(n);
        for (BlockPos t : removable) {
            Long2IntOpenHashMap m = flood(level, List.of(new Source(t.asLong(), 14)));
            Long2IntOpenHashMap onlyDark = new Long2IntOpenHashMap();
            for (long c : dark) {
                int v = m.get(c);
                if (v > 0) onlyDark.put(c, v);
            }
            reach.add(onlyDark);
        }

        // 5. 貪欲法: まだ暗い場所を、いちばん多く明るくできる松明から残していく。
        Long2IntOpenHashMap now = new Long2IntOpenHashMap();
        for (long c : dark) now.put(c, baseline.get(c));
        boolean[] keep = new boolean[n];
        while (true) {
            int bestIdx = -1;
            int bestGain = 0;
            for (int i = 0; i < n; i++) {
                if (keep[i]) continue;
                int gain = 0;
                for (var e : reach.get(i).long2IntEntrySet()) {
                    if (e.getIntValue() >= threshold && now.get(e.getLongKey()) < threshold) gain++;
                }
                if (gain > bestGain) {
                    bestGain = gain;
                    bestIdx = i;
                }
            }
            if (bestIdx < 0) break;
            keep[bestIdx] = true;
            for (var e : reach.get(bestIdx).long2IntEntrySet()) {
                if (e.getIntValue() > now.get(e.getLongKey())) now.put(e.getLongKey(), e.getIntValue());
            }
        }

        // 6. 残さなかった松明を、近い順に並べて撤去する。
        List<BlockPos> remaining = new ArrayList<>();
        for (int i = 0; i < n; i++) if (!keep[i]) remaining.add(removable.get(i));
        List<BlockPos> ordered = new ArrayList<>();
        BlockPos cur = from;
        while (!remaining.isEmpty() && ordered.size() < maxRemovals) {
            BlockPos best = remaining.get(0);
            long bestD = Long.MAX_VALUE;
            for (BlockPos c : remaining) {
                long d = c.distManhattan(cur);
                if (d < bestD) {
                    bestD = d;
                    best = c;
                }
            }
            ordered.add(best);
            remaining.remove(best);
            cur = best;
        }
        return ordered;
    }

    /** 光源から、1 歩ごとに（不透明な分だけ）下げながら広げた明るさ。 */
    private static Long2IntOpenHashMap flood(Level level, List<Source> sources) {
        Long2IntOpenHashMap light = new Long2IntOpenHashMap();
        ArrayDeque<Long> queue = new ArrayDeque<>();
        for (Source s : sources) {
            if (s.level() > light.get(s.pos())) {
                light.put(s.pos(), s.level());
                queue.add(s.pos());
            }
        }
        BlockPos.MutableBlockPos np = new BlockPos.MutableBlockPos();
        while (!queue.isEmpty()) {
            long cur = queue.poll();
            int l = light.get(cur);
            if (l <= 1) continue;
            for (Direction d : DIRS) {
                np.set(BlockPos.getX(cur) + d.getStepX(), BlockPos.getY(cur) + d.getStepY(),
                        BlockPos.getZ(cur) + d.getStepZ());
                if (!level.hasChunkAt(np)) continue;
                int opacity = Math.max(1, level.getBlockState(np).getLightBlock(level, np));
                int nl = l - opacity;
                long key = np.asLong();
                if (nl > light.get(key)) {
                    light.put(key, nl);
                    queue.add(key);
                }
            }
        }
        return light;
    }
}
