package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.client.screen.NmrSpectraScreen;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.GasCylinderBlockItem;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.item.TestTubeItem;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 大型 600 MHz 超导核磁共振波谱仪主控 BlockEntity：
 * - 保存最近 12 次进样采集的核磁谱历史记录（支持在工作站内翻阅、单条删除与一键清空，也支持潜行弹出）
 * - 驱动 SampleCase 自动进样转盘与顶部气动机械臂升降核磁管动画
 */
public class NmrSpectrometerBlockEntity extends BlockEntity {
    public static final int SCAN_ANIM_DURATION = 80;
    public static final int MAX_SCAN_HISTORY = 12;

    public record NmrScanRecord(Mixture mixture, String label) {}

    private final List<NmrScanRecord> scanHistory = new ArrayList<>();
    private int selectedRecordIndex = 0;
    private Mixture loadedMixture = new Mixture();
    private String sampleLabel = "";
    private int scanAnimTicks = 0;

    // 客户端动画插值状态
    private float prevCarouselAngle = 0.0f;
    private float carouselAngle = 0.0f;
    private float prevShuttleProgress = 0.0f;
    private float shuttleProgress = 0.0f;

    public NmrSpectrometerBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public NmrSpectrometerBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.NMR_SPECTROMETER.get(), pos, state);
    }

    public Mixture getLoadedMixture() {
        return loadedMixture;
    }

    public String getSampleLabel() {
        return sampleLabel;
    }

    public List<NmrScanRecord> getScanHistoryCopy() {
        List<NmrScanRecord> out = new ArrayList<>(scanHistory.size());
        for (NmrScanRecord r : scanHistory) {
            out.add(new NmrScanRecord(r.mixture().copy(), r.label()));
        }
        return Collections.unmodifiableList(out);
    }

    public int getSelectedRecordIndex() {
        return selectedRecordIndex;
    }

    public void setSelectedRecordIndex(int idx) {
        if (scanHistory.isEmpty()) {
            selectedRecordIndex = 0;
            refreshCurrentFromHistory();
            syncToClient();
            return;
        }
        selectedRecordIndex = Math.max(0, Math.min(scanHistory.size() - 1, idx));
        refreshCurrentFromHistory();
        syncToClient();
    }

    public boolean deleteScanRecord(int idx) {
        if (scanHistory.isEmpty()) return false;
        int clamped = Math.max(0, Math.min(scanHistory.size() - 1, idx));
        scanHistory.remove(clamped);
        if (scanHistory.isEmpty()) {
            selectedRecordIndex = 0;
            scanAnimTicks = 0;
        } else if (selectedRecordIndex >= scanHistory.size()) {
            selectedRecordIndex = scanHistory.size() - 1;
        }
        refreshCurrentFromHistory();
        syncToClient();
        return true;
    }

    public boolean clearAllScanRecords() {
        if (scanHistory.isEmpty() && !hasSample()) return false;
        scanHistory.clear();
        selectedRecordIndex = 0;
        scanAnimTicks = 0;
        refreshCurrentFromHistory();
        syncToClient();
        return true;
    }

    private void addScanRecord(Mixture sample, String label) {
        String cleanLabel = (label == null || label.isBlank()) ? "待测样品" : label;
        scanHistory.add(0, new NmrScanRecord(sample.copy(), cleanLabel));
        while (scanHistory.size() > MAX_SCAN_HISTORY) {
            scanHistory.remove(scanHistory.size() - 1);
        }
        selectedRecordIndex = 0;
        refreshCurrentFromHistory();
    }

    private void refreshCurrentFromHistory() {
        if (scanHistory.isEmpty()) {
            this.loadedMixture = new Mixture();
            this.sampleLabel = "";
            this.selectedRecordIndex = 0;
            return;
        }
        selectedRecordIndex = Math.max(0, Math.min(scanHistory.size() - 1, selectedRecordIndex));
        NmrScanRecord cur = scanHistory.get(selectedRecordIndex);
        this.loadedMixture = cur.mixture().copy();
        this.sampleLabel = cur.label();
    }

    public boolean hasSample() {
        return !scanHistory.isEmpty() || (loadedMixture != null && !loadedMixture.isEmpty());
    }

    public int getScanAnimTicks() {
        return scanAnimTicks;
    }

    public boolean isScanning() {
        return scanAnimTicks > 0;
    }

    public InteractionResult handleInteract(Player player, InteractionHand hand) {
        if (level == null) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);

        // 1. 手持试剂瓶、试管或气体钢瓶：进样采集 ¹H / ¹³C NMR 波谱
        Mixture sample = null;
        if (held.getItem() instanceof ReagentBottleItem) {
            sample = ReagentBottleItem.readMixture(held);
        } else if (held.getItem() instanceof TestTubeItem) {
            sample = TestTubeItem.getMixture(held);
        } else if (held.getItem() instanceof GasCylinderBlockItem) {
            String gasSmi = GasCylinderBlockItem.getGasSmiles(held);
            double gasMol = GasCylinderBlockItem.getGasMoles(held);
            if (gasSmi != null && gasMol > Mixture.EPSILON_MOLES) {
                sample = new Mixture();
                sample.addSpecies(gasSmi, gasMol, Mixture.ROOM_TEMP_K);
            } else {
                sample = new Mixture();
            }
        }

        if (sample != null) {
            if (sample.isEmpty()) {
                if (!level.isClientSide) {
                    player.displayClientMessage(
                            Component.literal("[600 MHz 核磁共振仪] 样品为空，请手持装有待测物的试剂瓶、试管或气体钢瓶右键进样")
                                    .withStyle(ChatFormatting.YELLOW),
                            true
                    );
                }
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            if (!level.isClientSide) {
                // 先执行光谱解锁判定，再计算记录标签，避免当次刚解锁的新分子仍冻结为“未知化合物 #XXXX”
                if (level instanceof ServerLevel sl) {
                    RealisticSynthesisManager.handleSpectralScan(
                            sl, player instanceof ServerPlayer sp ? sp : null, sample, RealisticSynthesisManager.ScanType.NMR);
                }
                String safeRecordLabel = RealisticSynthesisManager.hasHiddenSpecies(level, sample)
                        ? (sample.getPresentSpecies().size() == 1
                                ? RealisticSynthesisManager.unknownLabel(sample.getPresentSpecies().iterator().next())
                                : "待表征混合物")
                        : held.getHoverName().getString();
                addScanRecord(sample, safeRecordLabel);
                this.scanAnimTicks = SCAN_ANIM_DURATION;
                syncToClient();
                level.playSound(null, worldPosition, SoundEvents.PISTON_EXTEND, SoundSource.BLOCKS, 0.35f, 1.55f);
                level.playSound(null, worldPosition, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.5f, 1.35f);
            } else {
                String safeRecordLabel = RealisticSynthesisManager.hasHiddenSpecies(level, sample)
                        ? (sample.getPresentSpecies().size() == 1
                                ? RealisticSynthesisManager.unknownLabel(sample.getPresentSpecies().iterator().next())
                                : "待表征混合物")
                        : held.getHoverName().getString();
                List<NmrScanRecord> preview = new ArrayList<>();
                preview.add(new NmrScanRecord(sample.copy(), safeRecordLabel));
                for (NmrScanRecord old : scanHistory) {
                    if (preview.size() >= MAX_SCAN_HISTORY) break;
                    preview.add(new NmrScanRecord(old.mixture().copy(), old.label()));
                }
                BlockPos pos = worldPosition;
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> NmrSpectraScreen.openWithHistory(preview, 0, pos));
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        // 2. 潜行 + 空手右键：弹出并删除当前选中的核磁谱样品记录
        if (player.isShiftKeyDown() && held.isEmpty()) {
            if (!level.isClientSide) {
                if (hasSample()) {
                    String oldLabel = RealisticSynthesisManager.hasHiddenSpecies(level, loadedMixture)
                            ? (loadedMixture.getPresentSpecies().size() == 1
                                    ? RealisticSynthesisManager.unknownLabel(loadedMixture.getPresentSpecies().iterator().next())
                                    : "待表征混合物")
                            : (sampleLabel.isEmpty() ? "样品" : sampleLabel);
                    deleteScanRecord(selectedRecordIndex);
                    level.playSound(null, worldPosition, SoundEvents.PISTON_CONTRACT, SoundSource.BLOCKS, 0.35f, 1.4f);
                    player.displayClientMessage(
                            Component.literal("[600 MHz 核磁共振仪] 已弹出并移除当前谱图：" + oldLabel).withStyle(ChatFormatting.GRAY),
                            true
                    );
                } else {
                    player.displayClientMessage(
                            Component.literal("[600 MHz 核磁共振仪] 磁体腔内当前无样品管").withStyle(ChatFormatting.GRAY),
                            true
                    );
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        // 3. 普通空手右键：打开核磁谱图工作站（无样品则显示超导磁体待机遥测控制台）
        if (held.isEmpty()) {
            if (level.isClientSide) {
                List<NmrScanRecord> history = getScanHistoryCopy();
                int idx = selectedRecordIndex;
                BlockPos pos = worldPosition;
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> NmrSpectraScreen.openWithHistory(history, idx, pos));
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        return InteractionResult.PASS;
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, NmrSpectrometerBlockEntity be) {
        if (be.scanAnimTicks > 0) {
            be.scanAnimTicks--;
            if (be.scanAnimTicks == 0) {
                be.syncToClient();
            }
        }
    }

    public static void clientTick(Level level, BlockPos pos, BlockState state, NmrSpectrometerBlockEntity be) {
        be.prevCarouselAngle = be.carouselAngle;
        be.prevShuttleProgress = be.shuttleProgress;

        if (be.scanAnimTicks > 0) {
            be.scanAnimTicks--;
            be.carouselAngle = (be.carouselAngle + 6.5f) % 360.0f;
            float phase = 1.0f - (be.scanAnimTicks / (float) SCAN_ANIM_DURATION);
            be.shuttleProgress = (float) Math.sin(Math.min(1.0f, phase) * Math.PI);
        } else {
            // 待机状态下 SampleCase 转盘轻微缓慢巡检旋转
            be.carouselAngle = (be.carouselAngle + (be.hasSample() ? 0.45f : 0.12f)) % 360.0f;
            be.shuttleProgress *= 0.85f;
            if (be.shuttleProgress < 0.005f) be.shuttleProgress = 0.0f;
        }
    }

    public float getInterpolatedCarouselAngle(float partialTick) {
        float diff = carouselAngle - prevCarouselAngle;
        if (diff < -180.0f) diff += 360.0f;
        return prevCarouselAngle + diff * partialTick;
    }

    public float getInterpolatedShuttleProgress(float partialTick) {
        return Mth.lerp(partialTick, prevShuttleProgress, shuttleProgress);
    }

    @Override
    public AABB getRenderBoundingBox() {
        return new AABB(worldPosition.offset(-4, 0, -4), worldPosition.offset(5, 5, 5));
    }

    private void syncToClient() {
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState st = getBlockState();
            level.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        ListTag historyList = new ListTag();
        for (NmrScanRecord rec : scanHistory) {
            if (rec.mixture() == null || rec.mixture().isEmpty()) continue;
            CompoundTag item = new CompoundTag();
            item.put("Mix", rec.mixture().saveToTag());
            item.putString("Label", rec.label() == null ? "" : rec.label());
            historyList.add(item);
        }
        tag.put("ScanHistory", historyList);
        tag.putInt("SelectedIdx", selectedRecordIndex);
        if (loadedMixture != null && !loadedMixture.isEmpty()) {
            tag.put("LoadedMixture", loadedMixture.saveToTag());
        }
        tag.putString("SampleLabel", sampleLabel == null ? "" : sampleLabel);
        tag.putInt("ScanAnimTicks", scanAnimTicks);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        scanHistory.clear();
        if (tag.contains("ScanHistory", Tag.TAG_LIST)) {
            ListTag list = tag.getList("ScanHistory", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size() && scanHistory.size() < MAX_SCAN_HISTORY; i++) {
                CompoundTag item = list.getCompound(i);
                Mixture m = new Mixture();
                if (item.contains("Mix", Tag.TAG_COMPOUND)) {
                    m.loadFromTag(item.getCompound("Mix"));
                }
                if (!m.isEmpty()) {
                    scanHistory.add(new NmrScanRecord(m, item.getString("Label")));
                }
            }
            selectedRecordIndex = tag.getInt("SelectedIdx");
        } else if (tag.contains("LoadedMixture", Tag.TAG_COMPOUND)) {
            // 兼容旧存档：自动迁移单条历史谱图
            Mixture legacy = new Mixture();
            legacy.loadFromTag(tag.getCompound("LoadedMixture"));
            if (!legacy.isEmpty()) {
                String lbl = tag.getString("SampleLabel");
                scanHistory.add(new NmrScanRecord(legacy, lbl.isBlank() ? "历史样品" : lbl));
            }
            selectedRecordIndex = 0;
        }
        scanAnimTicks = tag.getInt("ScanAnimTicks");
        refreshCurrentFromHistory();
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
