package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.LabVesselBlockEntity;
import com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity;
import com.yourmod.chemlab.core.chemistry.EnergeticHazardHelper;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.ILabHeatSource;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/**
 * 有机化学实验室通用玻璃容器方块：
 * - 茄形瓶 (PEAR_SHAPED): 旋蒸接收、结晶刮料、小量反应
 * - 锥形瓶 (ERLENMEYER): 滴定、结晶、振荡反应（Shift+空手右键振荡混匀）
 * - 烧杯 (BEAKER): 配溶液、溶解、水浴加热、pH 测定
 * - 容量瓶 (VOLUMETRIC): 配制标准浓度溶液（Shift+空手右键加水定容至刻度线）
 */
public class LabVesselBlock extends ReactionFlaskBlock {
    public enum VesselKind {
        PEAR_SHAPED("茄形瓶", 4.0, 12.5),
        ERLENMEYER("锥形瓶", 3.2, 13.0),
        BEAKER("烧杯", 3.5, 11.5),
        VOLUMETRIC("容量瓶", 3.8, 15.0);

        private final String nameZh;
        private final double insetPx;
        private final double heightPx;

        VesselKind(String nameZh, double insetPx, double heightPx) {
            this.nameZh = nameZh;
            this.insetPx = insetPx;
            this.heightPx = heightPx;
        }

        public String getNameZh() { return nameZh; }
        public double getInsetPx() { return insetPx; }
        public double getHeightPx() { return heightPx; }
    }

    private final VesselKind kind;
    private final VoxelShape shapeBench;
    private final VoxelShape shapeLow;
    private final VoxelShape shapeMantle;
    private final VoxelShape shapeLowMantle;

    public LabVesselBlock(VesselKind kind, Properties properties) {
        super(properties);
        this.kind = kind;
        this.shapeBench = Block.box(kind.insetPx, 0.0, kind.insetPx, 16.0 - kind.insetPx, kind.heightPx, 16.0 - kind.insetPx);
        this.shapeLow = Block.box(kind.insetPx, -8.0, kind.insetPx, 16.0 - kind.insetPx, kind.heightPx - 8.0, 16.0 - kind.insetPx);
        this.shapeMantle = Block.box(kind.insetPx, -9.3, kind.insetPx, 16.0 - kind.insetPx, kind.heightPx - 9.3, 16.0 - kind.insetPx);
        this.shapeLowMantle = Block.box(kind.insetPx, -16.4, kind.insetPx, 16.0 - kind.insetPx, kind.heightPx - 16.4, 16.0 - kind.insetPx);
    }

    public VesselKind getKind() {
        return kind;
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.ENTITYBLOCK_ANIMATED;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        FlaskMount mount = state.getValue(MOUNT);
        return switch (mount) {
            case LOW_BENCH -> shapeLow;
            case MANTLE -> shapeMantle;
            case LOW_MANTLE -> shapeLowMantle;
            default -> shapeBench;
        };
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new LabVesselBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide ? null :
                createTickerHelper(type, ModBlockEntities.LAB_VESSEL.get(), ReactionFlaskBlockEntity::serverTick);
    }

    @Override
    protected void syncBelowHeater(Level level, BlockPos pos) {
        if (!(level.getBlockEntity(pos) instanceof LabVesselBlockEntity vessel)) return;
        BlockEntity below = level.getBlockEntity(pos.below());
        if (below instanceof ILabHeatSource heater) {
            // 容量瓶不可高温加热（限制在安全提示范围内）
            if (kind == VesselKind.VOLUMETRIC && heater.getEffectiveTargetTempK() > 333.15) {
                vessel.setHeaterTargetTempK(333.15);
            } else {
                vessel.setHeaterTargetTempK(heater.getEffectiveTargetTempK());
            }
            vessel.setMagneticDrive(heater.isMagneticStirringActive(), heater.getMagneticStirRpm());
            return;
        }
        // 支持放置在铁架台上方，由铁架台下方的酒精灯加热
        if (level.getBlockState(pos.below()).getBlock() instanceof LabStandBlock
                && level.getBlockEntity(pos.below(2)) instanceof ILabHeatSource lampHeater) {
            vessel.setHeaterTargetTempK(lampHeater.getEffectiveTargetTempK());
            vessel.setMagneticDrive(false, 0);
            return;
        }
        vessel.setHeaterTargetTempK(Mixture.ROOM_TEMP_K);
        vessel.setMagneticDrive(false, 0);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);
        if (held.isEmpty() && player.isShiftKeyDown() && level.getBlockEntity(pos) instanceof LabVesselBlockEntity vessel) {
            if (kind == VesselKind.VOLUMETRIC) {
                if (!level.isClientSide) {
                    String msg = vessel.makeUpToVolumetricMark();
                    level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 0.7f, 1.25f);
                    player.displayClientMessage(Component.literal("[容量瓶] " + msg).withStyle(ChatFormatting.AQUA), true);
                }
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
            if (kind == VesselKind.ERLENMEYER) {
                if (!level.isClientSide) {
                    EnergeticHazardHelper.HazardReport hazard = EnergeticHazardHelper.analyze(vessel.getMixture(), vessel.isEffectivelySealed());
                    if (hazard.isHazardous() && hazard.shockSensitive() && hazard.isDryOrConcentrated()
                            && level instanceof net.minecraft.server.level.ServerLevel sl) {
                        vessel.clearFlask();
                        EnergeticHazardHelper.triggerExplosion(sl, pos, hazard, "剧烈振荡干燥敏感固体", true);
                        return InteractionResult.CONSUME;
                    }
                    vessel.manualAgitate();
                    level.playSound(null, pos, SoundEvents.GLASS_HIT, SoundSource.BLOCKS, 0.5f, 1.4f);
                    player.displayClientMessage(Component.literal("[锥形瓶] 轻摇振荡混匀，已刷新反应平衡").withStyle(ChatFormatting.GREEN), true);
                }
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
        }
        return super.use(state, level, pos, player, hand, hit);
    }
}
