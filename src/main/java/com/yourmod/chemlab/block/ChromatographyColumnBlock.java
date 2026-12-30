package com.yourmod.chemlab.block;

import com.yourmod.chemlab.block.entity.ChromatographyColumnBlockEntity;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.FlaskMount;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.menu.LabInstrumentMenu;
import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;

/** 硅胶柱色谱层析柱方块：上样混合物 -> 选洗脱剂极性 -> 按极性由弱到强逐段接取高纯组分 */
public class ChromatographyColumnBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty ON_BENCH = BooleanProperty.create("on_bench");
    private static final VoxelShape SHAPE = Block.box(4.0, 0.0, 4.0, 12.0, 16.0, 12.0);
    private static final VoxelShape SHAPE_LOW = Block.box(4.0, -8.0, 4.0, 12.0, 8.0, 12.0);

    public ChromatographyColumnBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.SOUTH).setValue(ON_BENCH, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ON_BENCH);
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    public RenderShape getRenderShape(BlockState state) { return RenderShape.ENTITYBLOCK_ANIMATED; }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return state.getValue(ON_BENCH) ? SHAPE_LOW : SHAPE;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState()
                .setValue(FACING, ctx.getHorizontalDirection().getOpposite())
                .setValue(ON_BENCH, FlaskMount.isLowSupport(ctx.getLevel().getBlockState(ctx.getClickedPos().below())));
    }

    @Override
    public BlockState updateShape(BlockState state, Direction dir, BlockState neighborState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        return dir == Direction.DOWN ? state.setValue(ON_BENCH, FlaskMount.isLowSupport(neighborState))
                : super.updateShape(state, dir, neighborState, level, pos, neighborPos);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ChromatographyColumnBlockEntity(pos, state);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (!(level.getBlockEntity(pos) instanceof ChromatographyColumnBlockEntity col)) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);

        if (held.getItem() instanceof ReagentBottleItem) {
            if (!level.isClientSide) {
                Mixture bottleMix = ReagentBottleItem.readMixture(held);
                if (!bottleMix.isEmpty()) {
                    col.loadSample(bottleMix);
                    if (!player.getAbilities().instabuild) {
                        held.shrink(1);
                        ItemStack empty = new ItemStack(ModItems.REAGENT_BOTTLE.get());
                        if (!player.getInventory().add(empty)) player.drop(empty, false);
                    }
                    level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.BLOCKS, 0.7f, 1.3f);
                    player.displayClientMessage(Component.literal(String.format(
                            "[硅胶层析柱] 已上样 (%d 个组分)，洗脱剂：%s；手持空试剂瓶右键分段接纯品",
                            col.getLoadedMix().getPresentSpecies().size(), col.getEluentName()))
                            .withStyle(ChatFormatting.AQUA), true);
                } else {
                    var frac = col.eluteNextFraction();
                    if (frac == null) {
                        player.displayClientMessage(Component.literal("[硅胶层析柱] 柱内无待分离样品").withStyle(ChatFormatting.GRAY), true);
                        return InteractionResult.SUCCESS;
                    }
                    String rawName = ChemDatabase.getInstance().getCompound(frac.smiles())
                            .map(CompoundInfo::nameZh).orElse(frac.smiles());
                    String name = RealisticSynthesisManager.displayName(level, frac.smiles(), rawName);
                    if (!frac.eluted()) {
                        player.displayClientMessage(Component.literal(String.format(
                                "[硅胶层析柱] %s 极性较强 (当前 Rf=%.2f)，请空手右键加大洗脱剂极性再洗脱！", name, frac.rf()))
                                .withStyle(ChatFormatting.YELLOW), true);
                        return InteractionResult.SUCCESS;
                    }
                    Mixture pure = new Mixture();
                    pure.addSpecies(frac.smiles(), frac.moles(), Mixture.ROOM_TEMP_K);
                    ItemStack out = ReagentBottleItem.createFromMixture(pure);
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    if (!player.getInventory().add(out)) player.drop(out, false);
                    level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 0.7f, 1.35f);
                    player.displayClientMessage(Component.literal(String.format(
                            "[柱层析分段] 洗脱收集高纯组分：%s %.2f mol (Rf=%.2f，剩余 %d 组分)",
                            name, frac.moles(), frac.rf(), col.getLoadedMix().getPresentSpecies().size()))
                            .withStyle(ChatFormatting.GREEN), true);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        if (held.isEmpty()) {
            if (!level.isClientSide) {
                if (player.isShiftKeyDown()) {
                    col.cycleEluent();
                    level.playSound(null, pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.5f, 1.25f);
                    player.displayClientMessage(Component.literal(
                            "[硅胶层析柱] 切换流动相洗脱剂 -> " + col.getEluentName()
                                    + " (柱内剩余 " + col.getLoadedMix().getPresentSpecies().size() + " 组分)")
                            .withStyle(ChatFormatting.GOLD), true);
                } else if (player instanceof ServerPlayer sp) {
                    LabInstrumentMenu.open(sp, pos);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
    }
}
