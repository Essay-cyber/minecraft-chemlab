package com.yourmod.chemlab.core.model;

import com.yourmod.chemlab.ChemLabMod;
import net.minecraft.resources.ResourceLocation;

/**
 * 20 种高校与化学实验室国标安全警示标志（对应参考图 4×5 标准警示表）
 */
public enum HazardSignType {
    BIOHAZARD("biohazard", "生物安全", 0xFFEB00),
    INFECTION("infection", "当心感染", 0xFFDC00),
    FLAMMABLE_LIQUID("flammable_liquid", "易燃液体", 0xE52521),
    FLAMMABLE_GAS("flammable_gas", "易燃气体", 0xE52521),
    FLAMMABLE_SOLID("flammable_solid", "易燃固体", 0xE52521),
    SPONTANEOUS("spontaneous", "自燃物品", 0xF07818),
    WET_FLAMMABLE("wet_flammable", "遇湿易燃", 0x00A6E8),
    OXIDIZER("oxidizer", "氧化剂", 0xFFDC00),
    ORGANIC_PEROXIDE("organic_peroxide", "有机过氧化物", 0xFFE633),
    HIGHLY_TOXIC("highly_toxic", "剧毒品", 0x3A3F47),
    TOXIC("toxic", "毒害品", 0xE02424),
    TOXIC_GAS("toxic_gas", "有毒气体", 0x3A3F47),
    EXPLOSIVE("explosive", "爆炸品", 0xF06818),
    CARCINOGEN("carcinogen", "致癌物质", 0x262B33),
    CORROSIVE("corrosive", "腐蚀品", 0x2F3540),
    RADIATION("radiation", "当心电离辐射", 0xFFDC00),
    LASER("laser", "当心激光", 0xFFDC00),
    MICROWAVE("microwave", "当心微波", 0xFFDC00),
    HIGH_PRESSURE("high_pressure", "高压装置", 0xE8C820),
    UV("uv", "当心紫外线", 0xFFE600);

    private final String id;
    private final String nameZh;
    private final int accentRgb;
    private final ResourceLocation texture;

    HazardSignType(String id, String nameZh, int accentRgb) {
        this.id = id;
        this.nameZh = nameZh;
        this.accentRgb = accentRgb;
        this.texture = new ResourceLocation(ChemLabMod.MOD_ID, "textures/sign/hazard_" + id + ".png");
    }

    public String getId() { return id; }
    public String getNameZh() { return nameZh; }
    public int getAccentRgb() { return accentRgb; }
    public ResourceLocation getTexture() { return texture; }

    public HazardSignType next() {
        HazardSignType[] all = values();
        return all[(ordinal() + 1) % all.length];
    }

    public static HazardSignType byId(String id) {
        if (id == null) return FLAMMABLE_LIQUID;
        for (HazardSignType t : values()) {
            if (t.id.equals(id)) return t;
        }
        return FLAMMABLE_LIQUID;
    }

    public static HazardSignType byIndex(int idx) {
        HazardSignType[] all = values();
        return all[Math.floorMod(idx, all.length)];
    }
}
