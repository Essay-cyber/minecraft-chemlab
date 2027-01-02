package com.yourmod.chemlab.item;

import com.yourmod.chemlab.block.AlcoholLampBlock;
import com.yourmod.chemlab.block.CrucibleBlock;
import com.yourmod.chemlab.block.LabVesselBlock;
import com.yourmod.chemlab.block.entity.*;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.model.ChemPhysics;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.CondenserType;
import com.yourmod.chemlab.core.model.ILabHeatSource;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.tubing.ITubingTarget;
import com.yourmod.chemlab.registry.ModBlocks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 有机化学实验室 9 大精密手持工具统一实现：
 * - MICROPIPETTE: 移液枪（量程 0.05/0.10/0.25/0.50 mol 精确液体移取）
 * - THERMOMETER: 精密玻璃温度计（读取内温/热源温/最低沸点裕度）
 * - VACUUM_GAUGE: 指针式真空压力表（读取真空度 atm/kPa/Torr 与沸点降幅）
 * - SYRINGE: 气密玻璃注射器（穿刺橡胶翻口塞无水无氧转移敏感试剂）
 * - CRUCIBLE_TONGS: 不锈钢坩埚钳（安全夹取马弗炉与台面的高温灼热坩埚）
 * - SPATULA: 不锈钢药匙（定量挖取/投加 0.10 mol 固体，可在酒精灯灼烧除湿）
 * - SCRAPER: 不锈钢刮刀（从升华装置/茄形瓶/抽滤漏斗中刮取固体结晶装瓶）
 * - WASH_BOTTLE: 实验室洗瓶（切换水/乙醇/丙酮快速定量补液冲洗）
 * - GLASS_ROD: 硼硅玻璃棒（手动搅拌混匀/引流）
 */
public class LabToolItem extends Item {
    public enum ToolKind {
        MICROPIPETTE("移液枪", "0.1 µL–1 mL 精密定量移液；潜行右键空气切量程，右键容器吸液/加液"),
        THERMOMETER("精密玻璃温度计", "右键任意容器、热源、马弗炉或干燥箱，精确测定内温与沸点裕度"),
        VACUUM_GAUGE("指针式真空压力表", "右键任意真空泵、旋片油泵、冷阱、Schlenk 管或烧瓶，读取真实真空度"),
        SYRINGE("气密玻璃注射器", "专用于穿刺橡胶翻口塞，在不断惰性气氛保护下转移空气/水敏感液体"),
        CRUCIBLE_TONGS("不锈钢坩埚钳", "安全夹取马弗炉或台面上的高温灼热陶瓷坩埚，防止烫伤"),
        SPATULA("不锈钢药匙", "精准定量取用 0.10 mol 固体试剂；右键燃着酒精灯可灼烧除湿"),
        SCRAPER("不锈钢刮刀", "从升华装置冷指、茄形瓶或布氏漏斗滤饼中干净刮取固体结晶装瓶"),
        WASH_BOTTLE("实验室洗瓶", "潜行右键空气切换溶剂 (去离子水/乙醇/丙酮)，右键容器冲洗补液 0.25 mol"),
        GLASS_ROD("硼硅玻璃棒", "右键烧杯、锥形瓶或烧瓶进行手动搅拌混匀与引流");

        private final String nameZh;
        private final String descZh;
        ToolKind(String nameZh, String descZh) { this.nameZh = nameZh; this.descZh = descZh; }
        public String getNameZh() { return nameZh; }
        public String getDescZh() { return descZh; }
    }

    private static final double[] PIPETTE_VOLS = {0.05, 0.10, 0.25, 0.50};
    private static final String[] WASH_SMILES = {"O", "CCO", "CC(=O)C"};
    private static final String[] WASH_NAMES = {"去离子水 (H2O)", "无水乙醇 (EtOH)", "分析纯丙酮 (Acetone)"};

    private final ToolKind kind;

    public LabToolItem(ToolKind kind, Properties properties) {
        super(properties);
        this.kind = kind;
    }

    public ToolKind getKind() { return kind; }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player.isShiftKeyDown()) {
            if (kind == ToolKind.MICROPIPETTE) {
                if (!level.isClientSide) {
                    int idx = (stack.getOrCreateTag().getInt("PipetteIdx") + 1) % PIPETTE_VOLS.length;
                    stack.getOrCreateTag().putInt("PipetteIdx", idx);
                    player.displayClientMessage(Component.literal(
                            String.format("[移液枪] 设定定量移取量程 -> %.2f mol", PIPETTE_VOLS[idx]))
                            .withStyle(ChatFormatting.AQUA), true);
                }
                return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
            }
            if (kind == ToolKind.WASH_BOTTLE) {
                if (!level.isClientSide) {
                    int idx = (stack.getOrCreateTag().getInt("WashIdx") + 1) % WASH_SMILES.length;
                    stack.getOrCreateTag().putInt("WashIdx", idx);
                    player.displayClientMessage(Component.literal(
                            "[洗瓶] 切换内装冲洗溶剂 -> " + WASH_NAMES[idx]).withStyle(ChatFormatting.AQUA), true);
                }
                return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
            }
        }
        return super.use(level, player, hand);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        BlockPos pos = ctx.getClickedPos();
        Player player = ctx.getPlayer();
        if (player == null) return InteractionResult.PASS;
        ItemStack stack = ctx.getItemInHand();
        BlockEntity be = level.getBlockEntity(pos);

        if (level.isClientSide) return InteractionResult.SUCCESS;

        return switch (kind) {
            case MICROPIPETTE -> handlePipetteOrSyringe(level, pos, player, stack, be, false);
            case SYRINGE -> handlePipetteOrSyringe(level, pos, player, stack, be, true);
            case THERMOMETER -> handleThermometer(level, pos, player, be);
            case VACUUM_GAUGE -> handleVacuumGauge(level, pos, player, be);
            case CRUCIBLE_TONGS -> handleCrucibleTongs(level, pos, player, be);
            case SPATULA -> handleSpatula(level, pos, player, stack, be);
            case SCRAPER -> handleScraper(level, pos, player, be);
            case WASH_BOTTLE -> handleWashBottle(level, pos, player, stack, be);
            case GLASS_ROD -> handleGlassRod(level, pos, player, be);
        };
    }

    private InteractionResult handlePipetteOrSyringe(Level level, BlockPos pos, Player player,
                                                     ItemStack stack, @Nullable BlockEntity be, boolean isSyringe) {
        if (!(be instanceof ReactionFlaskBlockEntity flask)) return InteractionResult.PASS;
        String label = isSyringe ? "气密玻璃注射器" : "微量移液枪";

        // 橡胶翻口塞专享穿刺提示
        if (!isSyringe && flask.getCondenserType() == CondenserType.RUBBER_SEPTUM) {
            player.displayClientMessage(Component.literal("[移液枪] 瓶口封有橡胶翻口塞，请改用气密玻璃注射器穿刺操作！").withStyle(ChatFormatting.YELLOW), true);
            return InteractionResult.SUCCESS;
        }

        Mixture heldMix = loadToolMixture(stack);
        // 气密玻璃注射器专属：空针时若副手持非空试剂瓶（如 t-BuLi / n-BuLi 隔膜瓶），直接穿刺橡胶翻口塞无水无氧定量注入！
        if (isSyringe && heldMix.isEmpty()) {
            ItemStack offhand = player.getOffhandItem();
            if (offhand.getItem() instanceof ReagentBottleItem) {
                Mixture bottleMix = ReagentBottleItem.readMixture(offhand);
                if (!bottleMix.isEmpty()) {
                    double ratio = Math.min(1.0, 0.50 / Math.max(0.01, bottleMix.getTotalMoles()));
                    // 若瓶内是商业强碱溶液（溶质+烷烃/醚总摩尔约 2~3 mol），每次精准抽取 1/2 瓶（含 0.5 mol 溶质）
                    Mixture dose = bottleMix.extractFraction(ratio < 0.45 ? 0.50 : 1.0);
                    flask.pourIn(dose);
                    if (!player.getAbilities().instabuild) {
                        if (bottleMix.isEmpty()) {
                            player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(offhand.getItem()));
                        } else {
                            ItemStack updated = ReagentBottleItem.createFromMixture(bottleMix);
                            if (offhand.hasTag() && offhand.getTag().contains(ReagentBottleItem.TAG_LABEL)) {
                                updated.getOrCreateTag().putString(ReagentBottleItem.TAG_LABEL,
                                        offhand.getTag().getString(ReagentBottleItem.TAG_LABEL));
                            }
                            player.setItemInHand(InteractionHand.OFF_HAND, updated);
                        }
                    }
                    level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.PLAYERS, 0.6f, 1.55f);
                    String septumNote = flask.getCondenserType() == CondenserType.RUBBER_SEPTUM
                            ? "（穿刺橡胶翻口塞 · 无水无氧安全转移）" : "（经注射器转移）";
                    player.displayClientMessage(Component.literal(String.format(
                            "[气密玻璃注射器] 已从副手试剂瓶定量注入 %.2f mol%s", dose.getTotalMoles(), septumNote))
                            .withStyle(ChatFormatting.GREEN), true);
                    return InteractionResult.CONSUME;
                }
            }
        }
        if (heldMix.isEmpty()) {
            if (flask.getMixture().isEmpty()) {
                player.displayClientMessage(Component.literal("[" + label + "] 目标容器为空，无法吸液").withStyle(ChatFormatting.YELLOW), true);
                return InteractionResult.SUCCESS;
            }
            double vol = isSyringe ? 0.25 : PIPETTE_VOLS[stack.getOrCreateTag().getInt("PipetteIdx") % PIPETTE_VOLS.length];
            Mixture drawn = flask.extractLiquidPhase(vol);
            if (drawn.isEmpty()) {
                player.displayClientMessage(Component.literal("[" + label + "] 容器内无液相可吸取（当前仅含固相或气相）")
                        .withStyle(ChatFormatting.YELLOW), true);
                return InteractionResult.SUCCESS;
            }
            var unstableRep = ReagentBottleItem.sanitizeForBottle(drawn);
            if (!isSyringe) ReagentBottleItem.stripStrictPureGases(drawn);
            saveToolMixture(stack, drawn);
            level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.PLAYERS, 0.6f, 1.55f);
            String septumNote = (isSyringe && flask.getCondenserType() == CondenserType.RUBBER_SEPTUM) ? "（无破气穿刺翻口塞）" : "";
            String unstableNote = unstableRep.decomposedAny() ? " | ⚠ " + unstableRep.shortMessageZh() : "";
            player.displayClientMessage(Component.literal(String.format(
                    "[%s] 已定量吸取 %.2f mol%s%s", label, drawn.getTotalMoles(), septumNote, unstableNote))
                    .withStyle(unstableRep.decomposedAny() ? ChatFormatting.GOLD : ChatFormatting.AQUA), true);
        } else {
            flask.pourIn(heldMix);
            saveToolMixture(stack, new Mixture());
            level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.PLAYERS, 0.6f, 1.45f);
            String septumNote = (isSyringe && flask.getCondenserType() == CondenserType.RUBBER_SEPTUM) ? "（无水无氧穿刺加料）" : "";
            player.displayClientMessage(Component.literal(String.format(
                    "[%s] 已定量注入 %.2f mol%s", label, heldMix.getTotalMoles(), septumNote)).withStyle(ChatFormatting.GREEN), true);
        }
        return InteractionResult.CONSUME;
    }

    private InteractionResult handleThermometer(Level level, BlockPos pos, Player player, @Nullable BlockEntity be) {
        if (be instanceof ReactionFlaskBlockEntity flask) {
            double tempC = flask.getMixture().getTemperatureK() - 273.15;
            double heaterC = flask.getHeaterTargetTempK() - 273.15;
            double lowestBpC = Double.MAX_VALUE;
            String lowestBpSmiles = null;
            for (String smi : flask.getMixture().getPresentSpecies()) {
                double bp = ChemDatabase.getInstance().getCompound(smi)
                        .map(i -> ChemPhysics.effectiveBoilingPointK(i.boilingPointK(), flask.getVacuumPressurePa()) - 273.15)
                        .orElse(100.0);
                if (bp < lowestBpC) {
                    lowestBpC = bp;
                    lowestBpSmiles = smi;
                }
            }
            String bpStr;
            if (lowestBpC >= 1e5) {
                bpStr = "";
            } else if (lowestBpSmiles != null && RealisticSynthesisManager.isHidden(level, lowestBpSmiles)) {
                bpStr = " | 体系最低沸点 未知";
            } else {
                bpStr = String.format(" | 体系最低沸点 %.1f°C", lowestBpC);
            }
            player.displayClientMessage(Component.literal(String.format(
                    "[精密温度计] 反应内温: %.1f°C | 热源设定: %.1f°C%s", tempC, heaterC, bpStr)).withStyle(ChatFormatting.GOLD), false);
            return InteractionResult.CONSUME;
        }
        if (be instanceof ILabHeatSource heater) {
            player.displayClientMessage(Component.literal(String.format(
                    "[精密温度计] %s：设定温度 %.1f°C (上限 %.0f°C)",
                    heater.getHeaterLabel(), heater.getEffectiveTargetTempK() - 273.15, heater.getMaxTempC())).withStyle(ChatFormatting.GOLD), true);
            return InteractionResult.CONSUME;
        }
        if (be instanceof MuffleFurnaceBlockEntity furnace) {
            player.displayClientMessage(Component.literal(String.format(
                    "[精密温度计] 高温马弗炉：实测炉温 %.0f°C / 目标 %.0f°C",
                    furnace.getCurrentTempC(), furnace.getTargetTempC())).withStyle(ChatFormatting.RED), true);
            return InteractionResult.CONSUME;
        }
        if (be instanceof CrucibleBlockEntity cruc) {
            player.displayClientMessage(Component.literal(String.format(
                    "[精密温度计] 陶瓷坩埚表面温度：%.1f°C", cruc.getTemperatureC())).withStyle(ChatFormatting.GOLD), true);
            return InteractionResult.CONSUME;
        }
        return InteractionResult.PASS;
    }

    private InteractionResult handleVacuumGauge(Level level, BlockPos pos, Player player, @Nullable BlockEntity be) {
        double pa = -1;
        String name = "";
        if (ITubingTarget.isVacuumSource(level, pos)) {
            pa = ITubingTarget.getVacuumSourcePressurePa(level, pos);
            name = (be instanceof OilVacuumPumpBlockEntity) ? "旋片式油真空泵"
                    : (be instanceof VacuumTrapBlockEntity) ? "减压冷阱" : "循环水真空泵";
        } else if (be instanceof ReactionFlaskBlockEntity flask) {
            pa = flask.getVacuumPressurePa();
            name = "反应烧瓶体系";
        } else if (be instanceof DesiccatorBlockEntity des) {
            pa = des.isUnderVacuum() ? 4000.0 : Mixture.ATM_PRESSURE_PA;
            name = "玻璃干燥器";
        } else if (be instanceof SchlenkLineBlockEntity sch) {
            pa = sch.isVacuumReady() ? 200.0 : Mixture.ATM_PRESSURE_PA;
            name = "Schlenk 双排管";
        }
        if (pa > 0) {
            double atm = pa / 101325.0;
            double kpa = pa / 1000.0;
            double torr = pa / 133.322;
            player.displayClientMessage(Component.literal(String.format(
                    "[真空压力表] %s：%.4f atm | %.2f kPa | %.1f Torr", name, atm, kpa, torr))
                    .withStyle(atm < 0.1 ? ChatFormatting.AQUA : ChatFormatting.GRAY), false);
            return InteractionResult.CONSUME;
        }
        return InteractionResult.PASS;
    }

    private InteractionResult handleCrucibleTongs(Level level, BlockPos pos, Player player, @Nullable BlockEntity be) {
        if (be instanceof MuffleFurnaceBlockEntity furnace) {
            if (!furnace.hasCrucible()) {
                player.displayClientMessage(Component.literal("[坩埚钳] 马弗炉内当前没有坩埚").withStyle(ChatFormatting.GRAY), true);
                return InteractionResult.CONSUME;
            }
            double t = furnace.getCurrentTempC();
            boolean cal = furnace.isCalcined();
            Mixture m = furnace.removeCrucible();
            ItemStack item = CrucibleBlockItem.createWithData(ModBlocks.CRUCIBLE.get(), m, t, cal);
            if (!player.getInventory().add(item)) player.drop(item, false);
            level.playSound(null, pos, SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS, 0.65f, 1.3f);
            player.displayClientMessage(Component.literal(String.format(
                    "[坩埚钳] 已安全夹出 %.0f°C 灼热坩埚！请迅速放入玻璃干燥器冷却", t)).withStyle(ChatFormatting.GREEN), true);
            return InteractionResult.CONSUME;
        }
        if (be instanceof CrucibleBlockEntity cruc) {
            ItemStack item = CrucibleBlockItem.createWithData(ModBlocks.CRUCIBLE.get(), cruc.getContents(), cruc.getTemperatureC(), cruc.isCalcined());
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
            if (!player.getInventory().add(item)) player.drop(item, false);
            level.playSound(null, pos, SoundEvents.ITEM_PICKUP, SoundSource.PLAYERS, 0.7f, 1.2f);
            player.displayClientMessage(Component.literal(String.format(
                    "[坩埚钳] 已安全夹起陶瓷坩埚 (%.0f°C)", cruc.getTemperatureC())).withStyle(ChatFormatting.AQUA), true);
            return InteractionResult.CONSUME;
        }
        return InteractionResult.PASS;
    }

    private InteractionResult handleSpatula(Level level, BlockPos pos, Player player, ItemStack stack, @Nullable BlockEntity be) {
        if (level.getBlockState(pos).getBlock() instanceof AlcoholLampBlock && level.getBlockState(pos).getValue(AlcoholLampBlock.LIT)) {
            level.playSound(null, pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.4f, 1.8f);
            player.displayClientMessage(Component.literal("[药匙] 已在酒精灯外焰灼烧干燥灭菌！").withStyle(ChatFormatting.GOLD), true);
            return InteractionResult.CONSUME;
        }
        if (be instanceof ReactionFlaskBlockEntity flask) {
            Mixture held = loadToolMixture(stack);
            if (held.isEmpty() && !flask.getMixture().isEmpty()) {
                Mixture scoop = flask.extractSolidPhase(0.10);
                if (scoop.isEmpty()) {
                    player.displayClientMessage(Component.literal("[药匙] 容器内无固相晶体，请用移液枪或试剂瓶取液")
                            .withStyle(ChatFormatting.YELLOW), true);
                    return InteractionResult.CONSUME;
                }
                var unstableRep = ReagentBottleItem.sanitizeForBottle(scoop);
                ReagentBottleItem.stripStrictPureGases(scoop);
                saveToolMixture(stack, scoop);
                level.playSound(null, pos, SoundEvents.SAND_BREAK, SoundSource.PLAYERS, 0.5f, 1.4f);
                String unstableNote = unstableRep.decomposedAny() ? " | ⚠ " + unstableRep.shortMessageZh() : "";
                player.displayClientMessage(Component.literal(String.format("[药匙] 已舀取 %.2f mol 样品%s", scoop.getTotalMoles(), unstableNote))
                        .withStyle(unstableRep.decomposedAny() ? ChatFormatting.GOLD : ChatFormatting.AQUA), true);
            } else if (!held.isEmpty()) {
                flask.pourIn(held);
                saveToolMixture(stack, new Mixture());
                level.playSound(null, pos, SoundEvents.SAND_PLACE, SoundSource.PLAYERS, 0.5f, 1.3f);
                player.displayClientMessage(Component.literal(String.format("[药匙] 已定量投入 %.2f mol 样品", held.getTotalMoles())).withStyle(ChatFormatting.GREEN), true);
            }
            return InteractionResult.CONSUME;
        }
        return InteractionResult.PASS;
    }

    private InteractionResult handleScraper(Level level, BlockPos pos, Player player, @Nullable BlockEntity be) {
        if (be instanceof SublimationApparatusBlockEntity sub) {
            if (sub.getSublimateCrystals().isEmpty()) {
                player.displayClientMessage(Component.literal("[刮刀] 升华冷指上尚无结晶可刮").withStyle(ChatFormatting.YELLOW), true);
                return InteractionResult.CONSUME;
            }
            Mixture out = sub.scrapeCrystals();
            ItemStack bottle = ReagentBottleItem.createFromMixture(out);
            if (!player.getInventory().add(bottle)) player.drop(bottle, false);
            level.playSound(null, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.8f, 1.4f);
            player.displayClientMessage(Component.literal(String.format("[刮刀] 已从冷指刮取高纯升华结晶 %.2f mol 并装瓶！", out.getTotalMoles())).withStyle(ChatFormatting.GREEN), true);
            return InteractionResult.CONSUME;
        }
        if (be instanceof LabVesselBlockEntity vessel && vessel.getVesselKind() == LabVesselBlock.VesselKind.PEAR_SHAPED) {
            if (vessel.getMixture().isEmpty()) return InteractionResult.CONSUME;
            Mixture out = vessel.extractSolidPhase(999.0);
            if (out.isEmpty()) {
                player.displayClientMessage(Component.literal("[刮刀] 茄形瓶内无固相结晶可刮取").withStyle(ChatFormatting.YELLOW), true);
                return InteractionResult.CONSUME;
            }
            ReagentBottleItem.stripStrictPureGases(out);
            ItemStack bottle = ReagentBottleItem.createFromMixture(out);
            if (!player.getInventory().add(bottle)) player.drop(bottle, false);
            level.playSound(null, pos, SoundEvents.SAND_BREAK, SoundSource.BLOCKS, 0.6f, 1.35f);
            player.displayClientMessage(Component.literal(String.format("[刮刀] 已从茄形瓶完整刮出 %.2f mol 固体产物！", out.getTotalMoles())).withStyle(ChatFormatting.GREEN), true);
            return InteractionResult.CONSUME;
        }
        if (be instanceof MortarPestleBlockEntity mortar && !mortar.getContents().isEmpty()) {
            boolean fine = mortar.isFinePowder();
            Mixture out = mortar.takeAll();
            ItemStack bottle = ReagentBottleItem.createFromMixture(out);
            if (fine) bottle.getOrCreateTag().putBoolean("GroundPowder", true);
            if (!player.getInventory().add(bottle)) player.drop(bottle, false);
            level.playSound(null, pos, SoundEvents.SAND_BREAK, SoundSource.BLOCKS, 0.6f, 1.35f);
            player.displayClientMessage(Component.literal("[刮刀] 已将研钵内粉末完整刮出装瓶！").withStyle(ChatFormatting.GREEN), true);
            return InteractionResult.CONSUME;
        }
        return InteractionResult.PASS;
    }

    private InteractionResult handleWashBottle(Level level, BlockPos pos, Player player, ItemStack stack, @Nullable BlockEntity be) {
        int idx = stack.getOrCreateTag().getInt("WashIdx") % WASH_SMILES.length;
        String smi = WASH_SMILES[idx];
        String name = WASH_NAMES[idx];
        if (be instanceof ReactionFlaskBlockEntity flask) {
            Mixture add = new Mixture();
            add.addSpecies(smi, 0.25, Mixture.ROOM_TEMP_K);
            flask.pourIn(add);
            level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.PLAYERS, 0.6f, 1.45f);
            player.displayClientMessage(Component.literal("[洗瓶] 挤入 0.25 mol " + name + " 冲洗器壁并补液").withStyle(ChatFormatting.AQUA), true);
            return InteractionResult.CONSUME;
        }
        return InteractionResult.PASS;
    }

    private InteractionResult handleGlassRod(Level level, BlockPos pos, Player player, @Nullable BlockEntity be) {
        if (be instanceof ReactionFlaskBlockEntity flask && level instanceof net.minecraft.server.level.ServerLevel sl) {
            String msg = flask.stirWithGlassRod(sl, pos);
            if (!msg.isEmpty()) {
                level.playSound(null, pos, SoundEvents.GLASS_HIT, SoundSource.BLOCKS, 0.55f, 1.6f);
                player.displayClientMessage(Component.literal("[玻璃棒] " + msg).withStyle(ChatFormatting.AQUA), true);
            }
            return InteractionResult.CONSUME;
        }
        return InteractionResult.PASS;
    }

    private static Mixture loadToolMixture(ItemStack stack) {
        Mixture m = new Mixture();
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains("ToolMix")) m.loadFromTag(tag.getCompound("ToolMix"));
        return m;
    }

    private static void saveToolMixture(ItemStack stack, Mixture m) {
        if (m == null || m.isEmpty()) {
            if (stack.hasTag()) stack.getTag().remove("ToolMix");
        } else {
            stack.getOrCreateTag().put("ToolMix", m.saveToTag());
        }
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal(kind.getDescZh()).withStyle(ChatFormatting.GRAY));
        if (kind == ToolKind.MICROPIPETTE) {
            double v = PIPETTE_VOLS[stack.hasTag() ? (stack.getTag().getInt("PipetteIdx") % PIPETTE_VOLS.length) : 0];
            tooltip.add(Component.literal(String.format("当前量程: %.2f mol", v)).withStyle(ChatFormatting.AQUA));
        } else if (kind == ToolKind.WASH_BOTTLE) {
            int idx = stack.hasTag() ? (stack.getTag().getInt("WashIdx") % WASH_NAMES.length) : 0;
            tooltip.add(Component.literal("内装溶剂: " + WASH_NAMES[idx]).withStyle(ChatFormatting.AQUA));
        }
        Mixture held = loadToolMixture(stack);
        if (!held.isEmpty()) {
            tooltip.add(Component.literal(String.format("已吸取样品: %.2f mol", held.getTotalMoles())).withStyle(ChatFormatting.GREEN));
        }
    }
}
