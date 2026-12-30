package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.core.model.HazardSignType;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;

/**
 * 实验室安全信息卡 BlockEntity（复刻国内高校实验室安全信息牌，支持全字段自定义持久化与联机同步）
 */
public class LabInfoBoardBlockEntity extends BlockEntity {
    public static final String[] RISK_GRADES = {
            "一级安全风险(高危)",
            "二级安全风险(较高)",
            "三级安全风险(一般)",
            "四级安全风险(低危)"
    };
    public static final int[] RISK_COLORS = {
            0xFFD93025, // 一级红
            0xFFE67E22, // 二级橙
            0xFFD4A017, // 三级黄
            0xFF1E88E5  // 四级蓝
    };
    public static final String[] EXTINGUISH_LABELS = {
            "禁止用水", "沙土掩埋", "干粉", "水基型", "二氧化碳"
    };

    private String labName = "有机合成化学实验室";
    private String labCategory = "有机化学实验室";
    private int riskGrade = 1; // 默认二级
    private String leaderName = "待填写";
    private String phone = "119 / 120";
    private String emergencyPhone = "校内火警: 119  急救: 120";
    private String notes = "进入请佩戴护目镜与实验服，危险反应须在通风橱内操作";
    private int extinguishMask = 0b10101; // 默认勾选：禁止用水 + 干粉 + 二氧化碳
    private final int[] hazardSlots = {
            HazardSignType.FLAMMABLE_LIQUID.ordinal(),
            HazardSignType.CORROSIVE.ordinal(),
            HazardSignType.HIGHLY_TOXIC.ordinal(),
            HazardSignType.TOXIC_GAS.ordinal()
    };

    public LabInfoBoardBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public LabInfoBoardBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.LAB_INFO_BOARD.get(), pos, state);
    }

    public String getLabName() { return labName; }
    public String getLabCategory() { return labCategory; }
    public int getRiskGrade() { return riskGrade; }
    public String getRiskGradeLabel() { return RISK_GRADES[Math.max(0, Math.min(riskGrade, RISK_GRADES.length - 1))]; }
    public int getRiskGradeColor() { return RISK_COLORS[Math.max(0, Math.min(riskGrade, RISK_COLORS.length - 1))]; }
    public String getLeaderName() { return leaderName; }
    public String getPhone() { return phone; }
    public String getEmergencyPhone() { return emergencyPhone; }
    public String getNotes() { return notes; }
    public int getExtinguishMask() { return extinguishMask; }
    public int[] getHazardSlots() { return hazardSlots.clone(); }

    public void setLeaderName(String name) {
        this.leaderName = clampStr(name, 24);
        sync();
    }

    public void applyUpdate(String labName, String labCategory, int riskGrade,
                            String leaderName, String phone, String emergencyPhone,
                            String notes, int extinguishMask, int[] slots) {
        this.labName = clampStr(labName, 36);
        this.labCategory = clampStr(labCategory, 24);
        this.riskGrade = Math.max(0, Math.min(riskGrade, RISK_GRADES.length - 1));
        this.leaderName = clampStr(leaderName, 24);
        this.phone = clampStr(phone, 24);
        this.emergencyPhone = clampStr(emergencyPhone, 40);
        this.notes = clampStr(notes, 64);
        this.extinguishMask = extinguishMask & 0x1F;
        if (slots != null) {
            int maxOrd = HazardSignType.values().length - 1;
            for (int i = 0; i < 4 && i < slots.length; i++) {
                this.hazardSlots[i] = slots[i] < 0 ? -1 : Math.min(slots[i], maxOrd);
            }
        }
        sync();
    }

    private static String clampStr(String s, int maxLen) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() > maxLen ? t.substring(0, maxLen) : t;
    }

    private void sync() {
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState st = getBlockState();
            level.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putString("LabName", labName);
        tag.putString("LabCategory", labCategory);
        tag.putInt("RiskGrade", riskGrade);
        tag.putString("LeaderName", leaderName);
        tag.putString("Phone", phone);
        tag.putString("EmergencyPhone", emergencyPhone);
        tag.putString("Notes", notes);
        tag.putInt("ExtinguishMask", extinguishMask);
        tag.putIntArray("HazardSlots", hazardSlots);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.contains("LabName")) labName = tag.getString("LabName");
        if (tag.contains("LabCategory")) labCategory = tag.getString("LabCategory");
        if (tag.contains("RiskGrade")) riskGrade = Math.max(0, Math.min(tag.getInt("RiskGrade"), RISK_GRADES.length - 1));
        if (tag.contains("LeaderName")) leaderName = tag.getString("LeaderName");
        if (tag.contains("Phone")) phone = tag.getString("Phone");
        if (tag.contains("EmergencyPhone")) emergencyPhone = tag.getString("EmergencyPhone");
        if (tag.contains("Notes")) notes = tag.getString("Notes");
        if (tag.contains("ExtinguishMask")) extinguishMask = tag.getInt("ExtinguishMask") & 0x1F;
        if (tag.contains("HazardSlots")) {
            int[] arr = tag.getIntArray("HazardSlots");
            for (int i = 0; i < 4 && i < arr.length; i++) {
                hazardSlots[i] = arr[i];
            }
        }
    }

    @Override
    public CompoundTag getUpdateTag() {
        return saveWithoutMetadata();
    }

    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
