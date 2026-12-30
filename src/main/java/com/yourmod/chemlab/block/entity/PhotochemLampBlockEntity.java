package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.PhotochemLampBlock;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;

/**
 * 专用光化学反应灯 BlockEntity：
 * - 为半径 3 格内（同层或上下 ±1 格）的反应烧瓶/三颈瓶/烧杯/锥形瓶持续提供 hν 紫外/可见光催化
 * - 每次切换波长/开关时立即刷新周边所有受光反应容器的反应查询，零延迟触发光化学自由基链式反应
 */
public class PhotochemLampBlockEntity extends BlockEntity {
    public enum LampMode {
        OFF(0, 0, "已关闭", "待机 · 无光源输出", 0, 0xFF5A6B80),
        UVA_365(1, 365, "UV 365nm", "365 nm 长波紫外 LED (40W · 光卤代/NBS/偶联)", 40, 0xFF9B6BFF),
        UVC_254(2, 254, "汞灯 254nm", "254 nm 高压汞灯 (300W · 深紫外强光裂解)", 300, 0xFF66E8FF),
        BLUE_450(3, 450, "蓝光 450nm", "450 nm 可见蓝光 LED (30W · 光氧化还原)", 30, 0xFF3E8BFF);

        private final int stateIndex;
        private final int wavelengthNm;
        private final String shortTag;
        private final String fullLabel;
        private final int powerWatts;
        private final int argb;

        LampMode(int stateIndex, int wavelengthNm, String shortTag, String fullLabel, int powerWatts, int argb) {
            this.stateIndex = stateIndex;
            this.wavelengthNm = wavelengthNm;
            this.shortTag = shortTag;
            this.fullLabel = fullLabel;
            this.powerWatts = powerWatts;
            this.argb = argb;
        }

        public int getStateIndex() { return stateIndex; }
        public int getWavelengthNm() { return wavelengthNm; }
        public String getShortTag() { return shortTag; }
        public String getFullLabel() { return fullLabel; }
        public int getPowerWatts() { return powerWatts; }
        public int getArgb() { return argb; }
        public boolean isLit() { return this != OFF; }

        public static LampMode byIndex(int idx) {
            LampMode[] vals = values();
            return vals[Math.floorMod(idx, vals.length)];
        }
    }

    private LampMode mode = LampMode.UVA_365;
    private int lastLitFlaskCount = 0;

    public PhotochemLampBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.PHOTOCHEM_LAMP.get(), pos, state);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, PhotochemLampBlockEntity be) {
        if (level.isClientSide) return;
        if ((level.getGameTime() + pos.asLong()) % 80 != 0) return;
        int count = be.scanNearbyFlaskCount();
        if (count != be.lastLitFlaskCount) {
            be.lastLitFlaskCount = count;
            be.setChanged();
            level.sendBlockUpdated(pos, state, state, Block.UPDATE_CLIENTS);
        }
    }

    public LampMode getMode() { return mode; }
    public boolean isLit() { return mode.isLit(); }
    public int getLitFlaskCount() { return lastLitFlaskCount; }

    public void setMode(LampMode target) {
        if (target == null) return;
        this.mode = target;
        applyAndNotify();
    }

    public void cycleMode() {
        this.mode = LampMode.byIndex(this.mode.ordinal() + 1);
        applyAndNotify();
    }

    public void togglePower() {
        this.mode = (this.mode == LampMode.OFF) ? LampMode.UVA_365 : LampMode.OFF;
        applyAndNotify();
    }

    /** 扫描 3 格照射半径内的反应容器数量 */
    public int scanNearbyFlaskCount() {
        if (level == null) return 0;
        int n = 0;
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
        int bx = worldPosition.getX(), by = worldPosition.getY(), bz = worldPosition.getZ();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    mpos.set(bx + dx, by + dy, bz + dz);
                    if (!level.isLoaded(mpos)) continue;
                    if (level.getBlockEntity(mpos) instanceof ReactionFlaskBlockEntity) {
                        n++;
                    }
                }
            }
        }
        return n;
    }

    /** 返回最近的受光反应烧瓶位置（供 UI 快捷跳转） */
    @Nullable
    public BlockPos findNearestFlaskPos() {
        if (level == null) return null;
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(worldPosition.offset(-3, -1, -3), worldPosition.offset(3, 1, 3))) {
            if (level.getBlockEntity(p) instanceof ReactionFlaskBlockEntity) {
                double d = p.distSqr(worldPosition);
                if (d < bestDist) {
                    bestDist = d;
                    best = p.immutable();
                }
            }
        }
        return best;
    }

    private void applyAndNotify() {
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState st = getBlockState();
            BlockState updated = st;
            if (updated.hasProperty(PhotochemLampBlock.MODE)) {
                updated = updated.setValue(PhotochemLampBlock.MODE, mode.getStateIndex());
            }
            if (updated.hasProperty(PhotochemLampBlock.ON_BENCH)) {
                updated = updated.setValue(PhotochemLampBlock.ON_BENCH,
                        FlaskMount.isLowSupport(level.getBlockState(worldPosition.below())));
            }
            if (updated != st) {
                level.setBlock(worldPosition, updated, Block.UPDATE_ALL);
                st = updated;
            }
            this.lastLitFlaskCount = scanNearbyFlaskCount();
            // 立即唤醒 3 格内所有烧瓶重评光化学反应条件
            for (BlockPos p : BlockPos.betweenClosed(worldPosition.offset(-3, -1, -3), worldPosition.offset(3, 1, 3))) {
                if (level.getBlockEntity(p) instanceof ReactionFlaskBlockEntity flask) {
                    flask.refreshPhotochemEnvironment();
                    flask.forceRefreshReaction();
                }
            }
            level.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putInt("Mode", mode.ordinal());
        tag.putInt("LitFlaskCount", lastLitFlaskCount);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        mode = tag.contains("Mode") ? LampMode.byIndex(tag.getInt("Mode")) : LampMode.UVA_365;
        lastLitFlaskCount = tag.getInt("LitFlaskCount");
    }

    @Override
    public CompoundTag getUpdateTag() {
        return saveWithoutMetadata();
    }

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
