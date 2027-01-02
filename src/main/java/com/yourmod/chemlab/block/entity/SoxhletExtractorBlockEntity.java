package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.LabStandBlock;
import com.yourmod.chemlab.core.chemistry.ChemAnalyticsHelper;
import com.yourmod.chemlab.core.chemistry.UnstableSpeciesHelper;
import com.yourmod.chemlab.core.model.ILabHeatSource;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;

/**
 * 索氏提取器 BlockEntity（连续回流-虹吸固体萃取装置）：
 * - 下方有加热热源（>= 65°C）且装入待提取原料/粗品后，液面缓慢上升至满管后触发虹吸归入底部接收瓶
 * - 支持原版天然原料（可可豆->咖啡因、树叶/花->天然香精油/芳醇、甜菜/苹果->有机酸/糖、煤炭->芳烃）以及粗品混合物提取有机组分
 */
public class SoxhletExtractorBlockEntity extends BlockEntity {
    private final Mixture flaskExtract = new Mixture();
    private String thimbleTargetSmiles = "";
    private String thimbleLabel = "";
    private double remainingExtractMoles = 0.0;
    private float siphonLevel = 0.0f; // 0..1 虹吸液面可视化
    private int cycleCount = 0;

    public SoxhletExtractorBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.SOXHLET_EXTRACTOR.get(), pos, state);
    }

    public Mixture getFlaskExtract() { return flaskExtract; }
    public String getThimbleLabel() { return thimbleLabel; }
    public double getRemainingExtractMoles() { return remainingExtractMoles; }
    public float getSiphonLevel() { return siphonLevel; }
    public int getCycleCount() { return cycleCount; }

    public boolean loadRawMaterial(ItemStack stack) {
        if (remainingExtractMoles > 0.05) return false;
        Item item = stack.getItem();
        if (item == Items.COCOA_BEANS) {
            thimbleTargetSmiles = "Cn1cnc2c1c(=O)n(C)c(=O)n2C";
            thimbleLabel = "可可豆粗粉 (咖啡因)";
            remainingExtractMoles = 0.60;
        } else if (item == Items.SWEET_BERRIES || item == Items.APPLE) {
            thimbleTargetSmiles = "O=C(O)c1ccccc1O";
            thimbleLabel = "植物果皮 (水杨酸)";
            remainingExtractMoles = 0.60;
        } else if (item == Items.COAL || item == Items.CHARCOAL) {
            thimbleTargetSmiles = "c1ccc2ccccc2c1";
            thimbleLabel = "煤焦油滤纸包 (萘)";
            remainingExtractMoles = 0.80;
        } else if (item == Items.OAK_LEAVES || item == Items.SPRUCE_LEAVES || item == Items.BIRCH_LEAVES
                || item == Items.DANDELION || item == Items.POPPY) {
            thimbleTargetSmiles = "CC1(C)C2CCC1(C)C(=O)C2";
            thimbleLabel = "植物叶片滤纸包 (天然樟脑)";
            remainingExtractMoles = 0.65;
        } else if (item == Items.SUGAR || item == Items.HONEY_BOTTLE) {
            thimbleTargetSmiles = "OCC1OC(O)C(O)C(O)C1O";
            thimbleLabel = "天然糖料包 (葡萄糖)";
            remainingExtractMoles = 0.80;
        } else {
            return false;
        }
        siphonLevel = 0.0f;
        cycleCount = 0;
        sync();
        return true;
    }

    public boolean loadMixtureIntoThimble(Mixture mix) {
        if (mix == null || mix.isEmpty() || remainingExtractMoles > 0.05) return false;
        Mixture cleaned = mix.copy();
        UnstableSpeciesHelper.decomposeNonIsolableForIsolation(cleaned);
        // 挑选混合物中极性最弱的非水/非离子盐有机组分作为主萃目标
        String best = null;
        double minPol = Double.MAX_VALUE;
        for (String smi : cleaned.getPresentSpecies()) {
            if ("O".equals(smi)) continue;
            if (smi.contains(".") && (smi.contains("+") || smi.contains("-"))) continue;
            double pol = ChemAnalyticsHelper.estimatePolarity(smi);
            if (pol < minPol) { minPol = pol; best = smi; }
        }
        if (best == null) return false;
        thimbleTargetSmiles = best;
        thimbleLabel = "粗品滤纸套管";
        remainingExtractMoles = cleaned.getMoles(best);
        siphonLevel = 0.0f;
        cycleCount = 0;
        sync();
        return true;
    }

    public Mixture takeExtract() {
        Mixture out = flaskExtract.copy();
        flaskExtract.clear();
        sync();
        return out;
    }

    public void clearAll() {
        flaskExtract.clear();
        thimbleTargetSmiles = "";
        thimbleLabel = "";
        remainingExtractMoles = 0.0;
        siphonLevel = 0.0f;
        cycleCount = 0;
        sync();
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, SoxhletExtractorBlockEntity be) {
        if (level.isClientSide || be.remainingExtractMoles <= 0.005 || be.thimbleTargetSmiles.isEmpty()) return;
        if (level.getGameTime() % 10 != 0) return;

        boolean heated = false;
        if (level.getBlockEntity(pos.below()) instanceof ILabHeatSource heater) {
            heated = heater.isHeatingActive() && heater.getEffectiveTargetTempK() >= 338.15; // >= 65°C
        } else if (level.getBlockState(pos.below()).getBlock() instanceof LabStandBlock
                && level.getBlockEntity(pos.below(2)) instanceof ILabHeatSource lampHeater) {
            heated = lampHeater.isHeatingActive() && lampHeater.getEffectiveTargetTempK() >= 338.15;
        }
        if (!heated) return;

        be.siphonLevel += 0.14f;
        if (be.siphonLevel >= 1.0f) {
            // 虹吸触发：将萃取液瞬间回流进底部圆底瓶！
            be.siphonLevel = 0.0f;
            be.cycleCount++;
            double chunk = Math.min(be.remainingExtractMoles, 0.20);
            be.remainingExtractMoles -= chunk;
            be.flaskExtract.addSpecies(be.thimbleTargetSmiles, chunk, Mixture.ROOM_TEMP_K);
            if (be.remainingExtractMoles <= 0.005) {
                be.remainingExtractMoles = 0.0;
                be.thimbleTargetSmiles = "";
                be.thimbleLabel = "";
            }
            if (level instanceof ServerLevel sl) {
                sl.sendParticles(ParticleTypes.DRIPPING_WATER, pos.getX() + 0.5, pos.getY() + 0.35, pos.getZ() + 0.5,
                        5, 0.08, 0.04, 0.08, 0.0);
            }
        }
        be.sync();
    }

    private void sync() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.put("Extract", flaskExtract.saveToTag());
        tag.putString("Target", thimbleTargetSmiles);
        tag.putString("Label", thimbleLabel);
        tag.putDouble("Rem", remainingExtractMoles);
        tag.putFloat("Siphon", siphonLevel);
        tag.putInt("Cycles", cycleCount);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.contains("Extract")) flaskExtract.loadFromTag(tag.getCompound("Extract"));
        thimbleTargetSmiles = tag.getString("Target");
        thimbleLabel = tag.getString("Label");
        remainingExtractMoles = tag.getDouble("Rem");
        siphonLevel = tag.getFloat("Siphon");
        cycleCount = tag.getInt("Cycles");
    }

    @Override
    public CompoundTag getUpdateTag() { return saveWithoutMetadata(); }

    @Override
    public AABB getRenderBoundingBox() {
        return new AABB(worldPosition.offset(-1, -1, -1), worldPosition.offset(2, 2, 2));
    }

    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
