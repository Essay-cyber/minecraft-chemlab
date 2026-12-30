package com.yourmod.chemlab.core.model;

import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.Locale;

/**
 * 现实有机化学实验室常见 PTFE 磁力搅拌子形状及动力学特性
 */
public enum StirBarShape {
    NONE("none", "未放入", "未放入磁力搅拌子", 1.00, 0.15),
    OLIVE("olive", "橄榄形搅拌子", "贴合圆底烧瓶弧底，低跳动、极佳均质混合", 1.45, 0.24),
    OCTAGONAL("octagonal", "八角形搅拌子", "经典带中枢环八角柱，低摩擦强涡流", 1.30, 0.21),
    CROSS("cross", "十字形搅拌子", "四叶高稳态构型，适合高黏度与深层搅拌", 1.35, 0.22),
    TRIANGULAR("triangular", "三角形搅拌子", "楔形刮底截面，有效防止沉淀结块粘壁", 1.25, 0.20),
    GEAR("gear", "齿轮形搅拌子", "高剪切多齿构型，快速分散两相乳液", 1.50, 0.25);

    private final String id;
    private final String nameZh;
    private final String descriptionZh;
    private final double reactionRateMultiplier;
    private final double heatTransferRate;

    StirBarShape(String id, String nameZh, String descriptionZh,
                 double reactionRateMultiplier, double heatTransferRate) {
        this.id = id;
        this.nameZh = nameZh;
        this.descriptionZh = descriptionZh;
        this.reactionRateMultiplier = reactionRateMultiplier;
        this.heatTransferRate = heatTransferRate;
    }

    public String getId() {
        return id;
    }

    public String getNameZh() {
        return nameZh;
    }

    public String getDescriptionZh() {
        return descriptionZh;
    }

    public double getReactionRateMultiplier() {
        return reactionRateMultiplier;
    }

    public double getHeatTransferRate() {
        return heatTransferRate;
    }

    public boolean isPresent() {
        return this != NONE;
    }

    public ItemStack toItemStack() {
        Item item = switch (this) {
            case OLIVE -> ModItems.STIR_BAR_OLIVE.get();
            case OCTAGONAL -> ModItems.STIR_BAR_OCTAGONAL.get();
            case CROSS -> ModItems.STIR_BAR_CROSS.get();
            case TRIANGULAR -> ModItems.STIR_BAR_TRIANGULAR.get();
            case GEAR -> ModItems.STIR_BAR_GEAR.get();
            case NONE -> null;
        };
        return item == null ? ItemStack.EMPTY : new ItemStack(item);
    }

    public static StirBarShape byId(@Nullable String id) {
        if (id == null || id.isBlank()) return NONE;
        String lower = id.toLowerCase(Locale.ROOT);
        for (StirBarShape shape : values()) {
            if (shape.id.equals(lower)) return shape;
        }
        return NONE;
    }
}
