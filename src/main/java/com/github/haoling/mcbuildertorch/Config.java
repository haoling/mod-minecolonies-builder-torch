package com.github.haoling.mcbuildertorch;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class Config {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue DURING;
    public static final ModConfigSpec.BooleanValue AFTER;
    public static final ModConfigSpec.BooleanValue PRUNE;
    public static final ModConfigSpec.IntValue MAX_REMOVALS_PER_RUN;
    public static final ModConfigSpec.IntValue AFTER_MAX_SECONDS;
    public static final ModConfigSpec.BooleanValue FREE_TORCHES;
    public static final ModConfigSpec.IntValue LIGHT_THRESHOLD;
    public static final ModConfigSpec.IntValue MAX_TORCHES_PER_RUN;
    public static final ModConfigSpec.IntValue DURING_INTERVAL_SECONDS;
    public static final ModConfigSpec.IntValue WALK_TIMEOUT_SECONDS;
    public static final ModConfigSpec.IntValue WAIT_FOR_TORCH_SECONDS;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        DURING = b.comment("工事中に、設計図で空気の所（床ができたあとの部屋の中など）の暗い所へ松明を置く。")
                .define("during", true);
        AFTER = b.comment("完成後に、枠の中の暗い所へ松明を置く。").define("after", true);
        PRUNE = b.comment("完成後に、設計図に無い松明のうち、外しても lightThreshold を下回る場所が増えないものを外す。")
                .define("pruneAfter", true);
        MAX_REMOVALS_PER_RUN = b.comment("1 回の作業で外す松明の最大数。").defineInRange("maxRemovalsPerRun", 64, 1, 512);
        AFTER_MAX_SECONDS = b.comment("完成後の作業（置く・外す）全体にかける最長の時間（秒）。超えたら、残りをあきらめて待機に戻る。")
                .defineInRange("afterMaxSeconds", 180, 5, 3600);
        FREE_TORCHES = b.comment("true なら、松明を持っていなくても置く（無料）。false なら、建築士の持ち物から使い、無ければ依頼を出す。")
                .define("freeTorches", false);
        LIGHT_THRESHOLD = b.comment("ブロックの明るさがこの値より低い所に置く。大きいほど、松明が増える。")
                .defineInRange("lightThreshold", 7, 1, 14);
        MAX_TORCHES_PER_RUN = b.comment("1 回の作業で置く松明の最大数。").defineInRange("maxTorchesPerRun", 24, 1, 256);
        DURING_INTERVAL_SECONDS = b.comment("工事中に、暗い所が無いか確かめる間隔（秒）。")
                .defineInRange("duringIntervalSeconds", 20, 5, 600);
        WALK_TIMEOUT_SECONDS = b.comment("1 か所に着くまで待つ最長の時間（秒）。超えたら、その場所を飛ばす。")
                .defineInRange("walkTimeoutSeconds", 6, 2, 120);
        WAIT_FOR_TORCH_SECONDS = b.comment("松明が届くのを待つ最長の時間（秒）。超えたら、今回は置かずに工事を続ける。")
                .defineInRange("waitForTorchSeconds", 30, 1, 600);
        SPEC = b.build();
    }

    private Config() {}
}
