package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.core.chemistry.ChemAnalyticsHelper;
import com.yourmod.chemlab.core.chemistry.UnstableSpeciesHelper;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.*;

/**
 * 硅胶层析柱 BlockEntity：
 * 按正相硅胶极性顺序（由弱极性到强极性）自动分离有机化合物混合物，
 * 并在柱体中实时可视化彩色色谱带，支持分段洗脱接取高纯单一组分。
 */
public class ChromatographyColumnBlockEntity extends BlockEntity {
    public static final String[] ELUENT_NAMES = {
            "石油醚 (PE)", "PE : EA = 10:1", "PE : EA = 4:1", "PE : EA = 1:1", "纯乙酸乙酯 (EA)", "DCM : MeOH = 10:1"
    };

    private final Mixture loadedMix = new Mixture();
    private int eluentLevel = 2; // 默认 PE:EA 4:1
    private final List<Integer> bandColors = new ArrayList<>();

    public ChromatographyColumnBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.CHROMATOGRAPHY_COLUMN.get(), pos, state);
    }

    public Mixture getLoadedMix() { return loadedMix; }
    public int getEluentLevel() { return eluentLevel; }
    public String getEluentName() { return ELUENT_NAMES[Math.max(0, Math.min(ELUENT_NAMES.length - 1, eluentLevel))]; }
    public List<Integer> getBandColors() { return bandColors; }

    public void loadSample(Mixture mix) {
        if (mix == null || mix.isEmpty()) return;
        loadedMix.mergeFrom(mix);
        UnstableSpeciesHelper.decomposeNonIsolableForIsolation(loadedMix);
        recomputeBandsAndSync();
    }

    public void cycleEluent() {
        eluentLevel = (eluentLevel + 1) % ELUENT_NAMES.length;
        recomputeBandsAndSync();
    }

    public void setEluentLevel(int lvl) {
        eluentLevel = Math.max(0, Math.min(ELUENT_NAMES.length - 1, lvl));
        recomputeBandsAndSync();
    }

    public void clearAll() {
        loadedMix.clear();
        recomputeBandsAndSync();
    }

    /** 按当前洗脱剂极性，洗脱柱内极性最弱（最先到达底部）的单一组分 */
    @Nullable
    public ElutedFraction eluteNextFraction() {
        if (loadedMix.isEmpty()) return null;
        String weakest = null;
        double minPol = Double.MAX_VALUE;
        for (String smi : loadedMix.getPresentSpecies()) {
            double pol = ChemAnalyticsHelper.estimatePolarity(smi);
            if (pol < minPol) {
                minPol = pol;
                weakest = smi;
            }
        }
        if (weakest == null) return null;
        double rf = ChemAnalyticsHelper.computeTlcRf(weakest, eluentLevel);
        // 如果洗脱剂极性太弱导致 Rf < 0.08，提示需要提高洗脱剂极性
        if (rf < 0.08 && eluentLevel < ELUENT_NAMES.length - 1) {
            return new ElutedFraction(weakest, 0.0, rf, false);
        }
        double mol = loadedMix.getMoles(weakest);
        loadedMix.consumeSpecies(weakest, mol);
        recomputeBandsAndSync();
        return new ElutedFraction(weakest, mol, rf, true);
    }

    public record ElutedFraction(String smiles, double moles, double rf, boolean eluted) {}

    private void recomputeBandsAndSync() {
        bandColors.clear();
        List<String> sorted = new ArrayList<>(loadedMix.getPresentSpecies());
        sorted.sort(Comparator.comparingDouble(ChemAnalyticsHelper::estimatePolarity));
        for (int i = 0; i < Math.min(5, sorted.size()); i++) {
            String smi = sorted.get(i);
            int rgb = ChemDatabase.getInstance().getCompound(smi)
                    .map(CompoundInfo::colorRgb).orElse(0xD89A48);
            // 若是无色有机化合物，给色谱带一个微弱可见的琥珀/青灰示踪色调方便观察分层
            if (rgb == 0xFFFFFF || rgb == 0xE8F4FA) {
                int[] tracePalette = {0xD8A24A, 0x62A8D8, 0x8AC46A, 0xC878A8, 0xE07850};
                rgb = tracePalette[i % tracePalette.length];
            }
            bandColors.add(rgb);
        }
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.put("Mix", loadedMix.saveToTag());
        tag.putInt("Eluent", eluentLevel);
        tag.putIntArray("Bands", bandColors.stream().mapToInt(Integer::intValue).toArray());
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.contains("Mix")) loadedMix.loadFromTag(tag.getCompound("Mix"));
        eluentLevel = tag.contains("Eluent") ? tag.getInt("Eluent") : 2;
        bandColors.clear();
        if (tag.contains("Bands")) {
            for (int c : tag.getIntArray("Bands")) bandColors.add(c);
        }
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
