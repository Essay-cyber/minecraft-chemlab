package com.yourmod.chemlab.network;

import com.yourmod.chemlab.block.LabStandBlock;
import com.yourmod.chemlab.block.entity.AutoclaveBlockEntity;
import com.yourmod.chemlab.block.entity.HeatingMantleBlockEntity;
import com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity;
import com.yourmod.chemlab.core.model.CondenserType;
import com.yourmod.chemlab.core.model.ILabHeatSource;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.model.StirBarShape;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.menu.LabInstrumentMenu;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkHooks;

import java.util.function.Supplier;

/**
 * 圆底反应烧瓶 UI 控制与调试包（客户端 -> 服务端）
 */
public record ReactionFlaskControlPacket(BlockPos pos, Action action, double value) {
    public enum Action {
        REMOVE_CONDENSER,
        COLLECT_DISTILLATE,
        TOGGLE_SEALED,
        FORCE_REFRESH_REACTION,
        RESET_TEMP_ROOM,
        ADJUST_DEBUG_TEMP_C,
        CLEAR_CATALYSTS,
        CLEAR_FLASK,
        EXTRACT_STIR_BAR,
        OPEN_BELOW_MANTLE,
        CYCLE_DRIP_RATE,
        PRESSURIZE_AUTOCLAVE,
        VENT_AUTOCLAVE,
        TOGGLE_AUTOCLAVE_STIR
    }

    public static void encode(ReactionFlaskControlPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
        buf.writeEnum(msg.action);
        buf.writeDouble(msg.value);
    }

    public static ReactionFlaskControlPacket decode(FriendlyByteBuf buf) {
        return new ReactionFlaskControlPacket(
                buf.readBlockPos(),
                buf.readEnum(Action.class),
                buf.readDouble()
        );
    }

    public static void handle(ReactionFlaskControlPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) return;
            if (!player.level().isLoaded(msg.pos)) return;
            if (player.distanceToSqr(Vec3.atCenterOf(msg.pos)) > 64.0) return;

            if (!(player.level().getBlockEntity(msg.pos) instanceof ReactionFlaskBlockEntity flask)) return;

            switch (msg.action) {
                case REMOVE_CONDENSER -> {
                    CondenserType removed = flask.removeCondenser();
                    if (removed.isPresent()) {
                        ItemStack stack = removed.toItemStack();
                        if (!stack.isEmpty() && !player.getInventory().add(stack)) {
                            player.drop(stack, false);
                        }
                        player.displayClientMessage(
                                Component.literal("[烧瓶] 已拆下 " + removed.getNameZh()).withStyle(ChatFormatting.YELLOW),
                                true
                        );
                    }
                }
                case COLLECT_DISTILLATE -> {
                    if (!flask.hasDistillate()) return;
                    // 生存模式需消耗背包内 1 个空试剂瓶，创造模式直接装瓶发放
                    if (!player.getAbilities().instabuild) {
                        int emptySlot = findEmptyBottleSlot(player);
                        if (emptySlot < 0) {
                            player.displayClientMessage(
                                    Component.literal("[直形冷凝管] 背包内需要一个空试剂瓶才能收取馏分").withStyle(ChatFormatting.RED),
                                    true
                            );
                            return;
                        }
                        player.getInventory().getItem(emptySlot).shrink(1);
                    }
                    Mixture dist = flask.takeDistillate();
                    double totalMol = dist.getTotalMoles();
                    ItemStack filled = ReagentBottleItem.createFromMixture(dist);
                    if (!player.getInventory().add(filled)) {
                        player.drop(filled, false);
                    }
                    player.displayClientMessage(
                            Component.literal(String.format("[直形冷凝管] 已装瓶收集馏分 (%.2f mol)", totalMol))
                                    .withStyle(ChatFormatting.GREEN),
                            true
                    );
                }
                case TOGGLE_SEALED -> flask.setSealed(!flask.isSealed());
                case FORCE_REFRESH_REACTION -> flask.forceRefreshReaction(player);
                case RESET_TEMP_ROOM -> flask.resetTemperatureToRoom();
                case ADJUST_DEBUG_TEMP_C -> {
                    if (Double.isFinite(msg.value)) {
                        flask.adjustDebugTemperatureC(msg.value);
                    }
                }
                case CLEAR_CATALYSTS -> flask.clearCatalysts();
                case CLEAR_FLASK -> flask.clearFlask();
                case EXTRACT_STIR_BAR -> {
                    StirBarShape removed = flask.removeStirBar();
                    if (removed.isPresent()) {
                        ItemStack stack = removed.toItemStack();
                        if (!stack.isEmpty() && !player.getInventory().add(stack)) {
                            player.drop(stack, false);
                        }
                        player.displayClientMessage(
                                Component.literal("[烧瓶] 已取出 " + removed.getNameZh()).withStyle(ChatFormatting.AQUA),
                                true
                        );
                    }
                }
                case OPEN_BELOW_MANTLE -> {
                    BlockPos below = msg.pos.below();
                    BlockEntity belowBe = player.level().getBlockEntity(below);
                    if (!(belowBe instanceof ILabHeatSource) && player.level().getBlockState(below).getBlock() instanceof LabStandBlock) {
                        below = below.below();
                        belowBe = player.level().getBlockEntity(below);
                    }
                    if (belowBe instanceof HeatingMantleBlockEntity mantle) {
                        NetworkHooks.openScreen(player, mantle, below);
                    } else if (belowBe instanceof ILabHeatSource) {
                        LabInstrumentMenu.open(player, below);
                    }
                }
                case CYCLE_DRIP_RATE -> flask.cycleDripRateLevel();
                case PRESSURIZE_AUTOCLAVE -> {
                    if (flask instanceof AutoclaveBlockEntity) {
                        player.displayClientMessage(
                                net.minecraft.network.chat.Component.literal("[高压反应釜] 不可虚空加压，请用厚壁导气胶管连接高压气体钢瓶并打开气阀通气加压！")
                                        .withStyle(net.minecraft.ChatFormatting.GOLD),
                                true);
                    }
                }
                case VENT_AUTOCLAVE -> {
                    if (flask instanceof AutoclaveBlockEntity auto) {
                        double vented = auto.ventPressureWithAmount();
                        player.level().playSound(null, msg.pos, SoundEvents.LAVA_EXTINGUISH, SoundSource.BLOCKS, 0.5f, 1.6f);
                        player.displayClientMessage(
                                net.minecraft.network.chat.Component.literal(
                                        String.format("[高压反应釜] 已放空泄压至 1.00 atm，真实排出 %.2f mol 顶空气体", vented))
                                        .withStyle(net.minecraft.ChatFormatting.AQUA),
                                true);
                    }
                }
                case TOGGLE_AUTOCLAVE_STIR -> {
                    if (flask instanceof AutoclaveBlockEntity auto) {
                        auto.toggleBuiltinStirring();
                        player.level().playSound(null, msg.pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.5f, 1.25f);
                    }
                }
            }
        });
        ctx.setPacketHandled(true);
    }

    private static int findEmptyBottleSlot(ServerPlayer player) {
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.getItem() instanceof ReagentBottleItem && ReagentBottleItem.readMixture(stack).isEmpty()) {
                return i;
            }
        }
        return -1;
    }
}
