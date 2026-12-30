package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.LargeFumeHoodBlock;
import com.yourmod.chemlab.block.LargeFumeHoodPartBlock;
import com.yourmod.chemlab.core.tubing.ExhaustNetworkHelper;
import com.yourmod.chemlab.core.tubing.ExhaustNetworkHelper.ExhaustStatus;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 2×5×4 大型通风橱主控 BlockEntity：
 * - 管理 5 格宽防爆玻璃面板 3 档平滑电动升降（0=全开, 1=半开工作位, 2=全关防爆）
 * - 管理顶部双条防爆 LED 照明开关
 * - 实时追踪顶部排风口经排气管与实验室排风风扇的连通状态，提供真实抽风气流效果
 */
public class LargeFumeHoodBlockEntity extends BlockEntity {
    public static final float[] SASH_LEVELS = {0.0f, 0.52f, 1.0f}; // 0=全开升顶, 0.52=半开安全操作位, 1.0=全关防爆
    public static final String[] SASH_LABELS = {"全开（装卸仪器位）", "半开（标准操作位）", "全关（防爆隔离）"};

    private int sashStage = 1; // 默认停在标准半开操作位
    private boolean lightOn = true;
    private boolean fanConnected = false;
    private boolean exhaustActive = false;
    private int ductLength = 0;

    private int serverTickCounter = 0;

    // 客户端平滑升降插值状态
    private float prevSashPos = 0.52f;
    private float currentSashPos = 0.52f;
    private boolean clientInit = false;

    public LargeFumeHoodBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public LargeFumeHoodBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.LARGE_FUME_HOOD.get(), pos, state);
    }

    public int getSashStage() { return sashStage; }
    public boolean isLightOn() { return lightOn; }
    public boolean isFanConnected() { return fanConnected; }
    public boolean isExhaustActive() { return exhaustActive; }
    public int getDuctLength() { return ductLength; }

    public boolean isExtraLarge() {
        return getBlockState().getBlock() instanceof LargeFumeHoodBlock hood && hood.isExtraLarge();
    }

    public int getMinU() {
        return getBlockState().getBlock() instanceof LargeFumeHoodBlock hood ? hood.getMinU() : -2;
    }

    public int getMaxU() {
        return getBlockState().getBlock() instanceof LargeFumeHoodBlock hood ? hood.getMaxU() : 2;
    }

    public BlockPos getExhaustPortPos() {
        return getExhaustPortPositions().get(0);
    }

    public List<BlockPos> getExhaustPortPositions() {
        Direction facing = getBlockState().hasProperty(LargeFumeHoodBlock.FACING)
                ? getBlockState().getValue(LargeFumeHoodBlock.FACING) : Direction.NORTH;
        Direction right = facing.getCounterClockWise();
        Direction back = facing.getOpposite();
        if (isExtraLarge()) {
            return List.of(
                    worldPosition.relative(right, -2).relative(back).above(3),
                    worldPosition.relative(right, 3).relative(back).above(3)
            );
        }
        return List.of(worldPosition.relative(back).above(3));
    }

    public void handleInteract(Player player) {
        if (level == null || level.isClientSide) return;
        refreshExhaustStatus();
        String title = isExtraLarge() ? "[超大型通风橱]" : "[大型通风橱]";
        if (player.isShiftKeyDown()) {
            // 潜行右键：开关顶部 LED 防爆照明并播报排风管路状态
            this.lightOn = !this.lightOn;
            applyTopLighting();
            syncToClient();
            level.playSound(null, worldPosition, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.6f, lightOn ? 1.3f : 0.9f);
            String exhaustTip = exhaustActive
                    ? String.format("排风正常 (0.52 m/s, 管路 %d 格)", ductLength)
                    : (fanConnected ? "风扇已停机" : "未连接排风风扇");
            player.displayClientMessage(
                    Component.literal(String.format("%s 照明:%s | %s", title, lightOn ? "开" : "关", exhaustTip))
                            .withStyle(exhaustActive ? ChatFormatting.GREEN : ChatFormatting.YELLOW),
                    true
            );
        } else {
            // 普通右键：循环升降防爆玻璃面板
            this.sashStage = (this.sashStage + 1) % SASH_LEVELS.length;
            syncToClient();
            level.playSound(null, worldPosition, SoundEvents.PISTON_EXTEND, SoundSource.BLOCKS, 0.38f,
                    sashStage == 0 ? 1.45f : (sashStage == 2 ? 0.95f : 1.2f));
            String fanHint = exhaustActive ? " | 抽风运行中" : " | 排风待机";
            player.displayClientMessage(
                    Component.literal("[防爆玻璃视窗] " + SASH_LABELS[sashStage] + fanHint)
                            .withStyle(ChatFormatting.AQUA),
                    true
            );
        }
    }

    public void refreshExhaustStatus() {
        if (level == null || level.isClientSide) return;
        boolean anyConnected = false;
        boolean anyRunning = false;
        int minDuct = Integer.MAX_VALUE;
        for (BlockPos port : getExhaustPortPositions()) {
            ExhaustStatus status = ExhaustNetworkHelper.traceFromExhaustPort(level, port);
            if (status.connectedToFan()) {
                anyConnected = true;
                minDuct = Math.min(minDuct, status.ductLength());
            }
            if (status.fanRunning()) {
                anyRunning = true;
            }
        }
        int newDuctLen = anyConnected ? minDuct : 0;
        boolean changed = (this.fanConnected != anyConnected)
                || (this.exhaustActive != anyRunning)
                || (this.ductLength != newDuctLen);
        this.fanConnected = anyConnected;
        this.exhaustActive = anyRunning;
        this.ductLength = newDuctLen;
        if (changed) {
            syncToClient();
        }
    }

    private void applyTopLighting() {
        if (level == null || level.isClientSide) return;
        Direction facing = getBlockState().getValue(LargeFumeHoodBlock.FACING);
        Direction right = facing.getCounterClockWise();
        Direction back = facing.getOpposite();
        int minU = getMinU();
        int maxU = getMaxU();
        for (int u = minU; u <= maxU; u++) {
            for (int d = 0; d <= 1; d++) {
                BlockPos topPos = worldPosition.relative(right, u).relative(back, d).above(3);
                BlockState st = level.getBlockState(topPos);
                if (st.getBlock() instanceof LargeFumeHoodPartBlock && st.getValue(LargeFumeHoodPartBlock.LIT) != lightOn) {
                    level.setBlock(topPos, st.setValue(LargeFumeHoodPartBlock.LIT, lightOn), Block.UPDATE_ALL);
                }
            }
        }
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, LargeFumeHoodBlockEntity be) {
        if (++be.serverTickCounter < 40) return;
        be.serverTickCounter = 0;

        be.refreshExhaustStatus();
        if (be.exhaustActive && level instanceof ServerLevel sl) {
            // 通风橱内部向上抽风气流粒子（沿集风罩全宽吸入）
            Direction facing = state.getValue(LargeFumeHoodBlock.FACING);
            Direction right = facing.getCounterClockWise();
            Direction back = facing.getOpposite();
            int minU = be.getMinU();
            int maxU = be.getMaxU();
            int span = maxU - minU + 1;
            int count = be.isExtraLarge() ? 2 : 1;
            for (int i = 0; i < count; i++) {
                int u = minU + sl.random.nextInt(span);
                BlockPos sample = pos.relative(right, u).relative(back, sl.random.nextInt(2));
                sl.sendParticles(ParticleTypes.CLOUD,
                        sample.getX() + 0.5, sample.getY() + 1.5, sample.getZ() + 0.5,
                        1, 0.08, 0.16, 0.08, 0.02);
            }
        }
    }

    public static void clientTick(Level level, BlockPos pos, BlockState state, LargeFumeHoodBlockEntity be) {
        float target = SASH_LEVELS[Math.max(0, Math.min(be.sashStage, SASH_LEVELS.length - 1))];
        if (!be.clientInit) {
            be.currentSashPos = target;
            be.prevSashPos = target;
            be.clientInit = true;
            return;
        }
        be.prevSashPos = be.currentSashPos;
        if (Math.abs(be.currentSashPos - target) < 0.008f) {
            be.currentSashPos = target;
        } else {
            be.currentSashPos += (target - be.currentSashPos) * 0.22f;
        }
    }

    public float getInterpolatedSash(float partialTick) {
        if (!clientInit) {
            return SASH_LEVELS[Math.max(0, Math.min(sashStage, SASH_LEVELS.length - 1))];
        }
        return Mth.lerp(partialTick, prevSashPos, currentSashPos);
    }

    @Override
    public AABB getRenderBoundingBox() {
        // 扩展完整包围盒（5×2×4 或 10×2×4），确保在任何视角下永不被视锥错误裁剪
        int r = isExtraLarge() ? 7 : 4;
        return new AABB(worldPosition.offset(-r, 0, -r), worldPosition.offset(r + 1, 5, r + 1));
    }

    private void syncToClient() {
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState st = getBlockState();
            level.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_CLIENTS);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putInt("SashStage", sashStage);
        tag.putBoolean("LightOn", lightOn);
        tag.putBoolean("FanConnected", fanConnected);
        tag.putBoolean("ExhaustActive", exhaustActive);
        tag.putInt("DuctLen", ductLength);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        sashStage = tag.contains("SashStage") ? Math.max(0, Math.min(tag.getInt("SashStage"), SASH_LEVELS.length - 1)) : 1;
        lightOn = !tag.contains("LightOn") || tag.getBoolean("LightOn");
        fanConnected = tag.getBoolean("FanConnected");
        exhaustActive = tag.getBoolean("ExhaustActive");
        ductLength = tag.getInt("DuctLen");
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
