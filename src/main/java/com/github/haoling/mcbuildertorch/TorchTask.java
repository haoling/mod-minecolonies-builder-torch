package com.github.haoling.mcbuildertorch;

import com.minecolonies.api.entity.citizen.AbstractEntityCitizen;
import com.minecolonies.api.inventory.InventoryCitizen;
import com.minecolonies.core.entity.pathfinding.navigation.EntityNavigationUtils;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** 建築士 1 回ぶんの「松明を置く作業」。決めた場所を、1 か所ずつ歩いて回る。 */
final class TorchTask {
    enum Result {
        CONTINUE,
        DONE
    }

    /** 状態を呼ぶ間隔（ティック）。AITarget の tickRate と合わせる。 */
    static final int TICK_RATE = 5;
    /** 歩いて着けないときに、手を伸ばせる水平の距離（ブロック）。 */
    private static final double REACH = 8;

    /** 1 か所ぶんの作業。remove が真なら松明を外す。 */
    record Target(BlockPos pos, boolean remove) {}

    /** 設計図の松明のために取っておく数（これを超えた分だけ、使う）。 */
    private final int reserve;
    /** 松明が無いとき、届くまで待つか（false なら、要求だけ出して、作業をやめる）。 */
    private final boolean waitForTorch;
    private final List<Target> targets;
    private int index;
    private int walkSteps;
    private int limitSteps;
    private int waitSteps;
    private int placed;
    private int removed;
    private int skipped;
    private final List<BlockPos> skippedPositions = new java.util.ArrayList<>();

    TorchTask(List<Target> targets, int reserve, boolean waitForTorch) {
        this.targets = targets;
        this.reserve = reserve;
        this.waitForTorch = waitForTorch;
    }

    List<BlockPos> skippedPositions() {
        return skippedPositions;
    }

    String targetsText() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < targets.size() && i < 8; i++) {
            BlockPos p = targets.get(i).pos();
            sb.append(i == 0 ? "" : " ").append(p.getX()).append(',').append(p.getY()).append(',').append(p.getZ());
        }
        if (targets.size() > 8) sb.append(" …");
        return sb.toString();
    }

    int placedCount() {
        return placed;
    }

    String summary() {
        return "対象 " + targets.size() + "、置いた " + placed + "、外した " + removed + "、飛ばした " + skipped;
    }

    boolean isEmpty() {
        return targets.isEmpty();
    }

    Result step(AbstractEntityCitizen worker, BiConsumer<Integer, Integer> requestTorches) {
        Level level = worker.level();
        if (index >= targets.size()) return Result.DONE;

        Target target = targets.get(index);
        BlockPos pos = target.pos();
        if (target.remove()) return stepRemove(worker, level, pos);
        if (!TorchPlanner.canPlace(level, pos)) {
            skipped++;
            TorchSupport.info("置けない（または、すでに明るい）ので飛ばします（{}, {}, {}）", pos.getX(), pos.getY(), pos.getZ());
            next();
            return Result.CONTINUE;
        }

        boolean free = Config.FREE_TORCHES.get();
        if (!free && countTorches(worker.getInventoryCitizen()) <= reserve) {
            // 要求の個数は「持ち物に欲しい合計」（MineColonies が、持っている数を引く）。reserve + 1 本に満たないときだけ作られる。
            requestTorches.accept(targets.size() - index + reserve, reserve + 1);
            if (!waitForTorch) return Result.DONE;
            if (++waitSteps > Config.WAIT_FOR_TORCH_SECONDS.get() * 20 / TICK_RATE) return Result.DONE;
            return Result.CONTINUE;
        }
        waitSteps = 0;

        if (!arrived(worker, pos)) return Result.CONTINUE;

        if (free || takeTorch(worker.getInventoryCitizen())) {
            placed++;
            level.setBlock(pos, Blocks.TORCH.defaultBlockState(), 3);
            level.playSound(null, pos, SoundEvents.WOOD_PLACE, SoundSource.BLOCKS, 1.0f, 1.0f);
            worker.swing(InteractionHand.MAIN_HAND);
        }
        next();
        return Result.CONTINUE;
    }

    private Result stepRemove(AbstractEntityCitizen worker, Level level, BlockPos pos) {
        if (!TorchPruner.isTorch(level.getBlockState(pos))) {
            next();
            return Result.CONTINUE;
        }
        if (!arrived(worker, pos)) return Result.CONTINUE;
        removed++;
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        level.playSound(null, pos, SoundEvents.WOOD_BREAK, SoundSource.BLOCKS, 1.0f, 1.0f);
        worker.swing(InteractionHand.MAIN_HAND);
        if (!Config.FREE_TORCHES.get()) giveBack(worker.getInventoryCitizen(), level, pos);
        next();
        return Result.CONTINUE;
    }

    /** 外した松明は、建築士の持ち物に戻す（入らなければ、その場に落とす）。 */
    private static void giveBack(InventoryCitizen inv, Level level, BlockPos pos) {
        ItemStack rest = new ItemStack(Items.TORCH);
        for (int i = 0; i < inv.getSlots() && !rest.isEmpty(); i++) {
            rest = inv.insertItem(i, rest, false);
        }
        if (!rest.isEmpty()) Block.popResource(level, pos, rest);
    }

    /**
     * 作業できる所まで来たか。時間切れなら、近くまで来ていれば、そこから手を伸ばす。
     * 屋根の上などは歩いて着けないが、MineColonies の建築士も、水平に近ければ高さに関係なくブロックを置く。
     * それでも遠ければ、その場所を飛ばす。
     */
    private boolean arrived(AbstractEntityCitizen worker, BlockPos pos) {
        if (EntityNavigationUtils.walkToPos(worker, pos, 2, true)) return true;
        if (++walkSteps <= walkLimit(worker, pos)) return false;
        double dx = worker.getX() - (pos.getX() + 0.5);
        double dz = worker.getZ() - (pos.getZ() + 0.5);
        if (dx * dx + dz * dz <= REACH * REACH) return true;
        skipped++;
        skippedPositions.add(pos);
        TorchSupport.info("松明の場所へ着けなかったので飛ばします（{}, {}, {}）", pos.getX(), pos.getY(), pos.getZ());
        next();
        return false;
    }

    /** 1 か所に着くまで待つ回数。基本の秒数に、最初の距離ぶん（1 秒に 3 ブロック）を足す。 */
    private int walkLimit(AbstractEntityCitizen worker, BlockPos pos) {
        if (walkSteps == 1) {
            double dist = Math.sqrt(worker.blockPosition().distSqr(pos));
            limitSteps = (int) ((Config.WALK_TIMEOUT_SECONDS.get() + dist / 3.0) * 20 / TICK_RATE);
        }
        return limitSteps;
    }

    private void next() {
        index++;
        walkSteps = 0;
    }

    private static int countTorches(InventoryCitizen inv) {
        int n = 0;
        for (int i = 0; i < inv.getSlots(); i++) {
            ItemStack s = inv.getStackInSlot(i);
            if (s.is(Items.TORCH)) n += s.getCount();
        }
        return n;
    }

    private static boolean takeTorch(InventoryCitizen inv) {
        for (int i = 0; i < inv.getSlots(); i++) {
            if (inv.getStackInSlot(i).is(Items.TORCH)) {
                return !inv.extractItem(i, 1, false).isEmpty();
            }
        }
        return false;
    }
}
