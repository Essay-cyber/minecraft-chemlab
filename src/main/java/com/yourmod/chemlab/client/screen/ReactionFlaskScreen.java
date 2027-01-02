package com.yourmod.chemlab.client.screen;

import com.yourmod.chemlab.block.entity.AutoclaveBlockEntity;
import com.yourmod.chemlab.block.entity.DryIceAcetoneBathBlockEntity;
import com.yourmod.chemlab.block.entity.HeatingMantleBlockEntity;
import com.yourmod.chemlab.block.entity.IceBathBlockEntity;
import com.yourmod.chemlab.block.entity.LabHeaterBlockEntity;
import com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity;
import com.yourmod.chemlab.block.LabStandBlock;
import com.yourmod.chemlab.core.model.ILabHeatSource;
import net.minecraft.world.level.block.entity.BlockEntity;
import com.yourmod.chemlab.core.chemistry.EnergeticHazardHelper;
import com.yourmod.chemlab.core.chemistry.ReactorPhaseModel;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.chemistry.UnstableSpeciesHelper;
import com.yourmod.chemlab.core.chemistry.SolubilityHelper;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.CondenserType;
import com.yourmod.chemlab.core.model.GasChemistryHelper;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.model.StirBarShape;
import com.yourmod.chemlab.item.tooltip.MoleculeTooltipComponent;
import com.yourmod.chemlab.menu.ReactionFlaskMenu;
import com.yourmod.chemlab.network.ModNetwork;
import com.yourmod.chemlab.network.ReactionFlaskControlPacket;
import com.yourmod.chemlab.network.ReactionFlaskControlPacket.Action;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 圆底反应烧瓶实时分析与调试界面
 */
public class ReactionFlaskScreen extends AbstractContainerScreen<ReactionFlaskMenu> {
    private static final int VISIBLE_ROWS = 5;

    private Button removeCondenserBtn;
    private Button collectDistillateBtn;
    private Button sealedBtn;
    private Button extractBarBtn;
    private Button mantleBtn;
    private Button scrollUpBtn;
    private Button scrollDownBtn;
    private int scrollOffset = 0;

    public ReactionFlaskScreen(ReactionFlaskMenu menu, Inventory playerInv, Component title) {
        super(menu, playerInv, title);
        this.imageWidth = 286;
        this.imageHeight = 216;
    }

    @Override
    protected void init() {
        super.init();
        int x = this.leftPos;
        int y = this.topPos;

        // 组分列表翻页按钮
        scrollUpBtn = addRenderableWidget(Button.builder(Component.literal("▲"), btn -> {
            if (scrollOffset > 0) scrollOffset--;
        }).bounds(x + 258, y + 73, 16, 14).build());

        scrollDownBtn = addRenderableWidget(Button.builder(Component.literal("▼"), btn -> {
            ReactionFlaskBlockEntity flask = menu.getBlockEntity();
            if (flask != null) {
                int maxOffset = Math.max(0, flask.getMixture().getMolesView().size() - VISIBLE_ROWS);
                if (scrollOffset < maxOffset) scrollOffset++;
            }
        }).bounds(x + 258, y + 141, 16, 14).build());

        // 第一排：实验装置操作（高压反应釜禁止虚空加压，改为气源直充状态提示/泄压/密闭/内置搅拌/检索）
        removeCondenserBtn = addRenderableWidget(Button.builder(Component.literal("拆冷凝"), btn -> {
            if (menu.getBlockEntity() instanceof AutoclaveBlockEntity) {
                sendAction(Action.PRESSURIZE_AUTOCLAVE, 0);
            } else {
                sendAction(Action.REMOVE_CONDENSER, 0);
            }
        }).bounds(x + 10, y + 164, 48, 19).build());

        collectDistillateBtn = addRenderableWidget(Button.builder(Component.literal("收馏分"), btn -> {
            ReactionFlaskBlockEntity f = menu.getBlockEntity();
            if (f instanceof AutoclaveBlockEntity) {
                sendAction(Action.VENT_AUTOCLAVE, 0);
            } else if (f != null && f.hasDroppingFunnel()) {
                sendAction(Action.CYCLE_DRIP_RATE, 0);
            } else {
                sendAction(Action.COLLECT_DISTILLATE, 0);
            }
        }).bounds(x + 60, y + 164, 46, 19).build());

        sealedBtn = addRenderableWidget(Button.builder(Component.literal("密闭:关"), btn ->
                sendAction(Action.TOGGLE_SEALED, 0)
        ).bounds(x + 108, y + 164, 44, 19).build());

        extractBarBtn = addRenderableWidget(Button.builder(Component.literal("取磁子"), btn -> {
            if (menu.getBlockEntity() instanceof AutoclaveBlockEntity) {
                sendAction(Action.TOGGLE_AUTOCLAVE_STIR, 0);
            } else {
                sendAction(Action.EXTRACT_STIR_BAR, 0);
            }
        }).bounds(x + 154, y + 164, 44, 19).build());

        addRenderableWidget(Button.builder(Component.literal("检索"), btn ->
                sendAction(Action.FORCE_REFRESH_REACTION, 0)
        ).bounds(x + 200, y + 164, 32, 19).build());

        mantleBtn = addRenderableWidget(Button.builder(Component.literal("电热套"), btn -> {
            if (menu.getBlockEntity() instanceof AutoclaveBlockEntity) {
                sendAction(Action.PRESSURIZE_AUTOCLAVE, 0);
            } else {
                sendAction(Action.OPEN_BELOW_MANTLE, 0);
            }
        }).bounds(x + 234, y + 164, 42, 19).build());

        // 第二排：快捷调试工具
        addRenderableWidget(Button.builder(Component.literal("温度 -20°"), btn ->
                sendAction(Action.ADJUST_DEBUG_TEMP_C, -20.0)
        ).bounds(x + 10, y + 187, 54, 19).build());

        addRenderableWidget(Button.builder(Component.literal("温度 +20°"), btn ->
                sendAction(Action.ADJUST_DEBUG_TEMP_C, 20.0)
        ).bounds(x + 67, y + 187, 54, 19).build());

        addRenderableWidget(Button.builder(Component.literal("重置室温"), btn ->
                sendAction(Action.RESET_TEMP_ROOM, 0)
        ).bounds(x + 124, y + 187, 48, 19).build());

        addRenderableWidget(Button.builder(Component.literal("清催化剂"), btn ->
                sendAction(Action.CLEAR_CATALYSTS, 0)
        ).bounds(x + 175, y + 187, 50, 19).build());

        addRenderableWidget(Button.builder(Component.literal("清空烧瓶"), btn ->
                sendAction(Action.CLEAR_FLASK, 0)
        ).bounds(x + 228, y + 187, 48, 19).build());

        refreshButtonStates();
    }

    private void sendAction(Action action, double value) {
        ModNetwork.sendToServer(new ReactionFlaskControlPacket(menu.getBlockPos(), action, value));
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        refreshButtonStates();
    }

    private void refreshButtonStates() {
        ReactionFlaskBlockEntity flask = menu.getBlockEntity();
        if (flask instanceof AutoclaveBlockEntity auto) {
            int gCnt = auto.getGasTubingCount();
            removeCondenserBtn.active = true;
            removeCondenserBtn.setMessage(Component.literal(gCnt > 0 ? ("通气" + gCnt + "路") : "气源加压"));
            collectDistillateBtn.active = auto.getMixture().getPressurePa() > Mixture.ATM_PRESSURE_PA + 5000.0;
            collectDistillateBtn.setMessage(Component.literal("泄压"));
            sealedBtn.setMessage(Component.literal(auto.isSealed() ? "密闭:开" : "密闭:关"));
            extractBarBtn.active = true;
            extractBarBtn.setMessage(Component.literal(auto.isBuiltinStirring() ? "搅拌:开" : "搅拌:关"));
            mantleBtn.active = false;
            mantleBtn.setMessage(Component.literal(auto.isGasSupplyActive() ? "保压中" : "待钢瓶"));
            int total = flask.getMixture().getMolesView().size();
            int maxOffset = Math.max(0, total - VISIBLE_ROWS);
            if (scrollOffset > maxOffset) scrollOffset = maxOffset;
            scrollUpBtn.active = scrollOffset > 0;
            scrollDownBtn.active = scrollOffset < maxOffset;
            return;
        }
        if (flask != null) {
            removeCondenserBtn.active = flask.hasCondenser();
            if (flask.hasDroppingFunnel()) {
                collectDistillateBtn.active = true;
                String shortRate = switch (flask.getDripRateLevel()) {
                    case 1 -> "滴:慢";
                    case 2 -> "滴:中";
                    case 3 -> "滴:快";
                    default -> "滴:停";
                };
                collectDistillateBtn.setMessage(Component.literal(shortRate));
            } else {
                collectDistillateBtn.setMessage(Component.literal("收馏分"));
                collectDistillateBtn.active = flask.hasDistillate();
            }
            sealedBtn.setMessage(Component.literal(flask.isSealed() ? "密闭:开" : "密闭:关"));
            extractBarBtn.active = flask.hasStirBar();
            int total = flask.getMixture().getMolesView().size();
            int maxOffset = Math.max(0, total - VISIBLE_ROWS);
            if (scrollOffset > maxOffset) scrollOffset = maxOffset;
            scrollUpBtn.active = scrollOffset > 0;
            scrollDownBtn.active = scrollOffset < maxOffset;
        }
        BlockEntity belowThermal = findBelowThermalEntity();
        mantleBtn.active = belowThermal != null;
        if (belowThermal instanceof HeatingMantleBlockEntity) {
            mantleBtn.setMessage(Component.literal("电热套"));
        } else if (belowThermal instanceof DryIceAcetoneBathBlockEntity || belowThermal instanceof IceBathBlockEntity) {
            mantleBtn.setMessage(Component.literal("冷浴槽"));
        } else if (belowThermal instanceof LabHeaterBlockEntity) {
            mantleBtn.setMessage(Component.literal("控温器"));
        } else if (belowThermal != null) {
            mantleBtn.setMessage(Component.literal("热源"));
        } else {
            mantleBtn.setMessage(Component.literal("温控"));
        }
    }

    private BlockEntity findBelowThermalEntity() {
        Level level = Minecraft.getInstance().level;
        if (level == null) return null;
        var belowPos = menu.getBlockPos().below();
        BlockEntity be = level.getBlockEntity(belowPos);
        if (be instanceof ILabHeatSource) return be;
        if (level.getBlockState(belowPos).getBlock() instanceof LabStandBlock) {
            BlockEntity under = level.getBlockEntity(belowPos.below());
            if (under instanceof ILabHeatSource) return under;
        }
        return null;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        super.render(g, mouseX, mouseY, partialTick);
        renderSpeciesHoverTooltip(g, mouseX, mouseY);
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        int x = this.leftPos;
        int y = this.topPos;
        int w = this.imageWidth;
        int h = this.imageHeight;

        // 外框与面板底色
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF3E5066);
        g.fill(x, y, x + w, y + h, 0xFF161C24);

        // 顶栏
        g.fill(x, y, x + w, y + 22, 0xFF232D3B);
        g.fill(x, y + 22, x + w, y + 23, 0xFF3A4B63);

        // 左侧烧瓶遥测区
        g.fill(x + 10, y + 28, x + 98, y + 158, 0xFF0E141C);
        g.renderOutline(x + 10, y + 28, 88, 130, 0xFF2E3F54);

        // 右侧反应状态栏
        g.fill(x + 103, y + 28, x + w - 10, y + 49, 0xFF101824);
        g.renderOutline(x + 103, y + 28, w - 113, 21, 0xFF33475E);

        // 右侧催化剂栏
        g.fill(x + 103, y + 52, x + w - 10, y + 68, 0xFF101824);
        g.renderOutline(x + 103, y + 52, w - 113, 16, 0xFF2A3B50);

        // 右侧组分列表框
        g.fill(x + 103, y + 71, x + w - 10, y + 158, 0xFF0E141C);
        g.renderOutline(x + 103, y + 71, w - 113, 87, 0xFF2E3F54);

        ReactionFlaskBlockEntity flask = menu.getBlockEntity();
        if (flask == null) return;

        // 绘制左侧实时烧瓶与冷凝管液面示意图
        int bulbX = x + 32;
        int bulbY = y + 51;
        int bulbW = 44;
        int bulbH = 34;
        // 烧瓶颈
        g.fill(x + 47, y + 40, x + 61, y + 52, 0xFF1B2736);
        g.renderOutline(x + 47, y + 40, 14, 12, 0xFF7FA8C9);

        // 顶部已装配冷凝管微型示意（直形 / 球形 / 蛇形）
        CondenserType condType = flask.getCondenserType();
        if (condType.isPresent()) {
            g.fill(x + 46, y + 30, x + 62, y + 41, 0x664BB8DF);
            g.renderOutline(x + 46, y + 30, 16, 11, 0xFF7DD8F8);
            switch (condType) {
                case LIEBIG, DISTILLATION_HEAD, CLAISEN_HEAD, VIGREUX -> {
                    g.fill(x + 53, y + 30, x + 55, y + 41, 0xFFEAF7FF);
                    // 侧出蒸馏弯管示意（若串接了直型冷凝管则加绘蓝色水冷夹套段）
                    g.fill(x + 62, y + 34, x + 71, y + 36, 0xFF9DE2FA);
                    g.fill(x + 69, y + 36, x + 71, y + 42, 0xFF9DE2FA);
                    if (flask.hasAttachedLiebig()) {
                        g.fill(x + 65, y + 32, x + 75, y + 38, 0x7732C5FF);
                        g.renderOutline(x + 65, y + 32, 10, 6, 0xFF7DD8F8);
                    }
                }
                case ALLIHN -> {
                    g.fill(x + 51, y + 31, x + 57, y + 34, 0xFFEAF7FF);
                    g.fill(x + 51, y + 36, x + 57, y + 39, 0xFFEAF7FF);
                }
                case GRAHAM -> {
                    g.fill(x + 49, y + 32, x + 59, y + 33, 0xFFFFFFFF);
                    g.fill(x + 49, y + 35, x + 59, y + 36, 0xFFFFFFFF);
                    g.fill(x + 49, y + 38, x + 59, y + 39, 0xFFFFFFFF);
                }
                case DROPPING_FUNNEL -> {
                    double dMol = flask.getDropperMixture().getTotalMoles();
                    if (dMol > Mixture.EPSILON_MOLES) {
                        int dh = (int) Math.round(9 * Math.max(0.2, Math.min(0.9, dMol / 2.0)));
                        g.fill(x + 48, y + 40 - dh, x + 60, y + 40, 0xCC000000 | (flask.getCachedDropperColor() & 0xFFFFFF));
                    }
                    // 右侧压力平衡细管示意
                    g.fill(x + 63, y + 32, x + 65, y + 41, 0xFF9DE2FA);
                }
                case NONE -> {}
            }
        }

        // 烧瓶球体四相真实剖面渲染：固相堆积 + 单/双液相分层（含分液界面线） + 顶空气相雾化
        g.fill(bulbX, bulbY, bulbX + bulbW, bulbY + bulbH, 0xFF16202C);
        g.renderOutline(bulbX, bulbY, bulbW, bulbH, 0xFF8DB8DB);

        ReactorPhaseModel.PhaseSnapshot snap = flask.getPhaseSnapshot();
        int innerLeft = bulbX + 2;
        int innerRight = bulbX + bulbW - 2;
        int innerBottom = bulbY + bulbH - 2;
        int innerH = bulbH - 4;
        int curTop = innerBottom;

        if (snap.hasSolid()) {
            double sFrac = Math.max(0.10, Math.min(0.45, snap.solidMoles() / 3.0));
            int sH = Math.max(3, (int) Math.round(innerH * sFrac));
            int sRgb = snap.solidColorRgb() & 0x00FFFFFF;
            g.fill(innerLeft, innerBottom - sH, innerRight, innerBottom, 0xF0000000 | sRgb);
            // 细微颗粒高光点缀
            for (int px = innerLeft + 3; px < innerRight - 2; px += 6) {
                g.fill(px, innerBottom - Math.max(2, sH - 2), px + 2, innerBottom - Math.max(1, sH - 3), 0x80FFFFFF);
            }
            curTop = innerBottom - sH;
        }

        if (snap.hasLiquid() && curTop > bulbY + 4) {
            int availH = curTop - (bulbY + 3);
            double lFrac = Math.max(0.14, Math.min(0.92, snap.liquidMoles() / 3.5));
            int totalLiqH = Math.max(4, Math.min(availH, (int) Math.round(innerH * lFrac)));
            if (snap.twoLiquidPhases()) {
                double lowMol = snap.lowerLiquidMoles();
                double upMol = snap.upperLiquidMoles();
                double lowRatio = lowMol / Math.max(1e-6, lowMol + upMol);
                int lowH = Math.max(2, Math.min(totalLiqH - 2, (int) Math.round(totalLiqH * lowRatio)));
                int upH = Math.max(2, totalLiqH - lowH);
                int lowRgb = snap.lowerLiquidColorRgb() & 0x00FFFFFF;
                int upRgb = snap.upperLiquidColorRgb() & 0x00FFFFFF;
                g.fill(innerLeft, curTop - lowH, innerRight, curTop, 0xD0000000 | lowRgb);
                // 清晰的液-液分液界面线
                g.fill(innerLeft, curTop - lowH - 1, innerRight, curTop - lowH, 0xAAEAF6FF);
                g.fill(innerLeft, curTop - lowH - upH, innerRight, curTop - lowH - 1, 0xC4000000 | upRgb);
                curTop = curTop - lowH - upH;
            } else {
                int lRgb = (snap.aqueousMoles() >= snap.organicMoles() ? snap.aqueousColorRgb() : snap.organicColorRgb()) & 0x00FFFFFF;
                g.fill(innerLeft, curTop - totalLiqH, innerRight, curTop, 0xCC000000 | lRgb);
                curTop = curTop - totalLiqH;
            }
        }

        if (snap.hasGas() && curTop > bulbY + 2) {
            int gRgb = snap.gasColorRgb() & 0x00FFFFFF;
            // 有色气体（如 Cl2/NO2/Br2）透明度略高；无色气体用极淡雾气 + 漂浮气点
            boolean coloredGas = gRgb != 0xDDEEFF && gRgb != 0xFFFFFF;
            int gasAlpha = coloredGas ? 0x55000000 : 0x24000000;
            g.fill(innerLeft, bulbY + 2, innerRight, curTop, gasAlpha | gRgb);
            long t = (System.currentTimeMillis() / 320L);
            for (int i = 0; i < 4; i++) {
                int gx = innerLeft + 4 + ((i * 11 + (int) t) % Math.max(1, (innerRight - innerLeft - 8)));
                int gy = bulbY + 4 + ((i * 7 + (int) (t / 2)) % Math.max(1, (curTop - bulbY - 6)));
                g.fill(gx, gy, gx + 1, gy + 1, 0x99FFFFFF);
            }
        }

        // 瓶底磁力搅拌子微型构型示意（根据放入的不同形状绘制）
        StirBarShape barShape = flask.getStirBarShape();
        if (barShape.isPresent()) {
            int cx = bulbX + bulbW / 2;
            int cy = bulbY + bulbH - 6;
            boolean spinning = flask.isEffectivelyStirring();
            long phase = spinning ? ((System.currentTimeMillis() / 110L) % 4L) : 0L;
            int halfW = (phase == 0 || phase == 2) ? 8 : 5;
            switch (barShape) {
                case OLIVE -> {
                    g.fill(cx - halfW, cy, cx + halfW, cy + 3, 0xFFF2F6FA);
                    g.fill(cx - Math.max(2, halfW - 2), cy - 1, cx + Math.max(2, halfW - 2), cy + 4, 0xFFFFFFFF);
                }
                case OCTAGONAL -> {
                    g.fill(cx - halfW, cy + 1, cx + halfW, cy + 3, 0xFFF2F6FA);
                    g.fill(cx - 1, cy - 1, cx + 2, cy + 4, 0xFF9DD5FF);
                }
                case CROSS -> {
                    g.fill(cx - halfW, cy + 1, cx + halfW, cy + 3, 0xFFF4F8FC);
                    g.fill(cx - 1, cy - 2, cx + 2, cy + 5, 0xFFF4F8FC);
                }
                case TRIANGULAR -> {
                    g.fill(cx - halfW, cy + 2, cx + halfW, cy + 4, 0xFFE6EDF5);
                    g.fill(cx - Math.max(2, halfW - 2), cy, cx + Math.max(2, halfW - 2), cy + 2, 0xFFFFFFFF);
                }
                case GEAR -> {
                    g.fill(cx - 5, cy - 1, cx + 6, cy + 4, 0xFFEAF3FC);
                    g.fill(cx - halfW, cy + 1, cx + halfW, cy + 2, 0xFFFFFFFF);
                    g.fill(cx - 1, cy - 3, cx + 2, cy + 6, 0xFFFFFFFF);
                }
                case NONE -> {}
            }
        }

        // 绘制组分颜色块
        List<Map.Entry<String, Double>> entries = new ArrayList<>(flask.getMixture().getMolesView().entrySet());
        for (int row = 0; row < VISIBLE_ROWS; row++) {
            int idx = scrollOffset + row;
            if (idx >= entries.size()) break;
            String smiles = entries.get(idx).getKey();
            int color = ChemDatabase.getInstance().getCompound(smiles)
                    .map(CompoundInfo::colorRgb)
                    .orElse(0xDDEEFF);
            int rowY = y + 76 + row * 16;
            g.fill(x + 108, rowY + 2, x + 114, rowY + 8, 0xFF000000 | (color & 0xFFFFFF));
            g.renderOutline(x + 108, rowY + 2, 6, 6, 0xFF60748A);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        ReactionFlaskBlockEntity flask = menu.getBlockEntity();
        String title = (flask instanceof AutoclaveBlockEntity)
                ? "316L 高压反应釜 · 加压合成控制台"
                : ((flask instanceof com.yourmod.chemlab.block.entity.LabVesselBlockEntity vessel)
                ? (vessel.getVesselKind().getNameZh() + " · 实时分析与调试台")
                : "圆底反应烧瓶 · 实时分析与调试台");
        g.drawString(font, title, 10, 7, 0xFFE6F0FA, false);

        if (flask == null) return;

        String activeRxn = flask.getActiveReactionName();
        boolean reacting = activeRxn != null && !activeRxn.isBlank();
        boolean eqReached = !reacting && flask.isEquilibriumReached();
        boolean liveSearching = !reacting && !eqReached && flask.isLiveLookupInProgress();
        EnergeticHazardHelper.HazardReport hazard = EnergeticHazardHelper.analyze(flask.getMixture(), flask.isEffectivelySealed());
        String inertBadge = flask.getInertProtectionLabel();
        String photoBadge = flask.isPhotochemIrradiated() ? ("☀ " + flask.getPhotochemSourceLabel()) : "";
        boolean isAirBaseHazard = hazard.kind() == EnergeticHazardHelper.HazardKind.PYROPHORIC
                || hazard.kind() == EnergeticHazardHelper.HazardKind.WATER_REACTIVE;
        boolean showHazardAlert = hazard.isHazardous()
                && (!isAirBaseHazard || (!flask.isInertProtected() && !flask.isEffectivelySealed()));
        String hazardBadgeText = hazard.kind() == EnergeticHazardHelper.HazardKind.PYROPHORIC
                ? "⚠ 自燃强碱:缺惰气!"
                : (hazard.kind() == EnergeticHazardHelper.HazardKind.WATER_REACTIVE
                        ? "⚠ 空气敏感:需保护"
                        : ((hazard.isDryOrConcentrated() ? "⚠ 干态极危:" : "⚠ 易爆:") + hazard.kind().getLabelZh()));
        String topBadge = showHazardAlert
                ? hazardBadgeText
                : (reacting
                        ? "● 反应进行中"
                        : (eqReached ? "⇌ 化学平衡"
                                : (!photoBadge.isEmpty() ? photoBadge
                                        : (!inertBadge.isEmpty() ? ("★ " + inertBadge)
                                                : (liveSearching ? "⟳ 推演中" : "○ 平衡/待机")))));
        int badgeColor = showHazardAlert ? 0xFFFF5555
                : (reacting ? 0xFFEE82EE
                : (eqReached ? 0xFF5CE1E6
                : (!photoBadge.isEmpty() ? 0xFFB892FF
                : (!inertBadge.isEmpty() ? 0xFF4BE388 : (liveSearching ? 0xFFFFD166 : 0xFF8C9BB0)))));
        g.drawString(font, topBadge, imageWidth - font.width(topBadge) - 10, 7, badgeColor, false);

        // 左侧遥测文字
        Mixture mix = flask.getMixture();
        double tempC = mix.getTemperatureK() - 273.15;
        double targetC = flask.getHeaterTargetTempK() - 273.15;
        double atm = mix.getPressurePa() / Mixture.ATM_PRESSURE_PA;

        g.drawString(font, String.format("温度: %.1f°C", tempC), 15, 89,
                tempC > 60 ? 0xFFFFAE42 : 0xFF8AD8FF, false);
        g.drawString(font, String.format("热源: %.0f°C", targetC), 15, 100, 0xFFAAB8C9, false);
        double pPa = mix.getPressurePa();
        String pressStr;
        int pressColor;
        if (flask.isUnderVacuum()) {
            pressStr = String.format("真空: %.1fkPa", mix.getPressurePa() / 1000.0);
            pressColor = 0xFF5CE1E6;
        } else if (pPa >= 250_000.0) {
            pressStr = String.format("高压: %.2fMPa", pPa / 1_000_000.0);
            pressColor = (pPa > flask.getMaxSafePressurePa() * 0.85) ? 0xFFFF5555 : 0xFFFFD166;
        } else {
            pressStr = String.format("气压: %.2f atm", atm);
            pressColor = (atm > 2.2 && !flask.isHighPressureVessel()) ? 0xFFFF5555 : 0xFFC5D2E0;
        }
        g.drawString(font, pressStr, 15, 111, pressColor, false);

        CondenserType cond = flask.getCondenserType();
        if (flask.hasDroppingFunnel()) {
            g.drawString(font, String.format("滴液: %.2fmol", flask.getDropperMixture().getTotalMoles()), 15, 122, 0xFF7CDCF8, false);
        } else if (flask.hasDistillate()) {
            g.drawString(font, String.format("馏分: %.2fmol", flask.getDistillate().getTotalMoles()), 15, 122, 0xFF7CFF8B, false);
        } else if (flask.hasGasTubing()) {
            int cnt = flask.getGasTubingCount();
            int max = flask.getMaxGasCylinders();
            String gasTxt;
            if (flask.isGasSupplyActive()) {
                int activeCnt = flask.getActiveGasSmilesSet().size();
                if (cnt > 1 || activeCnt > 1) {
                    gasTxt = String.format("通气:%d/%d路(%d气)", cnt, max, activeCnt);
                } else {
                    gasTxt = "通气:" + trimText(GasChemistryHelper.getGasDisplayName(flask.getActiveGasSmiles()).split(" ")[0], 54);
                }
            } else {
                gasTxt = cnt > 1 ? String.format("导气:%d/%d路待阀", cnt, max) : "导气:待开阀";
            }
            g.drawString(font, gasTxt, 15, 122, flask.isGasSupplyActive() ? 0xFF52E58C : 0xFFFFC15E, false);
        } else if (cond.needsCoolingWater()) {
            String cw = flask.hasCoolingWater()
                    ? (flask.hasAttachedLiebig() ? "直冷水冷✓" : "水冷:已通")
                    : (flask.hasCoolingTubing() ? "水冷:待开泵" : "水冷:未接管!");
            int cwColor = flask.hasCoolingWater() ? 0xFF5CE1E6 : (flask.hasCoolingTubing() ? 0xFFFFC15E : 0xFFFF6B6B);
            g.drawString(font, cw, 15, 122, cwColor, false);
        } else {
            g.drawString(font, "冷凝:" + cond.getRoleBadge(), 15, 122,
                    cond.isPresent() ? 0xFF7CDCF8 : 0xFF7B8A9E, false);
        }

        ReactorPhaseModel.PhaseSnapshot snapInfo = flask.getPhaseSnapshot();
        g.drawString(font, String.format("总量:%.2f·%s", mix.getTotalMoles(), snapInfo.phaseSummaryBadgeZh()), 15, 133, 0xFFB8E994, false);

        StirBarShape barShape = flask.getStirBarShape();
        if (!barShape.isPresent()) {
            String tip = flask.isMagneticDriveActive() ? "磁子: 未放入!" : "磁子: 无";
            g.drawString(font, tip, 15, 144, flask.isMagneticDriveActive() ? 0xFFFFAE42 : 0xFF7B8A9E, false);
        } else if (flask.isEffectivelyStirring()) {
            String shortName = barShape.getNameZh().replace("搅拌子", "");
            g.drawString(font, shortName + " " + flask.getMagneticDriveRpm() + "R", 15, 144, 0xFF66D9FF, false);
        } else {
            String shortName = barShape.getNameZh().replace("搅拌子", "");
            g.drawString(font, shortName + "(静止)", 15, 144, 0xFFC8D6E5, false);
        }

        // 右侧反应状态栏
        String eqHint = flask.getEquilibriumHint();
        String rxnText = reacting
                ? ("正在反应: " + trimText(activeRxn, 120))
                : (eqReached
                        ? ("⇌ " + trimText(eqHint != null && !eqHint.isBlank() ? eqHint : "已达化学平衡", 156))
                        : (eqHint != null && !eqHint.isBlank()
                                ? ("⚠ " + trimText(eqHint, 156))
                                : (liveSearching ? "正在实时推演/检索未知反应..." : "当前无满足条件的反应")));
        int concurrent=flask.getProcessNames().size();
        String phase=flask.getVaporStatus();
        if (concurrent>1 || !phase.isBlank()) {
            String header=(reacting ? concurrent+"项反应" : "") + (reacting && !phase.isBlank() ? " · " : "") + phase;
            rxnText = trimText(header+(reacting ? "  "+activeRxn : ""), 154);
        }
        String phaseHint = flask.getPhaseKineticsHint();
        if (reacting && phaseHint != null && !phaseHint.isBlank() && concurrent <= 1 && phase.isBlank()) {
            rxnText = trimText(activeRxn + " · " + phaseHint, 154);
        }
        g.drawString(font, rxnText, 108, 34,
                reacting ? 0xFFE8A4FF : (eqReached ? 0xFF5CE1E6 : (eqHint != null && !eqHint.isBlank() ? 0xFFFFB74D : (liveSearching ? 0xFFFFD166 : 0xFF8C9BB0))), false);

        // 催化剂栏
        String catStr = mix.getCatalystsView().isEmpty()
                ? "催化剂: (无)"
                : "催化剂: " + trimText(String.join(", ", mix.getCatalystsView()), 124);
        g.drawString(font, catStr, 108, 56, 0xFF66D9FF, false);

        // 组分列表
        List<Map.Entry<String, Double>> entries = new ArrayList<>(mix.getMolesView().entrySet());
        if (entries.isEmpty()) {
            g.drawString(font, "(烧瓶为空，请手持试剂瓶右键倒入)", 110, 108, 0xFF6D7F96, false);
            return;
        }

        for (int row = 0; row < VISIBLE_ROWS; row++) {
            int idx = scrollOffset + row;
            if (idx >= entries.size()) break;
            Map.Entry<String, Double> entry = entries.get(idx);
            String smiles = entry.getKey();
            double mol = entry.getValue();

            Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(smiles);
            String namePart;
            int nameCol;
            if (RealisticSynthesisManager.isHidden(null, smiles)) {
                namePart = RealisticSynthesisManager.unknownShortLabel(smiles);
                nameCol = 0xFFFFD166;
            } else {
                namePart = infoOpt
                        .map(i -> i.nameZh() + " " + i.formula())
                        .orElse(smiles);
                nameCol = 0xFFEDF4FC;
            }
            String molPart = String.format("%.2fmol", mol);

            int rowY = 77 + row * 16;
            ReactorPhaseModel.SpeciesPhaseDistribution dist = snapInfo.species().get(smiles);
            if (dist != null) {
                g.drawString(font, dist.primaryPhase().getBadgeZh(), 117, rowY, dist.primaryPhase().getColorArgb(), false);
            }
            g.drawString(font, trimText(namePart, 86), 127, rowY, nameCol, false);
            g.drawString(font, molPart, 254 - font.width(molPart), rowY, 0xFFAEEB8F, false);
        }
    }

    private void renderSpeciesHoverTooltip(GuiGraphics g, int mouseX, int mouseY) {
        ReactionFlaskBlockEntity flask = menu.getBlockEntity();
        if (flask == null) return;
        if (mouseX>=leftPos+104 && mouseX<=leftPos+274 && mouseY>=topPos+27 && mouseY<=topPos+46) {
            List<Component> processes=new ArrayList<>();
            if (!flask.getVaporStatus().isBlank()) processes.add(Component.literal("物理过程 · "+flask.getVaporStatus()));
            if (!flask.getPhaseKineticsHint().isBlank()) processes.add(Component.literal("传质状态 · "+flask.getPhaseKineticsHint()).withStyle(net.minecraft.ChatFormatting.YELLOW));
            for (String name : flask.getProcessNames()) processes.add(Component.literal("• "+name));
            double eqK = flask.getSyncedEquilibriumK();
            if (eqK > 0.0 && Double.isFinite(eqK)) {
                processes.add(Component.literal("热力学平衡 · " + com.yourmod.chemlab.core.chemistry.ReactionEquilibrium
                        .formatEquilibriumSummaryZh(eqK, flask.getSyncedQuotientQ()))
                        .withStyle(net.minecraft.ChatFormatting.AQUA));
            }
            String eqHintTip = flask.getEquilibriumHint();
            if (eqHintTip != null && !eqHintTip.isBlank()) {
                processes.add(Component.literal((flask.isEquilibriumReached() ? "勒夏特列提示 · " : "条件提示 · ") + eqHintTip)
                        .withStyle(flask.isEquilibriumReached() ? net.minecraft.ChatFormatting.AQUA : net.minecraft.ChatFormatting.GOLD));
            }
            if (!processes.isEmpty()) {
                g.renderComponentTooltip(font,processes,mouseX,mouseY);
                return;
            }
        }


        int listLeft = leftPos + 104;
        int listRight = leftPos + 256;
        if (mouseX < listLeft || mouseX > listRight) return;

        List<Map.Entry<String, Double>> entries = new ArrayList<>(flask.getMixture().getMolesView().entrySet());
        for (int row = 0; row < VISIBLE_ROWS; row++) {
            int idx = scrollOffset + row;
            if (idx >= entries.size()) break;
            int rowTop = topPos + 74 + row * 16;
            int rowBottom = rowTop + 15;
            if (mouseY >= rowTop && mouseY <= rowBottom) {
                String smiles = entries.get(idx).getKey();
                double mol = entries.get(idx).getValue();
                if (RealisticSynthesisManager.isHidden(null, smiles)) {
                    List<Component> lockedTips = RealisticSynthesisManager.buildLockedTooltipLines(null, smiles, mol);
                    g.renderTooltip(font, lockedTips, Optional.of(MoleculeTooltipComponent.single(smiles, mol)), mouseX, mouseY);
                    return;
                }
                List<Component> tips = new ArrayList<>();
                Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(smiles);
                if (infoOpt.isPresent()) {
                    CompoundInfo info = infoOpt.get();
                    tips.add(Component.literal(info.nameZh() + " (" + info.formula() + ")"));
                    tips.add(Component.literal(String.format("SMILES: %s", smiles)));
                    tips.add(Component.literal(String.format("物质的量: %.4f mol | 摩尔质量: %.2f g/mol", mol, info.molarMass())));
                    ReactorPhaseModel.SpeciesPhaseDistribution dist = flask.getPhaseSnapshot().species().get(smiles);
                    if (dist != null) {
                        tips.add(Component.literal("四相分布: " + dist.formatDistributionZh())
                                .withStyle(net.minecraft.ChatFormatting.AQUA));
                    } else {
                        SolubilityHelper.MixturePhaseSummary phaseSum = SolubilityHelper.analyze(
                                flask.getMixture(), flask.getSpeciesDissolutionView());
                        for (SolubilityHelper.SpeciesPhase sp : phaseSum.species()) {
                            if (smiles.equals(sp.smiles()) && sp.state() != SolubilityHelper.PhaseState.LIQUID_OR_GAS) {
                                tips.add(Component.literal("相态: " + sp.state().getLabelZh())
                                        .withStyle(sp.state() == SolubilityHelper.PhaseState.DISSOLVED
                                                ? net.minecraft.ChatFormatting.AQUA
                                                : (sp.state() == SolubilityHelper.PhaseState.DISSOLVING
                                                        ? net.minecraft.ChatFormatting.YELLOW
                                                        : net.minecraft.ChatFormatting.GRAY)));
                                break;
                            }
                        }
                    }
                    if (info.isIonicSalt()) tips.add(Component.literal("离子盐 · 不作为挥发性组分"));
                    else if (UnstableSpeciesHelper.isNonIsolable(smiles)) tips.add(Component.literal("瞬态/不稳定物种 · 不可蒸馏或装瓶分离").withStyle(net.minecraft.ChatFormatting.GOLD));
                    else tips.add(Component.literal(String.format("沸点: %.1f°C | 熔点: %.1f°C | logP: %.2f",
                            info.boilingPointK() - 273.15, info.meltingPointK() - 273.15, info.logP())));
                } else {
                    tips.add(Component.literal("SMILES: " + smiles));
                    tips.add(Component.literal(String.format("物质的量: %.4f mol", mol)));
                }
                String unstableWarn = UnstableSpeciesHelper.tooltipWarningZh(smiles);
                if (unstableWarn != null) {
                    tips.add(Component.literal(unstableWarn).withStyle(net.minecraft.ChatFormatting.YELLOW));
                }
                g.renderTooltip(font, tips, Optional.of(MoleculeTooltipComponent.single(smiles, mol)), mouseX, mouseY);
                return;
            }
        }
    }

    private String trimText(String text, int maxWidth) {
        if (font.width(text) <= maxWidth) return text;
        String ellipsis = "...";
        int end = text.length();
        while (end > 1 && font.width(text.substring(0, end) + ellipsis) > maxWidth) {
            end--;
        }
        return text.substring(0, end) + ellipsis;
    }
}
