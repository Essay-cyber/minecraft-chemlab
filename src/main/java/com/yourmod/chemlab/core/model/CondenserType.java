package com.yourmod.chemlab.core.model;

import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.Locale;

/**
 * 烧瓶顶部标准磨口装配装置：
 * - LIEBIG (直形冷凝管)：蒸馏收集
 * - ALLIHN (球形冷凝管)：标准回流
 * - GRAHAM (蛇形冷凝管)：深冷强效回流
 * - DISTILLATION_HEAD (磨口蒸馏头)：75° 精密分馏接头，高纯度按沸点蒸馏收集（配合真空泵可低温减压蒸馏）
 * - STOPPER (磨口玻璃塞)：物理密封瓶口，用于密闭加压或防挥发
 */
public enum CondenserType implements StringRepresentable {
    NONE("none", "未装配", "敞口", "无顶部装置，高于沸点组分将直接挥发逸散"),
    LIEBIG("liebig", "直形冷凝管", "蒸馏收集", "冷凝并收集混合蒸气，馏分通常富集易挥发组分"),
    ALLIHN("allihn", "球形冷凝管", "标准回流", "串珠球泡防液泛，适合沸点 ≥ 50°C 常见有机溶剂无损回流"),
    GRAHAM("graham", "蛇形冷凝管", "深冷回流", "螺旋盘管超大换热面积，极低沸点易挥发溶剂 100% 零损耗回流"),
    DISTILLATION_HEAD("distillation_head", "磨口蒸馏头", "精密分馏", "75° 带测温口分馏接头，富集易挥发组分，可配合真空泵减压蒸馏"),
    CLAISEN_HEAD("claisen_head", "克莱森蒸馏头", "减压防暴沸", "双颈克莱森蒸馏头（含拉丝毛细管与测温口），专用于减压蒸馏防暴沸与高沸点提纯"),
    STOPPER("stopper", "磨口玻璃塞", "物理密封", "磨砂玻璃塞严密封口，形成密闭反应体系并防止溶剂挥发"),
    VIGREUX("vigreux", "刺形分馏柱", "高塔板分馏", "内置多级刺形回流凸起，等效多块理论塔板，精准分离沸点接近的有机混合物"),
    DEAN_STARK("dean_stark", "Dean-Stark 分水器", "共沸除水", "利用甲苯/苯共沸带水实时分离生成的水，强效推动酯化/缩合等脱水可逆反应平衡"),
    DRYING_TUBE("drying_tube", "硅胶干燥管", "防潮保护", "装填变色硅胶/无水氯化钙的防潮管，隔绝空气湿气保护对水敏感的敞口反应"),
    RUBBER_SEPTUM("rubber_septum", "橡胶翻口塞", "穿刺气密", "气密自封翻口塞，配合玻璃注射器无破气穿刺加料/取样，维持无水无氧气氛"),
    OVERHEAD_STIRRER("overhead_stirrer", "顶置机械搅拌器", "强力搅拌", "大扭矩顶置电动搅拌桨，无需磁子即可强力搅拌高黏度/大体积体系，反应显著提速"),
    DROPPING_FUNNEL("dropping_funnel", "恒压滴液漏斗", "恒压滴加", "带侧支压力平衡管的磨口滴液漏斗，可匀速滴加试剂，平稳驾驭强放热与密闭反应");

    private final String id;
    private final String nameZh;
    private final String roleBadge;
    private final String descriptionZh;

    CondenserType(String id, String nameZh, String roleBadge, String descriptionZh) {
        this.id = id;
        this.nameZh = nameZh;
        this.roleBadge = roleBadge;
        this.descriptionZh = descriptionZh;
    }

    @Override
    public String getSerializedName() {
        return id;
    }

    public String getId() {
        return id;
    }

    public String getNameZh() {
        return nameZh;
    }

    public String getRoleBadge() {
        return roleBadge;
    }

    public String getDescriptionZh() {
        return descriptionZh;
    }

    public boolean isPresent() {
        return this != NONE;
    }

    public boolean isRefluxType() {
        return this == ALLIHN || this == GRAHAM || this == DEAN_STARK;
    }

    public boolean isDistillationType() {
        return this == LIEBIG || this == DISTILLATION_HEAD || this == CLAISEN_HEAD || this == VIGREUX;
    }

    public boolean isStopper() {
        return this == STOPPER || this == RUBBER_SEPTUM;
    }

    public boolean isRubberSeptum() {
        return this == RUBBER_SEPTUM;
    }

    public boolean isDryingTube() {
        return this == DRYING_TUBE;
    }

    public boolean isOverheadStirrer() {
        return this == OVERHEAD_STIRRER;
    }

    public boolean isDeanStark() {
        return this == DEAN_STARK;
    }

    public boolean isVigreux() {
        return this == VIGREUX;
    }

    public boolean needsCoolingWater() {
        return this == LIEBIG || this == ALLIHN || this == GRAHAM
                || this == DISTILLATION_HEAD || this == CLAISEN_HEAD
                || this == VIGREUX || this == DEAN_STARK;
    }

    /** 是否支持在主顶口配件上继续串接副冷凝管（蒸馏头/克莱森头/刺形分馏柱 + 直型冷凝管；Dean-Stark 分水器 + 球形/蛇形冷凝管） */
    public static boolean canAttachSecondary(CondenserType primary, CondenserType secondary) {
        if (primary == null || secondary == null) return false;
        if ((primary == DISTILLATION_HEAD || primary == CLAISEN_HEAD || primary == VIGREUX)
                && secondary == LIEBIG) {
            return true;
        }
        return primary == DEAN_STARK && (secondary == ALLIHN || secondary == GRAHAM);
    }

    public ItemStack toItemStack() {
        Item item = switch (this) {
            case LIEBIG -> ModItems.CONDENSER_LIEBIG.get();
            case ALLIHN -> ModItems.CONDENSER_ALLIHN.get();
            case GRAHAM -> ModItems.CONDENSER_GRAHAM.get();
            case DISTILLATION_HEAD -> ModItems.DISTILLATION_HEAD.get();
            case CLAISEN_HEAD -> ModItems.CLAISEN_HEAD.get();
            case STOPPER -> ModItems.GLASS_STOPPER.get();
            case VIGREUX -> ModItems.VIGREUX_COLUMN.get();
            case DEAN_STARK -> ModItems.DEAN_STARK_TRAP.get();
            case DRYING_TUBE -> ModItems.DRYING_TUBE.get();
            case RUBBER_SEPTUM -> ModItems.RUBBER_SEPTUM.get();
            case OVERHEAD_STIRRER -> ModItems.OVERHEAD_STIRRER.get();
            case DROPPING_FUNNEL -> ModItems.DROPPING_FUNNEL.get();
            case NONE -> null;
        };
        return item == null ? ItemStack.EMPTY : new ItemStack(item);
    }

    public static CondenserType byId(@Nullable String id) {
        if (id == null || id.isBlank()) return NONE;
        String lower = id.toLowerCase(Locale.ROOT);
        for (CondenserType t : values()) {
            if (t.id.equals(lower)) return t;
        }
        return NONE;
    }
}
