package com.github.haoling.mcbuildertorch.mixin;

import com.github.haoling.mcbuildertorch.AfterWork;
import com.github.haoling.mcbuildertorch.Config;
import com.github.haoling.mcbuildertorch.TorchPlanner;
import com.github.haoling.mcbuildertorch.TorchPruner;
import com.github.haoling.mcbuildertorch.TorchState;
import com.github.haoling.mcbuildertorch.TorchSupport;
import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.ldtteam.structurize.placement.StructurePlacer;
import com.ldtteam.structurize.placement.structure.IStructureHandler;
import com.ldtteam.structurize.util.BlueprintPositionInfo;
import com.minecolonies.api.entity.ai.statemachine.AITarget;
import com.minecolonies.api.entity.ai.statemachine.states.AIWorkerState;
import com.minecolonies.api.entity.ai.statemachine.states.IAIState;
import com.minecolonies.core.colony.buildings.AbstractBuildingStructureBuilder;
import com.minecolonies.core.colony.jobs.AbstractJobStructure;
import com.minecolonies.core.entity.ai.workers.AbstractEntityAIInteract;
import com.minecolonies.core.entity.ai.workers.AbstractEntityAIStructure;
import com.minecolonies.core.entity.ai.workers.builder.EntityAIStructureBuilder;
import com.minecolonies.core.entity.ai.workers.util.BuildingProgressStage;
import com.minecolonies.core.entity.ai.workers.util.BuildingStructureHandler;
import net.minecraft.core.BlockPos;
import com.minecolonies.api.util.Tuple;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.util.TriPredicate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 建築士（{@link EntityAIStructureBuilder}）の AI に、「松明を置く」状態を足す。
 * 工事中は一定間隔で、完成のときは完成の直後に、その状態へ寄り道する。
 * 失敗が続いたら、サーバーを守るため、この機能だけを止める。
 */
@Mixin(AbstractEntityAIStructure.class)
public abstract class StructureAiMixin<J extends AbstractJobStructure<?, J>, B extends AbstractBuildingStructureBuilder>
        extends AbstractEntityAIInteract<J, B> implements AfterWork {
    @Shadow
    protected Tuple<StructurePlacer, BuildingStructureHandler<J, B>> structurePlacer;

    /** 工事のどの段階でも、真になる場所には建築士が手を付けない（MineColonies の既存の判定）。 */
    @Shadow
    protected TriPredicate<BlueprintPositionInfo, BlockPos, IStructureHandler> DONT_TOUCH_PREDICATE;

    @Unique
    private TorchSupport.Run mcbtRun;
    @Unique
    private TorchPlanner.Box mcbtFinishedBox;
    @Unique
    private Blueprint mcbtFinishedBlueprint;
    @Unique
    private TorchPlanner.Box mcbtPruneBox;
    @Unique
    private Blueprint mcbtPruneBlueprint;
    @Unique
    private long mcbtNextDuringCheck;
    @Unique
    private TorchSupport.Run mcbtAfterRun;
    /** 完成後の作業が残っているか。荷下ろしや食事で中断されても、待機に戻ったときに続きから再開する。 */
    @Unique
    private boolean mcbtAfterPending;
    /** 完成後の作業に使える残り時間（tick）。中断されている間は減らさない。 */
    @Unique
    private int mcbtAfterTicksLeft;
    @Unique
    private boolean mcbtRemoving;
    @Unique
    private boolean mcbtWasRemoving;
    @Unique
    private final java.util.Set<Long> mcbtSkipped = new java.util.HashSet<>();

    protected StructureAiMixin(J job) {
        super(job);
    }

    @Override
    public boolean mcbt$hasAfterWork() {
        return mcbtAfterPending;
    }

    @Inject(method = "<init>", at = @At("TAIL"))
    private void mcbt$registerTargets(J job, CallbackInfo ci) {
        if (!(((Object) this) instanceof EntityAIStructureBuilder)) return;
        // 設計図で空気の所にある松明は、仕上げの段階などで建築士が消してしまい、置き直しの繰り返しになる。工事中は残す。
        // 要らない分は、完成後の調査で外す。
        TriPredicate<BlueprintPositionInfo, BlockPos, IStructureHandler> original = DONT_TOUCH_PREDICATE;
        DONT_TOUCH_PREDICATE = (info, pos, handler) -> original.test(info, pos, handler) || mcbt$keepTorch(info, pos, handler);
        this.registerTargets(
                new AITarget<IAIState>(TorchState.DURING, this::mcbt$stepDuring, TorchSupport.TICK_RATE),
                new AITarget<IAIState>(TorchState.AFTER, this::mcbt$stepAfter, TorchSupport.TICK_RATE),
                // 元の IDLE（10 tick）と START_WORKING（20 tick）の処理より先に見るため、毎 tick にする。
                new AITarget<IAIState>(AIWorkerState.IDLE, () -> mcbtAfterPending, this::mcbt$resumeAfter, 1),
                new AITarget<IAIState>(AIWorkerState.START_WORKING, () -> mcbtAfterPending, this::mcbt$resumeAfter, 1));
    }

    @Unique
    private boolean mcbt$keepTorch(BlueprintPositionInfo info, BlockPos pos, IStructureHandler handler) {
        return Config.DURING.get() && !TorchSupport.isDisabled() && !mcbtRemoving
                && info.getBlockInfo().getState().isAir() && info.getEntities().length == 0
                && TorchPruner.isTorch(handler.getWorld().getBlockState(pos));
    }

    /** 工事の 1 歩ごとに呼ばれる。一定間隔で、暗い所を調べて、あれば寄り道する。 */
    @Inject(method = "structureStep", at = @At("HEAD"), cancellable = true)
    private void mcbt$beforeStructureStep(CallbackInfoReturnable<IAIState> cir) {
        if (!(((Object) this) instanceof EntityAIStructureBuilder)) return;
        if (structurePlacer == null || !structurePlacer.getB().hasBluePrint()) return;
        BuildingProgressStage stage = structurePlacer.getB().getStage();
        mcbtRemoving = stage == BuildingProgressStage.REMOVE || stage == BuildingProgressStage.REMOVE_WATER;
        if (!Config.DURING.get() || TorchSupport.isDisabled()) return;
        if (stage == null || stage == BuildingProgressStage.CLEAR || stage == BuildingProgressStage.CLEAR_WATER
                || stage == BuildingProgressStage.REMOVE || stage == BuildingProgressStage.REMOVE_WATER) return;
        long now = worker.level().getGameTime();
        if (now < mcbtNextDuringCheck) return;
        mcbtNextDuringCheck = now + Config.DURING_INTERVAL_SECONDS.get() * 20L;
        try {
            Blueprint bp = structurePlacer.getB().getBluePrint();
            BlockPos min = structurePlacer.getB().getCenterPos().subtract(bp.getPrimaryBlockOffset());
            TorchPlanner.Box box = TorchSupport.box(min, bp.getSizeX(), bp.getSizeY(), bp.getSizeZ());
            TorchSupport.Run run = TorchSupport.planDuring(worker.level(), box, bp, min, worker.blockPosition(), mcbtSkipped);
            if (run != null) {
                mcbtRun = run;
                TorchSupport.info("工事中の松明の作業を始めます（段階 {}、{}、場所 {}）", stage, run.summary(), run.targetsText());
                cir.setReturnValue(TorchState.DURING);
            }
        } catch (Throwable t) {
            TorchSupport.failed(t);
        }
    }

    /** 完成の処理に入るとき、枠と設計図を覚えておく（このあと structurePlacer は消される）。 */
    @Inject(method = "completeBuild", at = @At("HEAD"))
    private void mcbt$rememberStructure(CallbackInfoReturnable<IAIState> cir) {
        mcbtFinishedBox = null;
        mcbtFinishedBlueprint = null;
        mcbtSkipped.clear();
        mcbtWasRemoving = mcbtRemoving;
        mcbtRemoving = false;
        if (!(((Object) this) instanceof EntityAIStructureBuilder)) return;
        if (structurePlacer == null || !structurePlacer.getB().hasBluePrint()) return;
        try {
            Blueprint bp = structurePlacer.getB().getBluePrint();
            BlockPos min = structurePlacer.getB().getCenterPos().subtract(bp.getPrimaryBlockOffset());
            mcbtFinishedBox = TorchSupport.box(min, bp.getSizeX(), bp.getSizeY(), bp.getSizeZ());
            mcbtFinishedBlueprint = bp;
        } catch (Throwable t) {
            TorchSupport.failed(t);
        }
    }

    /** 完成の処理が終わったら、待機に戻る代わりに、完成後の松明の状態へ進む。 */
    @Inject(method = "completeBuild", at = @At("RETURN"), cancellable = true)
    private void mcbt$afterComplete(CallbackInfoReturnable<IAIState> cir) {
        mcbtNextDuringCheck = 0;
        if (!(((Object) this) instanceof EntityAIStructureBuilder)) return;
        TorchPlanner.Box box = mcbtFinishedBox;
        Blueprint bp = mcbtFinishedBlueprint;
        mcbtFinishedBox = null;
        mcbtFinishedBlueprint = null;
        if (box == null || TorchSupport.isDisabled()) return;
        boolean place = Config.AFTER.get();
        // 解体のあとの空き地には、湧きを防ぐ松明を置く。ただし、設計図は、もう建っていないので、外す調査はしない。
        boolean prune = Config.PRUNE.get() && bp != null && !mcbtWasRemoving;
        if (!place && !prune) return;
        try {
            mcbtAfterRun = place ? TorchSupport.planAfter(worker.level(), box, worker.blockPosition()) : null;
            mcbtAfterTicksLeft = Config.AFTER_MAX_SECONDS.get() * 20;
            mcbtAfterPending = true;
            TorchSupport.info("完成後の作業を始めます（置く場所 {}、場所 {}、外す調査 {}）",
                    mcbtAfterRun == null ? "なし" : mcbtAfterRun.summary(),
                    mcbtAfterRun == null ? "なし" : mcbtAfterRun.targetsText(), prune);
            mcbtPruneBox = prune ? box : null;
            mcbtPruneBlueprint = prune ? bp : null;
            cir.setReturnValue(TorchState.AFTER);
        } catch (Throwable t) {
            TorchSupport.failed(t);
        }
    }

    @Unique
    private IAIState mcbt$stepDuring() {
        TorchSupport.Run before = mcbtRun;
        IAIState s = mcbt$step(AIWorkerState.BUILDING_STEP);
        if (s != null && before != null) {
            for (BlockPos p : before.skippedPositions()) mcbtSkipped.add(p.asLong());
            TorchSupport.info("工事中の松明の作業が終わりました（{}）", before.summary());
            // 1 本も置けなかったときは、しばらく工事に専念する。
            if (before.placedCount() == 0) mcbtNextDuringCheck = worker.level().getGameTime() + 30 * 20L;
        }
        return s;
    }

    @Unique
    private IAIState mcbt$resumeAfter() {
        TorchSupport.info("中断されていた完成後の作業を再開します");
        return TorchState.AFTER;
    }

    @Unique
    private IAIState mcbt$stepAfter() {
        // 置く作業 → 要らない松明を外す作業、の順に行う。
        if (!mcbtAfterPending || TorchSupport.isDisabled()) return mcbt$endAfter();
        mcbtAfterTicksLeft -= TorchSupport.TICK_RATE;
        if (mcbtAfterTicksLeft <= 0) {
            TorchSupport.info("完成後の作業が時間切れなので、あきらめて待機に戻ります（{}）",
                    mcbtAfterRun == null ? "実行中なし" : mcbtAfterRun.summary());
            return mcbt$endAfter();
        }
        try {
            if (mcbtAfterRun != null) {
                if (!mcbt$runStep(mcbtAfterRun)) return null;
                TorchSupport.info("完成後の作業が終わりました（{}）", mcbtAfterRun.summary());
                mcbtAfterRun = null;
            }
            TorchPlanner.Box box = mcbtPruneBox;
            Blueprint bp = mcbtPruneBlueprint;
            mcbtPruneBox = null;
            mcbtPruneBlueprint = null;
            if (box != null && bp != null) {
                BlockPos min = new BlockPos(box.minX(), box.minY(), box.minZ());
                mcbtAfterRun = TorchSupport.planPrune(worker.level(), box, bp, min, worker.blockPosition());
                if (mcbtAfterRun != null) {
                    TorchSupport.info("要らない松明を外します（{}、場所 {}）", mcbtAfterRun.summary(), mcbtAfterRun.targetsText());
                    return null;
                }
                TorchSupport.info("外す松明はありませんでした");
            }
        } catch (Throwable t) {
            TorchSupport.failed(t);
        }
        return mcbt$endAfter();
    }

    @Unique
    private IAIState mcbt$endAfter() {
        mcbtAfterPending = false;
        mcbtAfterRun = null;
        mcbtPruneBox = null;
        mcbtPruneBlueprint = null;
        return AIWorkerState.IDLE;
    }

    @Unique
    private boolean mcbt$runStep(TorchSupport.Run run) {
        return run.step(worker, (n, min) -> checkIfRequestForItemExistOrCreateAsync(new ItemStack(Items.TORCH), n, min));
    }

    @Unique
    private IAIState mcbt$step(IAIState next) {
        TorchSupport.Run run = mcbtRun;
        if (run == null) return next;
        try {
            if (mcbt$runStep(run)) {
                mcbtRun = null;
                return next;
            }
            return null; // 同じ状態のまま、次の tick でまた呼ばれる
        } catch (Throwable t) {
            TorchSupport.failed(t);
            mcbtRun = null;
            return next;
        }
    }
}
