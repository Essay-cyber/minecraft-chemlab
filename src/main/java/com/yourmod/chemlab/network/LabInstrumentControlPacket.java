package com.yourmod.chemlab.network;

import com.yourmod.chemlab.block.*;
import com.yourmod.chemlab.block.entity.*;
import com.yourmod.chemlab.core.chemistry.EnergeticHazardHelper;
import com.yourmod.chemlab.core.model.GasChemistryHelper;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.CrucibleBlockItem;
import com.yourmod.chemlab.item.GasCylinderBlockItem;
import com.yourmod.chemlab.item.ReagentBottleItem;
import com.yourmod.chemlab.registry.ModBlocks;
import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkHooks;

import java.util.function.Supplier;

/**
 * 实验室通用仪器控制网络包（客户端 -> 服务端）：
 * 统一处理所有温控仪器、真空/气路、分离纯化与分析表征仪器的按钮调试指令。
 */
public class LabInstrumentControlPacket {
    public enum Action {
        TOGGLE_POWER,
        ADJUST_TEMP_C,
        SET_TEMP_C,
        TOGGLE_STIRRING,
        CYCLE_RPM,
        TOGGLE_MODE,
        SET_STAGE,
        PRIMARY_ACTION,
        CLEAR_CONTENTS,
        OPEN_ABOVE_FLASK
    }

    private final BlockPos pos;
    private final Action action;
    private final double value;

    public LabInstrumentControlPacket(BlockPos pos, Action action, double value) {
        this.pos = pos;
        this.action = action;
        this.value = value;
    }

    public static void encode(LabInstrumentControlPacket msg, FriendlyByteBuf buf) {
        buf.writeBlockPos(msg.pos);
        buf.writeEnum(msg.action);
        buf.writeDouble(msg.value);
    }

    public static LabInstrumentControlPacket decode(FriendlyByteBuf buf) {
        return new LabInstrumentControlPacket(buf.readBlockPos(), buf.readEnum(Action.class), buf.readDouble());
    }

    public static void handle(LabInstrumentControlPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) return;
            Level level = player.level();
            if (!level.isLoaded(msg.pos)) return;
            BlockState state = level.getBlockState(msg.pos);
            Block block = state.getBlock();
            double maxDistSqr = (block instanceof LargeFumeHoodBlock || block instanceof NmrSpectrometerBlock) ? 169.0 : 64.0;
            if (player.distanceToSqr(msg.pos.getX() + 0.5, msg.pos.getY() + 0.5, msg.pos.getZ() + 0.5) > maxDistSqr) return;
            BlockEntity be = level.getBlockEntity(msg.pos);

            // 1. 通用跳转上方烧瓶/玻璃容器（光化学反应灯跳转到 3 格内最近受光容器）
            if (msg.action == Action.OPEN_ABOVE_FLASK) {
                BlockPos targetPos = msg.pos.above();
                if (be instanceof PhotochemLampBlockEntity lamp) {
                    BlockPos near = lamp.findNearestFlaskPos();
                    if (near != null) targetPos = near;
                } else if (block instanceof AlcoholLampBlock && level.getBlockState(targetPos).getBlock() instanceof LabStandBlock) {
                    targetPos = msg.pos.above(2);
                }
                if (level.getBlockEntity(targetPos) instanceof ReactionFlaskBlockEntity flask) {
                    NetworkHooks.openScreen(player, flask, targetPos);
                }
                return;
            }

            // 2. 精密加热控温设备（加热磁力搅拌器 / 恒温水浴锅 / 油浴与沙浴锅）
            if (be instanceof LabHeaterBlockEntity heater) {
                switch (msg.action) {
                    case TOGGLE_POWER -> {
                        heater.togglePower();
                        level.playSound(null, msg.pos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.6f, heater.isPowerOn() ? 1.25f : 0.85f);
                    }
                    case ADJUST_TEMP_C -> {
                        heater.stepTemperature(msg.value);
                        level.playSound(null, msg.pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.45f, 1.2f);
                    }
                    case SET_TEMP_C -> {
                        heater.setTargetTempC(msg.value);
                        level.playSound(null, msg.pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.5f, 1.3f);
                    }
                    case TOGGLE_STIRRING -> {
                        heater.toggleStirring();
                        level.playSound(null, msg.pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.5f, 1.15f);
                    }
                    case CYCLE_RPM -> {
                        heater.cycleRpm();
                        level.playSound(null, msg.pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.5f, 1.35f);
                    }
                    case TOGGLE_MODE -> {
                        heater.toggleBathMedium();
                        level.playSound(null, msg.pos, SoundEvents.SAND_PLACE, SoundSource.BLOCKS, 0.65f, 1.2f);
                    }
                    default -> {}
                }
                return;
            }

            // 3. 低温冷却浴 / 冰水浴
            if (be instanceof IceBathBlockEntity bath) {
                switch (msg.action) {
                    case TOGGLE_POWER -> {
                        bath.toggleActive();
                        level.playSound(null, msg.pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 0.55f, 1.3f);
                    }
                    case SET_STAGE -> {
                        bath.setMode(IceBathBlockEntity.CryoMode.byIndex((int) Math.round(msg.value)));
                        level.playSound(null, msg.pos, SoundEvents.GLASS_HIT, SoundSource.BLOCKS, 0.55f, 1.4f);
                    }
                    default -> {}
                }
                return;
            }

            // 3b. 专用丙酮-干冰低温浴锅 (-78°C)
            if (be instanceof DryIceAcetoneBathBlockEntity cryo) {
                switch (msg.action) {
                    case TOGGLE_POWER -> {
                        cryo.togglePower();
                        level.playSound(null, msg.pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 0.55f, 1.35f);
                    }
                    case SET_STAGE -> {
                        cryo.setRecipe(DryIceAcetoneBathBlockEntity.BathRecipe.byIndex((int) Math.round(msg.value)));
                        level.playSound(null, msg.pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.45f, 1.7f);
                    }
                    case PRIMARY_ACTION -> {
                        cryo.refillAll();
                        level.playSound(null, msg.pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.5f, 1.75f);
                        if (level instanceof ServerLevel sl) {
                            sl.sendParticles(ParticleTypes.CLOUD, msg.pos.getX() + 0.5, msg.pos.getY() + 0.6, msg.pos.getZ() + 0.5,
                                    10, 0.2, 0.08, 0.2, 0.02);
                        }
                    }
                    case CLEAR_CONTENTS -> {
                        cryo.emptyBath();
                        level.playSound(null, msg.pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 0.55f, 0.9f);
                    }
                    case TOGGLE_STIRRING -> {
                        cryo.toggleStirring();
                        level.playSound(null, msg.pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.5f, 1.2f);
                    }
                    case CYCLE_RPM -> {
                        cryo.cycleRpm();
                        level.playSound(null, msg.pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.5f, 1.35f);
                    }
                    default -> {}
                }
                return;
            }

            // 3c. 专用光化学反应灯（高压汞灯 / 365 nm & 450 nm LED）
            if (be instanceof PhotochemLampBlockEntity lamp) {
                switch (msg.action) {
                    case TOGGLE_POWER -> {
                        lamp.togglePower();
                        level.playSound(null, msg.pos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.6f, lamp.isLit() ? 1.35f : 0.85f);
                    }
                    case SET_STAGE -> {
                        lamp.setMode(PhotochemLampBlockEntity.LampMode.byIndex((int) Math.round(msg.value)));
                        level.playSound(null, msg.pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.55f, 1.4f);
                    }
                    default -> {}
                }
                return;
            }

            // 4. 酒精灯
            if (be instanceof AlcoholLampBlockEntity lamp) {
                if (msg.action == Action.TOGGLE_POWER) {
                    boolean ok = lamp.toggleLit();
                    if (!ok) {
                        player.displayClientMessage(Component.literal("[酒精灯] 乙醇已耗尽，请熄灭后手持乙醇试剂瓶补加").withStyle(ChatFormatting.YELLOW), true);
                    } else {
                        level.playSound(null, msg.pos, lamp.isLit() ? SoundEvents.FLINTANDSTEEL_USE : SoundEvents.CANDLE_EXTINGUISH,
                                SoundSource.BLOCKS, 0.65f, 1.2f);
                    }
                }
                return;
            }

            // 5. 高温箱式马弗炉
            if (be instanceof MuffleFurnaceBlockEntity furnace) {
                switch (msg.action) {
                    case TOGGLE_POWER -> {
                        furnace.toggleRunning();
                        level.playSound(null, msg.pos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.6f, furnace.isRunning() ? 1.2f : 0.85f);
                    }
                    case ADJUST_TEMP_C -> {
                        furnace.adjustTargetTempC(msg.value);
                        level.playSound(null, msg.pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.45f, 1.2f);
                    }
                    case SET_TEMP_C -> {
                        furnace.setTargetTempC(msg.value);
                        level.playSound(null, msg.pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.5f, 1.3f);
                    }
                    case PRIMARY_ACTION -> {
                        if (!furnace.hasCrucible()) return;
                        if (furnace.getCurrentTempC() >= 120.0) {
                            player.displayClientMessage(Component.literal(String.format(
                                    "[高温安全联锁] 炉温 %.0f°C 过高，请降温至 120°C 以下或关闭界面后使用坩埚钳夹取！", furnace.getCurrentTempC()))
                                    .withStyle(ChatFormatting.RED), true);
                            return;
                        }
                        double t = furnace.getCurrentTempC();
                        boolean cal = furnace.isCalcined();
                        Mixture m = furnace.removeCrucible();
                        ItemStack out = CrucibleBlockItem.createWithData(ModBlocks.CRUCIBLE.get(), m, t, cal);
                        if (!player.getInventory().add(out)) player.drop(out, false);
                        level.playSound(null, msg.pos, SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS, 0.65f, 1.1f);
                        player.displayClientMessage(Component.literal("[马弗炉] 已安全取出冷却后的陶瓷坩埚").withStyle(ChatFormatting.GREEN), true);
                    }
                    default -> {}
                }
                return;
            }

            // 6. 真空干燥箱 / 鼓风烘箱
            if (be instanceof VacuumOvenBlockEntity oven) {
                switch (msg.action) {
                    case TOGGLE_POWER -> {
                        oven.togglePower();
                        level.playSound(null, msg.pos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.6f, oven.isPowerOn() ? 1.25f : 0.85f);
                    }
                    case TOGGLE_MODE -> {
                        oven.toggleMode();
                        level.playSound(null, msg.pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.55f, 1.2f);
                    }
                    case ADJUST_TEMP_C -> {
                        oven.adjustTargetTempC(msg.value);
                        level.playSound(null, msg.pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.45f, 1.2f);
                    }
                    case SET_TEMP_C -> {
                        oven.setTargetTempC(msg.value);
                        level.playSound(null, msg.pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.5f, 1.3f);
                    }
                    default -> {}
                }
                return;
            }

            // 7. 蒸馏接收瓶
            if (be instanceof ReceivingFlaskBlockEntity recv) {
                switch (msg.action) {
                    case PRIMARY_ACTION -> {
                        if (recv.hasAdapter()) {
                            int tubes = recv.disconnectAllTubing();
                            recv.setHasAdapter(false);
                            if (!player.getAbilities().instabuild) {
                                ItemStack adp = new ItemStack(ModItems.RECEIVING_ADAPTER.get());
                                if (!player.getInventory().add(adp)) player.drop(adp, false);
                                if (tubes > 0) {
                                    ItemStack t = new ItemStack(ModItems.RUBBER_TUBING.get(), tubes);
                                    if (!player.getInventory().add(t)) player.drop(t, false);
                                }
                            }
                            level.playSound(null, msg.pos, SoundEvents.ITEM_PICKUP, SoundSource.BLOCKS, 0.65f, 1.2f);
                        } else {
                            recv.refreshLinkedSource();
                        }
                    }
                    case CLEAR_CONTENTS -> {
                        if (!recv.isEmpty()) {
                            recv.extractAllContents();
                            level.playSound(null, msg.pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 0.6f, 1.1f);
                        }
                    }
                    default -> {}
                }
                return;
            }

            // 8. 杜瓦深冷冷阱
            if (be instanceof VacuumTrapBlockEntity trap) {
                switch (msg.action) {
                    case SET_STAGE -> {
                        trap.setCoolantStage((int) Math.round(msg.value));
                        level.playSound(null, msg.pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 0.5f, 1.4f);
                    }
                    case PRIMARY_ACTION -> {
                        if (trap.getTrappedVapor().isEmpty()) {
                            player.displayClientMessage(Component.literal("[深冷冷阱] 当前无捕集物可取出").withStyle(ChatFormatting.GRAY), true);
                            return;
                        }
                        boolean onlyPureGas = true;
                        String bestGas = null;
                        double bestGasMol = 0.0;
                        for (var e : trap.getTrappedVapor().getMolesView().entrySet()) {
                            if (e.getValue() <= Mixture.EPSILON_MOLES) continue;
                            if (!GasChemistryHelper.isStrictPureGas(e.getKey())) {
                                onlyPureGas = false;
                                break;
                            }
                            if (e.getValue() > bestGasMol) {
                                bestGas = e.getKey();
                                bestGasMol = e.getValue();
                            }
                        }
                        if (onlyPureGas && bestGas != null) {
                            // 仅含常温纯气体（如液化 B2H6 / BF3）：优先消耗背包内空钢瓶（创造模式直接给）
                            int cylSlot = -1;
                            if (!player.getAbilities().instabuild) {
                                for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
                                    ItemStack st = player.getInventory().getItem(i);
                                    if (st.getItem() instanceof GasCylinderBlockItem
                                            && (GasCylinderBlockItem.getGasSmiles(st) == null
                                            || GasCylinderBlockItem.getGasMoles(st) <= Mixture.EPSILON_MOLES)) {
                                        cylSlot = i;
                                        break;
                                    }
                                }
                                if (cylSlot < 0) {
                                    player.displayClientMessage(Component.literal(
                                            "[深冷冷阱] 捕集物「" + GasChemistryHelper.getGasDisplayName(bestGas)
                                                    + "」常温下为气体，请在背包准备「空高压气体钢瓶」后再点取出（或手持空钢瓶右键冷阱）！"
                                    ).withStyle(ChatFormatting.GOLD), false);
                                    return;
                                }
                                player.getInventory().getItem(cylSlot).shrink(1);
                            }
                            double taken = trap.extractGasSpecies(bestGas);
                            String label = GasChemistryHelper.getGasDisplayName(bestGas);
                            ItemStack filledCyl = GasCylinderBlockItem.createWithGas(bestGas, taken, label);
                            if (!player.getInventory().add(filledCyl)) player.drop(filledCyl, false);
                            level.playSound(null, msg.pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.65f, 1.35f);
                            player.displayClientMessage(Component.literal(
                                    String.format("[深冷冷阱] 已将 %.2f mol %s 安全充装入高压气体钢瓶！", taken, label)
                            ).withStyle(ChatFormatting.GREEN), false);
                        } else {
                            // 液态冷凝物（或液态溶剂混合液）：优先消耗背包内空试剂瓶（创造模式直接给）
                            int bottleSlot = -1;
                            if (!player.getAbilities().instabuild) {
                                for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
                                    ItemStack st = player.getInventory().getItem(i);
                                    if (st.getItem() instanceof ReagentBottleItem && ReagentBottleItem.readMixture(st).isEmpty()) {
                                        bottleSlot = i;
                                        break;
                                    }
                                }
                                if (bottleSlot < 0) {
                                    player.displayClientMessage(Component.literal(
                                            "[深冷冷阱] 请在背包准备「空试剂瓶」后再点取出（或手持空试剂瓶右键冷阱）！"
                                    ).withStyle(ChatFormatting.GOLD), false);
                                    return;
                                }
                                player.getInventory().getItem(bottleSlot).shrink(1);
                            }
                            Mixture ext = trap.extractAllTrapped();
                            ItemStack filled = ReagentBottleItem.createFromMixture(ext);
                            if (!player.getInventory().add(filled)) player.drop(filled, false);
                            level.playSound(null, msg.pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 0.7f, 1.2f);
                            player.displayClientMessage(Component.literal(
                                    String.format("[深冷冷阱] 已将 %.2f mol 捕集液装瓶取出！", ext.getTotalMoles())
                            ).withStyle(ChatFormatting.AQUA), false);
                        }
                    }
                    case CLEAR_CONTENTS -> {
                        trap.clearTrapped();
                        level.playSound(null, msg.pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 0.6f, 1.1f);
                    }
                    default -> {}
                }
                return;
            }

            // 9. 旋片式高真空油泵
            if (be instanceof OilVacuumPumpBlockEntity pump) {
                switch (msg.action) {
                    case TOGGLE_POWER -> {
                        pump.togglePower();
                        level.playSound(null, msg.pos, SoundEvents.PISTON_EXTEND, SoundSource.BLOCKS, 0.5f, pump.isPowerOn() ? 1.4f : 0.7f);
                    }
                    case SET_STAGE -> {
                        pump.setStage((int) Math.round(msg.value));
                        level.playSound(null, msg.pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.5f, 1.3f);
                    }
                    case PRIMARY_ACTION -> {
                        pump.replacePumpOil();
                        level.playSound(null, msg.pos, SoundEvents.BOTTLE_EMPTY, SoundSource.BLOCKS, 0.65f, 1.25f);
                        player.displayClientMessage(Component.literal("[旋片油泵] 已更换全新透明高真空泵油 (100%)").withStyle(ChatFormatting.GREEN), true);
                    }
                    default -> {}
                }
                return;
            }

            // 10. Schlenk 双排管
            if (be instanceof SchlenkLineBlockEntity schlenk) {
                switch (msg.action) {
                    case TOGGLE_MODE -> {
                        schlenk.toggleMode();
                        level.playSound(null, msg.pos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.55f, 1.3f);
                    }
                    case PRIMARY_ACTION -> {
                        String tip = schlenk.performPurgeCycle();
                        level.playSound(null, msg.pos, SoundEvents.BUBBLE_COLUMN_BUBBLE_POP, SoundSource.BLOCKS, 0.65f, 1.3f);
                        player.displayClientMessage(Component.literal("[Schlenk 双排管] " + tip)
                                .withStyle(schlenk.isAnhydrousReady() ? ChatFormatting.GREEN : ChatFormatting.GOLD), true);
                    }
                    default -> {}
                }
                return;
            }

            // 11. 硅胶层析柱
            if (be instanceof ChromatographyColumnBlockEntity col) {
                switch (msg.action) {
                    case SET_STAGE -> {
                        col.setEluentLevel((int) Math.round(msg.value));
                        level.playSound(null, msg.pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.5f, 1.25f);
                    }
                    case CLEAR_CONTENTS -> {
                        col.clearAll();
                        level.playSound(null, msg.pos, SoundEvents.SAND_BREAK, SoundSource.BLOCKS, 0.6f, 1.1f);
                    }
                    default -> {}
                }
                return;
            }

            // 12. 索氏提取器
            if (be instanceof SoxhletExtractorBlockEntity sox) {
                if (msg.action == Action.CLEAR_CONTENTS) {
                    sox.clearAll();
                    level.playSound(null, msg.pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 0.6f, 1.1f);
                }
                return;
            }

            // 13. 升华装置
            if (be instanceof SublimationApparatusBlockEntity sub) {
                if (msg.action == Action.CLEAR_CONTENTS) {
                    sub.clearResidue();
                    level.playSound(null, msg.pos, SoundEvents.SAND_BREAK, SoundSource.BLOCKS, 0.6f, 1.1f);
                }
                return;
            }

            // 14. 磨口玻璃干燥器
            if (be instanceof DesiccatorBlockEntity des) {
                if (msg.action == Action.PRIMARY_ACTION) {
                    des.regenerateSilica();
                    level.playSound(null, msg.pos, SoundEvents.SAND_PLACE, SoundSource.BLOCKS, 0.6f, 1.3f);
                    player.displayClientMessage(Component.literal("[玻璃干燥器] 已烘干再生深蓝色变色硅胶 (100%)").withStyle(ChatFormatting.AQUA), true);
                }
                return;
            }

            // 15. 6 孔试管架
            if (be instanceof TestTubeRackBlockEntity rack) {
                if (msg.action == Action.PRIMARY_ACTION) {
                    ItemStack out = rack.removeLastTube();
                    if (!out.isEmpty()) {
                        if (!player.getInventory().add(out)) player.drop(out, false);
                        level.playSound(null, msg.pos, SoundEvents.GLASS_HIT, SoundSource.BLOCKS, 0.6f, 1.3f);
                    }
                }
                return;
            }

            // 16. 陶瓷研钵与研杵
            if (be instanceof MortarPestleBlockEntity mortar) {
                switch (msg.action) {
                    case PRIMARY_ACTION -> {
                        if (mortar.getContents().isEmpty()) return;
                        EnergeticHazardHelper.HazardReport hazard = EnergeticHazardHelper.analyze(mortar.getContents(), false);
                        if (hazard.isHazardous() && hazard.shockSensitive() && level instanceof ServerLevel sl) {
                            mortar.takeAll();
                            player.closeContainer();
                            EnergeticHazardHelper.triggerExplosion(sl, msg.pos, hazard, "研钵剧烈摩擦与撞击研磨", true);
                            return;
                        }
                        if (mortar.grindStep()) {
                            level.playSound(null, msg.pos, SoundEvents.GRINDSTONE_USE, SoundSource.BLOCKS, 0.55f, 1.35f);
                            if (level instanceof ServerLevel sl) {
                                sl.sendParticles(ParticleTypes.CLOUD, msg.pos.getX() + 0.5, msg.pos.getY() + 0.35, msg.pos.getZ() + 0.5, 4, 0.08, 0.04, 0.08, 0.01);
                            }
                        }
                    }
                    case CLEAR_CONTENTS -> {
                        mortar.takeAll();
                        level.playSound(null, msg.pos, SoundEvents.SAND_BREAK, SoundSource.BLOCKS, 0.6f, 1.1f);
                    }
                    default -> {}
                }
                return;
            }

            // 17. 陶瓷坩埚
            if (be instanceof CrucibleBlockEntity cruc) {
                if (msg.action == Action.CLEAR_CONTENTS) {
                    cruc.takeAll();
                    level.playSound(null, msg.pos, SoundEvents.SAND_BREAK, SoundSource.BLOCKS, 0.6f, 1.1f);
                }
                return;
            }

            // 17b. 大型 600 MHz 超导核磁共振仪（切换历史谱图 / 删除单条谱图 / 清空谱库）
            if (be instanceof NmrSpectrometerBlockEntity nmr) {
                switch (msg.action) {
                    case SET_STAGE -> {
                        nmr.setSelectedRecordIndex((int) Math.round(msg.value));
                    }
                    case PRIMARY_ACTION -> {
                        if (nmr.deleteScanRecord((int) Math.round(msg.value))) {
                            level.playSound(null, msg.pos, SoundEvents.PISTON_CONTRACT, SoundSource.BLOCKS, 0.35f, 1.45f);
                            player.displayClientMessage(Component.literal("[600 MHz 核磁共振仪] 已删除选中的核磁谱图记录").withStyle(ChatFormatting.GRAY), true);
                        }
                    }
                    case CLEAR_CONTENTS -> {
                        if (nmr.clearAllScanRecords()) {
                            level.playSound(null, msg.pos, SoundEvents.PISTON_CONTRACT, SoundSource.BLOCKS, 0.4f, 1.25f);
                            player.displayClientMessage(Component.literal("[600 MHz 核磁共振仪] 已清空全部历史核磁谱图").withStyle(ChatFormatting.GRAY), true);
                        }
                    }
                    default -> {}
                }
                return;
            }

            // 18. 无 BlockEntity 的桌面/分析仪器状态控制
            if (block instanceof UltrasonicBathBlock) {
                if (msg.action == Action.TOGGLE_POWER) {
                    boolean next = !state.getValue(UltrasonicBathBlock.ACTIVE);
                    level.setBlock(msg.pos, state.setValue(UltrasonicBathBlock.ACTIVE, next), Block.UPDATE_ALL);
                    level.playSound(null, msg.pos, SoundEvents.BUBBLE_COLUMN_WHIRLPOOL_AMBIENT, SoundSource.BLOCKS, 0.45f, next ? 1.6f : 0.8f);
                }
            } else if (block instanceof TlcChamberBlock) {
                if (msg.action == Action.SET_STAGE) {
                    int lvl = Math.max(0, Math.min(5, (int) Math.round(msg.value)));
                    level.setBlock(msg.pos, state.setValue(TlcChamberBlock.ELUENT, lvl), Block.UPDATE_ALL);
                    level.playSound(null, msg.pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 0.55f, 1.35f);
                }
            } else if (block instanceof UvLampBlock) {
                if (msg.action == Action.SET_STAGE) {
                    int m = Math.max(0, Math.min(2, (int) Math.round(msg.value)));
                    level.setBlock(msg.pos, state.setValue(UvLampBlock.MODE, m), Block.UPDATE_ALL);
                    level.playSound(null, msg.pos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.55f, 1.25f);
                }
            } else if (block instanceof LabStandBlock) {
                if (msg.action == Action.SET_STAGE) {
                    int h = Math.max(0, Math.min(2, (int) Math.round(msg.value)));
                    level.setBlock(msg.pos, state.setValue(LabStandBlock.RING_HEIGHT, h), Block.UPDATE_ALL);
                    level.playSound(null, msg.pos, SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.BLOCKS, 0.5f, 1.3f);
                }
            } else if (block instanceof AnalyticalBalanceBlock) {
                if (msg.action == Action.PRIMARY_ACTION) {
                    level.playSound(null, msg.pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.5f, 1.75f);
                    player.displayClientMessage(Component.literal("[分析天平] 已关防风门并去皮归零 (0.0000 g)").withStyle(ChatFormatting.GREEN), true);
                }
            } else if (block instanceof PhMeterBlock) {
                if (msg.action == Action.PRIMARY_ACTION) {
                    level.playSound(null, msg.pos, SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.5f, 1.55f);
                    player.displayClientMessage(Component.literal("[精密 pH 计] 已完成 pH 4.01 & pH 7.00 标准缓冲液两点校准 (斜率 99.4%)").withStyle(ChatFormatting.GREEN), true);
                }
            } else if (block instanceof VortexMixerBlock) {
                if (msg.action == Action.PRIMARY_ACTION) {
                    level.playSound(null, msg.pos, SoundEvents.PISTON_CONTRACT, SoundSource.BLOCKS, 0.45f, 1.85f);
                    if (level instanceof ServerLevel sl) {
                        double y = msg.pos.getY() + (state.getValue(VortexMixerBlock.ON_BENCH) ? 0.02 : 0.52);
                        sl.sendParticles(ParticleTypes.BUBBLE_POP, msg.pos.getX() + 0.5, y, msg.pos.getZ() + 0.5, 6, 0.08, 0.04, 0.08, 0.02);
                    }
                }
            }
        });
        ctx.setPacketHandled(true);
    }
}
