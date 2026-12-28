package com.github.haoling.mcbuildertorch;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;

/** 建築士が、建築の前・途中・後に、暗い所へ松明を置く。本体は mixin 側にある。 */
@Mod(McBuilderTorch.MOD_ID)
public class McBuilderTorch {
    public static final String MOD_ID = "mcbuildertorch";

    public McBuilderTorch(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.SERVER, Config.SPEC);
    }
}
