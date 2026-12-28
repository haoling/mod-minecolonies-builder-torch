package com.github.haoling.mcbuildertorch;

import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.ldtteam.structurize.util.BlockInfo;
import com.minecolonies.api.entity.citizen.AbstractEntityCitizen;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** mixin から使う入口。失敗が続いたら、この機能だけを止める。 */
public final class TorchSupport {
    private static final Logger LOG = LoggerFactory.getLogger(McBuilderTorch.MOD_ID);
    private static final int MAX_FAILURES = 3;
    private static int failures;
    private static boolean disabled;

    public static final int TICK_RATE = TorchTask.TICK_RATE;

    public static final class Run {
        private final TorchTask task;

        private Run(TorchTask task) {
            this.task = task;
        }

        public java.util.List<BlockPos> skippedPositions() {
            return task.skippedPositions();
        }

        public String targetsText() {
            return task.targetsText();
        }

        public String summary() {
            return task.summary();
        }

        /** 作業が終わったら true。 */
        public int placedCount() {
            return task.placedCount();
        }

        public boolean step(AbstractEntityCitizen worker, BiConsumer<Integer, Integer> requestTorches) {
            return task.step(worker, requestTorches) == TorchTask.Result.DONE;
        }
    }

    public static boolean isTorch(net.minecraft.world.level.block.state.BlockState state) {
        return TorchPruner.isTorch(state);
    }

    public static TorchPlanner.Box box(BlockPos min, int sizeX, int sizeY, int sizeZ) {
        return new TorchPlanner.Box(min.getX(), min.getY(), min.getZ(), min.getX() + sizeX, min.getY() + sizeY,
                min.getZ() + sizeZ);
    }

    /** 工事中: 設計図で空気と決まっている場所の、暗い所。 */
    public static Run planDuring(Level level, TorchPlanner.Box box, Blueprint blueprint, BlockPos min, BlockPos from,
            java.util.Set<Long> exclude) {
        Map<BlockPos, BlockInfo> info = blueprint.getBlockInfoAsMap();
        Predicate<BlockPos> airInBlueprint = pos -> {
            BlockInfo bi = info.get(pos.subtract(min));
            return bi != null && bi.getState().isAir() && !exclude.contains(pos.asLong());
        };
        int reserve = 0;
        for (BlockInfo bi : info.values()) {
            if (TorchPruner.isTorch(bi.getState())) reserve++;
        }
        return run(TorchPlanner.planInside(level, box, airInBlueprint, from), reserve, false);
    }

    /** 完成後: 枠の中の、暗い所。 */
    public static Run planAfter(Level level, TorchPlanner.Box box, BlockPos from) {
        return run(TorchPlanner.planInside(level, box, pos -> true, from), 0, true);
    }

    /** 完成後: 設計図に無くて、外しても暗くならない松明を外す。 */
    public static Run planPrune(Level level, TorchPlanner.Box box, Blueprint blueprint, BlockPos min, BlockPos from) {
        Map<BlockPos, BlockInfo> info = blueprint.getBlockInfoAsMap();
        Predicate<BlockPos> airInBlueprint = pos -> {
            BlockInfo bi = info.get(pos.subtract(min));
            return bi != null && bi.getState().isAir();
        };
        List<BlockPos> targets = TorchPruner.plan(level, box, airInBlueprint, from, Config.LIGHT_THRESHOLD.get(),
                Config.MAX_REMOVALS_PER_RUN.get());
        if (targets.isEmpty()) return null;
        List<TorchTask.Target> list = new java.util.ArrayList<>();
        for (BlockPos t : targets) list.add(new TorchTask.Target(t, true));
        return new Run(new TorchTask(list, 0, false));
    }

    private static Run run(List<BlockPos> targets, int reserve, boolean waitForTorch) {
        if (targets.isEmpty()) return null;
        List<TorchTask.Target> list = new java.util.ArrayList<>();
        for (BlockPos t : targets) list.add(new TorchTask.Target(t, false));
        return new Run(new TorchTask(list, reserve, waitForTorch));
    }

    public static void info(String fmt, Object... args) {
        LOG.info(fmt, args);
    }

    public static boolean isDisabled() {
        return disabled;
    }

    public static void failed(Throwable t) {
        LOG.error("建築士の松明の処理に失敗しました", t);
        if (++failures >= MAX_FAILURES) {
            disabled = true;
            LOG.error("{} 回続けて失敗したので、次の起動まで、この機能を止めます", MAX_FAILURES);
        }
    }

    private TorchSupport() {}
}
