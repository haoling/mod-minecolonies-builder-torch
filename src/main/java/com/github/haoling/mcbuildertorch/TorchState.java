package com.github.haoling.mcbuildertorch;

import com.minecolonies.api.entity.ai.statemachine.states.IAIState;

/** 建築士の AI に足す状態。 */
public enum TorchState implements IAIState {
    DURING,
    AFTER;

    @Override
    public boolean isOkayToEat() {
        return true;
    }
}
