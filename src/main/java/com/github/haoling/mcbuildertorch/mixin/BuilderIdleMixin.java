package com.github.haoling.mcbuildertorch.mixin;

import com.github.haoling.mcbuildertorch.AfterWork;
import com.minecolonies.core.entity.ai.workers.builder.EntityAIStructureBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 次の工事の予定が無い建築士は「暇」と判定され、仕事の AI が動かなくなる。
 * 完成後の松明の作業が残っている間は、暇ではないことにする。
 */
@Mixin(EntityAIStructureBuilder.class)
public abstract class BuilderIdleMixin {
    @Inject(method = "canGoIdle", at = @At("HEAD"), cancellable = true)
    private void mcbt$stayForAfterWork(CallbackInfoReturnable<Boolean> cir) {
        if (((Object) this) instanceof AfterWork work && work.mcbt$hasAfterWork()) cir.setReturnValue(false);
    }
}
