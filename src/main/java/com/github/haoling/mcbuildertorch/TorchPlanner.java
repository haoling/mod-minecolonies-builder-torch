package com.github.haoling.mcbuildertorch;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** 松明を置く場所を決める。 */
public final class TorchPlanner {
    private static final BlockState TORCH = Blocks.TORCH.defaultBlockState();

    /** 範囲（最大側は含まない）。 */
    public record Box(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        public boolean containsXZ(int x, int z) {
            return x >= minX && x < maxX && z >= minZ && z < maxZ;
        }
    }

    /** いま松明を置けて、まだ暗い場所か。 */
    static boolean canPlace(Level level, BlockPos pos) {
        if (!level.isLoaded(pos)) return false;
        BlockState state = level.getBlockState(pos);
        if (!state.isAir()) return false;
        if (!TORCH.canSurvive(level, pos)) return false;
        return level.getBrightness(LightLayer.BLOCK, pos) < Config.LIGHT_THRESHOLD.get();
    }

    /**
     * 枠の中。{@code airInBlueprint} が真を返す場所（設計図で空気と決まっている場所）だけを対象にする。
     * 完成後は、常に真を返す関数を渡す。
     */
    static List<BlockPos> planInside(Level level, Box box, Predicate<BlockPos> airInBlueprint, BlockPos from) {
        List<BlockPos> candidates = new ArrayList<>();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int x = box.minX(); x < box.maxX(); x++) {
            for (int z = box.minZ(); z < box.maxZ(); z++) {
                for (int y = box.minY(); y < box.maxY(); y++) {
                    p.set(x, y, z);
                    if (!canPlace(level, p)) continue;
                    BlockPos pos = p.immutable();
                    if (airInBlueprint.test(pos)) candidates.add(pos);
                }
            }
        }
        return select(candidates, from);
    }

    /** 明るさの届く範囲で間引き、歩く順に並べ、最大数で打ち切る。 */
    private static List<BlockPos> select(List<BlockPos> candidates, BlockPos from) {
        int reach = Math.max(1, 14 - Config.LIGHT_THRESHOLD.get() + 1);
        int max = Config.MAX_TORCHES_PER_RUN.get();
        List<BlockPos> picked = new ArrayList<>();
        // 暗い順（既に暗い場所が多いほど）ではなく、単純に近い順に貪欲に選ぶ。
        List<BlockPos> remaining = new ArrayList<>(candidates);
        BlockPos cur = from;
        while (!remaining.isEmpty() && picked.size() < max) {
            BlockPos best = null;
            long bestD = Long.MAX_VALUE;
            for (BlockPos c : remaining) {
                long d = (long) c.distManhattan(cur);
                if (d < bestD) {
                    bestD = d;
                    best = c;
                }
            }
            picked.add(best);
            cur = best;
            final BlockPos chosen = best;
            remaining.removeIf(c -> c.distManhattan(chosen) <= reach);
        }
        return picked;
    }

    private TorchPlanner() {}
}
