package com.yourmod.chemlab.client.screen;

import com.yourmod.chemlab.block.LabStandBlock;
import com.yourmod.chemlab.block.entity.DryIceAcetoneBathBlockEntity;
import com.yourmod.chemlab.block.entity.HeatingMantleBlockEntity;
import com.yourmod.chemlab.block.entity.IceBathBlockEntity;
import com.yourmod.chemlab.block.entity.LabHeaterBlockEntity;
import com.yourmod.chemlab.block.entity.ThreeNeckFlaskBlockEntity;
import com.yourmod.chemlab.block.entity.ThreeNeckFlaskBlockEntity.SideAttachment;
import com.yourmod.chemlab.core.model.ILabHeatSource;
import net.minecraft.world.level.block.entity.BlockEntity;
import com.yourmod.chemlab.core.chemistry.EnergeticHazardHelper;
import com.yourmod.chemlab.core.chemistry.ReactorPhaseModel;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.chemistry.SolubilityHelper;
import com.yourmod.chemlab.core.chemistry.UnstableSpeciesHelper;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.ChemPhysics;
import com.yourmod.chemlab.core.model.CondenserType;
import com.yourmod.chemlab.core.model.GasChemistryHelper;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.model.StirBarShape;
import com.yourmod.chemlab.item.tooltip.MoleculeTooltipComponent;
import com.yourmod.chemlab.menu.ThreeNeckFlaskMenu;
import com.yourmod.chemlab.network.ModNetwork;
import com.yourmod.chemlab.network.ReactionFlaskControlPacket;
import com.yourmod.chemlab.network.ThreeNeckFlaskControlPacket;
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
 * 三颈圆底烧瓶多口控制台与调试界面
 */
public class ThreeNeckFlaskScreen extends AbstractContainerScreen<ThreeNeckFlaskMenu> {
    private static final int VISIBLE_ROWS = 5;

    private Button dripBtn;
    private Button rmLeftBtn;
    private Button rmCenterBtn;
    private Button rmRightBtn;
    private Button collectDistBtn;
    private Button mantleBtn;
    private Button extractBarBtn;
    private Button sealedBtn;
    private Button scrollUpBtn;
    private Button scrollDownBtn;
    private int scrollOffset = 0;

    public ThreeNeckFlaskScreen(ThreeNeckFlaskMenu menu, Inventory playerInv, Component title) {
        super(menu, playerInv, title);
        this.imageWidth = 304;
        this.imageHeight = 232;
    }

    @Override
    protected void init() {
        super.init();
        int x = this.leftPos;
        int y = this.topPos;

        scrollUpBtn = addRenderableWidget(Button.builder(Component.literal("▲"), btn -> {
            if (scrollOffset > 0) scrollOffset--;
        }).bounds(x + 276, y + 89, 16, 14).build());

        scrollDownBtn = addRenderableWidget(Button.builder(Component.literal("▼"), btn -> {
            ThreeNeckFlaskBlockEntity flask = menu.getBlockEntity();
            if (flask != null) {
                int maxOffset = Math.max(0, flask.getMixture().getMolesView().size() - VISIBLE_ROWS);
                if (scrollOffset < maxOffset) scrollOffset++;
            }
        }).bounds(x + 276, y + 153, 16, 14).build());

        // 第一排：三口磨口与滴液漏斗控制 (宽 284: 64+2+42+2+42+2+42+2+44+2+40 = 284)
        dripBtn = addRenderableWidget(Button.builder(Component.literal("滴速:停止"), btn ->
                sendThreeNeck(ThreeNeckFlaskControlPacket.Action.CYCLE_DRIP_RATE)
        ).bounds(x + 10, y + 175, 64, 19).build());

        rmLeftBtn = addRenderableWidget(Button.builder(Component.literal("拆左口"), btn ->
                sendThreeNeck(ThreeNeckFlaskControlPacket.Action.REMOVE_LEFT_ATTACHMENT)
        ).bounds(x + 76, y + 175, 42, 19).build());

        rmCenterBtn = addRenderableWidget(Button.builder(Component.literal("拆中口"), btn ->
                sendFlask(ReactionFlaskControlPacket.Action.REMOVE_CONDENSER, 0)
        ).bounds(x + 120, y + 175, 42, 19).build());

        rmRightBtn = addRenderableWidget(Button.builder(Component.literal("拆右口"), btn ->
                sendThreeNeck(ThreeNeckFlaskControlPacket.Action.REMOVE_RIGHT_ATTACHMENT)
        ).bounds(x + 164, y + 175, 42, 19).build());

        collectDistBtn = addRenderableWidget(Button.builder(Component.literal("收馏分"), btn ->
                sendFlask(ReactionFlaskControlPacket.Action.COLLECT_DISTILLATE, 0)
        ).bounds(x + 208, y + 175, 44, 19).build());

        mantleBtn = addRenderableWidget(Button.builder(Component.literal("电热套"), btn ->
                sendFlask(ReactionFlaskControlPacket.Action.OPEN_BELOW_MANTLE, 0)
        ).bounds(x + 254, y + 175, 40, 19).build());

        // 第二排：搅拌子、检索诊断与快捷调试 (宽 284: 38+2+42+2+30+2+38+2+38+2+42+2+44 = 284)
        extractBarBtn = addRenderableWidget(Button.builder(Component.literal("取磁子"), btn ->
                sendFlask(ReactionFlaskControlPacket.Action.EXTRACT_STIR_BAR, 0)
        ).bounds(x + 10, y + 199, 38, 19).build());

        sealedBtn = addRenderableWidget(Button.builder(Component.literal("密闭:关"), btn ->
                sendFlask(ReactionFlaskControlPacket.Action.TOGGLE_SEALED, 0)
        ).bounds(x + 50, y + 199, 42, 19).build());

        addRenderableWidget(Button.builder(Component.literal("检索"), btn ->
                sendFlask(ReactionFlaskControlPacket.Action.FORCE_REFRESH_REACTION, 0)
        ).bounds(x + 94, y + 199, 30, 19).build());

        addRenderableWidget(Button.builder(Component.literal("温-20"), btn ->
                sendFlask(ReactionFlaskControlPacket.Action.ADJUST_DEBUG_TEMP_C, -20.0)
        ).bounds(x + 126, y + 199, 38, 19).build());

        addRenderableWidget(Button.builder(Component.literal("温+20"), btn ->
                sendFlask(ReactionFlaskControlPacket.Action.ADJUST_DEBUG_TEMP_C, 20.0)
        ).bounds(x + 166, y + 199, 38, 19).build());

        addRenderableWidget(Button.builder(Component.literal("清催化"), btn ->
                sendFlask(ReactionFlaskControlPacket.Action.CLEAR_CATALYSTS, 0)
        ).bounds(x + 206, y + 199, 42, 19).build());

        addRenderableWidget(Button.builder(Component.literal("清空"), btn ->
                sendFlask(ReactionFlaskControlPacket.Action.CLEAR_FLASK, 0)
        ).bounds(x + 250, y + 199, 44, 19).build());

        refreshButtonStates();
    }

    private void sendFlask(ReactionFlaskControlPacket.Action action, double value) {
        ModNetwork.sendToServer(new ReactionFlaskControlPacket(menu.getBlockPos(), action, value));
    }

    private void sendThreeNeck(ThreeNeckFlaskControlPacket.Action action) {
        ModNetwork.sendToServer(new ThreeNeckFlaskControlPacket(menu.getBlockPos(), action));
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        refreshButtonStates();
    }

    private void refreshButtonStates() {
        ThreeNeckFlaskBlockEntity flask = menu.getBlockEntity();
        if (flask != null) {
            boolean hasDrop = flask.hasDroppingFunnel();
            dripBtn.active = hasDrop;
            int lv = flask.getDripRateLevel();
            dripBtn.setMessage(Component.literal(hasDrop
                    ? ("滴:" + ThreeNeckFlaskBlockEntity.DRIP_RATE_LABELS[lv].split(" ")[0])
                    : "无滴液漏斗"));
            rmLeftBtn.active = flask.getLeftAttachment().isPresent();
            rmCenterBtn.active = flask.hasCondenser();
            rmRightBtn.active = flask.getRightAttachment().isPresent();
            collectDistBtn.active = flask.hasDistillate();
            extractBarBtn.active = flask.hasStirBar();
            sealedBtn.setMessage(Component.literal(flask.isEffectivelySealed() ? "密闭:开" : "密闭:关"));

            int maxOffset = Math.max(0, flask.getMixture().getMolesView().size() - VISIBLE_ROWS);
            if (scrollOffset > maxOffset) scrollOffset = maxOffset;
            scrollUpBtn.active = scrollOffset > 0;
            scrollDownBtn.active = scrollOffset < maxOffset;
        }
        Level level = Minecraft.getInstance().level;
        BlockEntity belowThermal = null;
        if (level != null) {
            var belowPos = menu.getBlockPos().below();
            BlockEntity be = level.getBlockEntity(belowPos);
            if (be instanceof ILabHeatSource) belowThermal = be;
            else if (level.getBlockState(belowPos).getBlock() instanceof LabStandBlock) {
                BlockEntity under = level.getBlockEntity(belowPos.below());
                if (under instanceof ILabHeatSource) belowThermal = under;
            }
        }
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

        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF3E5066);
        g.fill(x, y, x + w, y + h, 0xFF161C24);
        g.fill(x, y, x + w, y + 22, 0xFF232D3B);
        g.fill(x, y + 22, x + w, y + 23, 0xFF3A4B63);

        // 左侧三颈遥测区
        g.fill(x + 10, y + 26, x + 104, y + 170, 0xFF0E141C);
        g.renderOutline(x + 10, y + 26, 94, 144, 0xFF2E3F54);

        // 右侧反应栏
        g.fill(x + 109, y + 26, x + w - 10, y + 45, 0xFF101824);
        g.renderOutline(x + 109, y + 26, w - 119, 19, 0xFF33475E);

        // 右侧三口接口状态条
        g.fill(x + 109, y + 48, x + w - 10, y + 66, 0xFF101824);
        g.renderOutline(x + 109, y + 48, w - 119, 18, 0xFF2B3E54);

        // 右侧催化剂栏
        g.fill(x + 109, y + 69, x + w - 10, y + 84, 0xFF101824);
        g.renderOutline(x + 109, y + 69, w - 119, 15, 0xFF2A3B50);

        // 右侧组分列表
        g.fill(x + 109, y + 87, x + w - 10, y + 170, 0xFF0E141C);
        g.renderOutline(x + 109, y + 87, w - 119, 83, 0xFF2E3F54);

        ThreeNeckFlaskBlockEntity flask = menu.getBlockEntity();
        if (flask == null) return;

        // 绘制左侧三颈烧瓶微型示意图
        int bx = x + 34, by = y + 58, bw = 46, bh = 32;
        // 中颈 + 左右侧颈
        g.fill(x + 51, y + 46, x + 63, y + 59, 0xFF1B2736);
        g.renderOutline(x + 51, y + 46, 12, 13, 0xFF7FA8C9);
        g.fill(x + 36, y + 48, x + 45, y + 59, 0xFF1B2736);
        g.renderOutline(x + 36, y + 48, 9, 11, 0xFF7FA8C9);
        g.fill(x + 69, y + 48, x + 78, y + 59, 0xFF1B2736);
        g.renderOutline(x + 69, y + 48, 9, 11, 0xFF7FA8C9);

        // 左口：恒压滴液漏斗或玻璃塞
        if (flask.hasDroppingFunnel()) {
            g.fill(x + 33, y + 30, x + 47, y + 48, 0x557CDCF8);
            g.renderOutline(x + 33, y + 30, 14, 18, 0xFF8BE2FA);
            double dMol = flask.getDropperMixture().getTotalMoles();
            if (dMol > Mixture.EPSILON_MOLES) {
                int dh = (int) Math.round(13 * Math.max(0.2, Math.min(0.9, dMol / 2.0)));
                g.fill(x + 35, y + 46 - dh, x + 45, y + 46, 0xCC000000 | (flask.getCachedDropperColor() & 0xFFFFFF));
            }
        } else if (flask.getLeftAttachment() == SideAttachment.STOPPER) {
            g.fill(x + 37, y + 43, x + 44, y + 49, 0xFFD9EEFF);
        }

        // 右口：玻璃塞或真空管示意
        if (flask.getRightAttachment() == SideAttachment.STOPPER) {
            g.fill(x + 70, y + 43, x + 77, y + 49, 0xFFD9EEFF);
        } else if (flask.isUnderVacuum()) {
            g.fill(x + 74, y + 44, x + 90, y + 47, 0xFF66D9FF);
        }

        // 中口：冷凝管 / 蒸馏头 / 玻璃塞
        CondenserType ct = flask.getCondenserType();
        if (ct == CondenserType.STOPPER) {
            g.fill(x + 52, y + 41, x + 62, y + 47, 0xFFD9EEFF);
        } else if (ct.isPresent()) {
            g.fill(x + 50, y + 31, x + 64, y + 46, 0x664BB8DF);
            g.renderOutline(x + 50, y + 31, 14, 15, 0xFF7DD8F8);
        }

        // 主球体四相真实剖面渲染：固相堆积 + 单/双液相分层（含分液界面线） + 顶空气相雾化
        g.fill(bx, by, bx + bw, by + bh, 0xFF16202C);
        g.renderOutline(bx, by, bw, bh, 0xFF8DB8DB);
        ReactorPhaseModel.PhaseSnapshot snap = flask.getPhaseSnapshot();
        int il = bx + 2, ir = bx + bw - 2, ib = by + bh - 2, ih = bh - 4;
        int curTop = ib;
        if (snap.hasSolid()) {
            double sFrac = Math.max(0.10, Math.min(0.45, snap.solidMoles() / 3.0));
            int sH = Math.max(3, (int) Math.round(ih * sFrac));
            g.fill(il, ib - sH, ir, ib, 0xF0000000 | (snap.solidColorRgb() & 0x00FFFFFF));
            for (int px = il + 3; px < ir - 2; px += 6) {
                g.fill(px, ib - Math.max(2, sH - 2), px + 2, ib - Math.max(1, sH - 3), 0x80FFFFFF);
            }
            curTop = ib - sH;
        }
        if (snap.hasLiquid() && curTop > by + 4) {
            int availH = curTop - (by + 3);
            double lFrac = Math.max(0.14, Math.min(0.90, snap.liquidMoles() / 3.5));
            int totalLiqH = Math.max(4, Math.min(availH, (int) Math.round(ih * lFrac)));
            if (snap.twoLiquidPhases()) {
                double lowMol = snap.lowerLiquidMoles(), upMol = snap.upperLiquidMoles();
                int lowH = Math.max(2, Math.min(totalLiqH - 2, (int) Math.round(totalLiqH * (lowMol / Math.max(1e-6, lowMol + upMol)))));
                int upH = Math.max(2, totalLiqH - lowH);
                g.fill(il, curTop - lowH, ir, curTop, 0xD0000000 | (snap.lowerLiquidColorRgb() & 0x00FFFFFF));
                g.fill(il, curTop - lowH - 1, ir, curTop - lowH, 0xAAEAF6FF);
                g.fill(il, curTop - lowH - upH, ir, curTop - lowH - 1, 0xC4000000 | (snap.upperLiquidColorRgb() & 0x00FFFFFF));
                curTop = curTop - lowH - upH;
            } else {
                int lRgb = (snap.aqueousMoles() >= snap.organicMoles() ? snap.aqueousColorRgb() : snap.organicColorRgb()) & 0x00FFFFFF;
                g.fill(il, curTop - totalLiqH, ir, curTop, 0xCC000000 | lRgb);
                curTop -= totalLiqH;
            }
        }
        if (snap.hasGas() && curTop > by + 2) {
            int gRgb = snap.gasColorRgb() & 0x00FFFFFF;
            boolean coloredGas = gRgb != 0xDDEEFF && gRgb != 0xFFFFFF;
            g.fill(il, by + 2, ir, curTop, (coloredGas ? 0x55000000 : 0x24000000) | gRgb);
            long t = System.currentTimeMillis() / 320L;
            for (int i = 0; i < 4; i++) {
                int gx = il + 4 + ((i * 11 + (int) t) % Math.max(1, (ir - il - 8)));
                int gy = by + 4 + ((i * 7 + (int) (t / 2)) % Math.max(1, (curTop - by - 6)));
                g.fill(gx, gy, gx + 1, gy + 1, 0x99FFFFFF);
            }
        }

        // 组分颜色块
        List<Map.Entry<String, Double>> entries = new ArrayList<>(flask.getMixture().getMolesView().entrySet());
        for (int row = 0; row < VISIBLE_ROWS; row++) {
            int idx = scrollOffset + row;
            if (idx >= entries.size()) break;
            int color = ChemDatabase.getInstance().getCompound(entries.get(idx).getKey())
                    .map(CompoundInfo::colorRgb).orElse(0xDDEEFF);
            int rowY = y + 92 + row * 15;
            g.fill(x + 114, rowY + 1, x + 120, rowY + 7, 0xFF000000 | (color & 0xFFFFFF));
            g.renderOutline(x + 114, rowY + 1, 6, 6, 0xFF60748A);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        ThreeNeckFlaskBlockEntity flask = menu.getBlockEntity();
        g.drawString(font, "三颈圆底烧瓶 · 多口合成控制台", 10, 7, 0xFFE6F0FA, false);
        if (flask == null) return;

        String activeRxn = flask.getActiveReactionName();
        boolean reacting = activeRxn != null && !activeRxn.isBlank();
        boolean liveSearching = !reacting && flask.isLiveLookupInProgress();
        EnergeticHazardHelper.HazardReport hazard = EnergeticHazardHelper.analyze(flask.getMixture(), flask.isEffectivelySealed());
        String inertBadge = flask.getInertProtectionLabel();
        String photoBadge = flask.isPhotochemIrradiated() ? ("☀ " + flask.getPhotochemSourceLabel()) : "";
        boolean isAirBaseHazard = hazard.kind() == EnergeticHazardHelper.HazardKind.PYROPHORIC
                || hazard.kind() == EnergeticHazardHelper.HazardKind.WATER_REACTIVE;
        boolean showHazardAlert = hazard.isHazardous()
                && (!isAirBaseHazard || (!flask.isInertProtected() && !flask.isEffectivelySealed()));
        String badge = showHazardAlert
                ? (hazard.kind() == EnergeticHazardHelper.HazardKind.PYROPHORIC
                        ? "⚠ 自燃强碱:缺惰气!"
                        : ((hazard.isDryOrConcentrated() ? "⚠ 干态极危:" : "⚠ 易爆:") + hazard.kind().getLabelZh()))
                : (!photoBadge.isEmpty()
                        ? photoBadge
                        : (!inertBadge.isEmpty()
                                ? ("★ " + inertBadge)
                                : (flask.isUnderVacuum()
                                        ? String.format("● 减压 %.1fkPa", flask.getMixture().getPressurePa() / 1000.0)
                                        : (reacting ? "● 反应中" : (liveSearching ? "⟳ 推演中" : "○ 待机")))));
        int badgeCol = showHazardAlert ? 0xFFFF5555
                : (!photoBadge.isEmpty() ? 0xFFB892FF
                : (!inertBadge.isEmpty() ? 0xFF4BE388
                : (flask.isUnderVacuum() ? 0xFF5CE1E6 : (reacting ? 0xFFEE82EE : (liveSearching ? 0xFFFFD166 : 0xFF8C9BB0)))));
        g.drawString(font, badge, imageWidth - font.width(badge) - 10, 7, badgeCol, false);

        Mixture mix = flask.getMixture();
        double tempC = mix.getTemperatureK() - 273.15;
        double bpC = mix.isEmpty() ? 100.0 : (flask.computeLowestBoilingPointK() - 273.15);

        g.drawString(font, String.format("温度: %.1f°C", tempC), 15, 95,
                tempC > 60 ? 0xFFFFAE42 : 0xFF8AD8FF, false);
        g.drawString(font, String.format("气压: %.1fkPa", flask.getMixture().getPressurePa() / 1000.0), 15, 106,
                flask.isUnderVacuum() ? 0xFF5CE1E6 : 0xFFC5D2E0, false);
        String bpText = mix.isEmpty() || bpC > 1200 ? "泡点: --"
                : (RealisticSynthesisManager.hasHiddenSpecies(null, mix) ? "泡点: 未知" : String.format("泡点约 %.0f°C", bpC));
        g.drawString(font, bpText, 15, 117, 0xFFAAB8C9, false);

        if (flask.hasDistillate()) {
            g.drawString(font, String.format("馏分: %.2fmol", flask.getDistillate().getTotalMoles()), 15, 128, 0xFF7CFF8B, false);
        } else if (flask.hasDroppingFunnel()) {
            g.drawString(font, String.format("滴液: %.2fmol", flask.getDropperMixture().getTotalMoles()), 15, 128, 0xFF7CDCF8, false);
        } else {
            g.drawString(font, String.format("总量:%.2f·%s", mix.getTotalMoles(), flask.getPhaseSnapshot().phaseSummaryBadgeZh()), 15, 128, 0xFFB8E994, false);
        }

        StirBarShape bar = flask.getStirBarShape();
        String barTxt = !bar.isPresent() ? "磁子: 无" : bar.getNameZh().replace("搅拌子", "")
                + (flask.isEffectivelyStirring() ? (" " + flask.getMagneticDriveRpm()) : "(静)");
        g.drawString(font, trimText(barTxt, 84), 15, 140,
                flask.isEffectivelyStirring() ? 0xFF66D9FF : 0xFF8C9BB0, false);

        g.drawString(font, "潜行+试剂瓶=加滴液", 14, 155, 0xFF5E7187, false);

        // 右侧信息栏
        boolean eqReached = !reacting && flask.isEquilibriumReached();
        String eqHint = flask.getEquilibriumHint();
        String rxnLine = reacting
                ? ("反应: " + trimText(activeRxn, 152))
                : (eqReached
                        ? ("⇌ " + trimText(eqHint != null && !eqHint.isBlank() ? eqHint : "已达化学平衡", 168))
                        : (eqHint != null && !eqHint.isBlank()
                                ? ("⚠ " + trimText(eqHint, 168))
                                : (liveSearching ? "正在实时推演/检索未知反应..." : "当前无满足条件的反应")));
        int concurrent=flask.getProcessNames().size();
        String phase=flask.getVaporStatus();
        if (concurrent>1 || !phase.isBlank()) {
            String header=(reacting ? concurrent+"项反应" : "") + (reacting && !phase.isBlank() ? " · " : "") + phase;
            rxnLine = trimText(header+(reacting ? "  "+activeRxn : ""), 154);
        }
        g.drawString(font, rxnLine,
                114, 32, reacting ? 0xFFE8A4FF : (eqReached ? 0xFF5CE1E6 : (eqHint != null && !eqHint.isBlank() ? 0xFFFFB74D : (liveSearching ? 0xFFFFD166 : 0xFF8C9BB0))), false);

        String cwBadge = flask.getCondenserType().needsCoolingWater()
                ? (flask.hasCoolingWater() ? "水冷✓" : "缺水冷!")
                : "";
        String rightLabel = flask.getRightAttachment().isPresent()
                ? flask.getRightAttachment().getNameZh()
                : (flask.hasGasTubing()
                        ? (flask.isGasSupplyActive()
                                ? ("通" + RealisticSynthesisManager.displayGasName(null, flask.getActiveGasSmiles(),
                                        GasChemistryHelper.getGasDisplayName(flask.getActiveGasSmiles()).split(" ")[0]))
                                : "导气管")
                        : (flask.hasVacuumTubing() ? "真空管" : "敞口"));
        String midLabel = flask.getCondenserType().getRoleBadge()
                + (flask.hasAttachedLiebig() ? "+直冷"
                : (flask.hasSecondaryCondenser() ? ("+" + flask.getSecondaryCondenser().getRoleBadge()) : ""));
        String ports = String.format("左:%s | 中:%s%s | 右:%s",
                flask.getLeftAttachment().getNameZh().replace("恒压滴液漏斗", "滴液"),
                midLabel,
                cwBadge.isEmpty() ? "" : ("(" + cwBadge + ")"),
                rightLabel);
        g.drawString(font, trimText(ports, 178), 114, 53,
                cwBadge.contains("缺") ? 0xFFFF7A7A : 0xFFFFD670, false);

        String cats = mix.getCatalystsView().isEmpty() ? "催化剂: (无)"
                : "催化剂: " + trimText(String.join(", ", mix.getCatalystsView()), 145);
        g.drawString(font, cats, 114, 73, 0xFF66D9FF, false);

        List<Map.Entry<String, Double>> entries = new ArrayList<>(mix.getMolesView().entrySet());
        if (entries.isEmpty()) {
            g.drawString(font, "(主烧瓶为空，请倒入或滴加试剂)", 116, 120, 0xFF6D7F96, false);
            return;
        }
        for (int row = 0; row < VISIBLE_ROWS; row++) {
            int idx = scrollOffset + row;
            if (idx >= entries.size()) break;
            Map.Entry<String, Double> e = entries.get(idx);
            Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(e.getKey());
            String namePart;
            int nameCol;
            if (RealisticSynthesisManager.isHidden(null, e.getKey())) {
                namePart = RealisticSynthesisManager.unknownShortLabel(e.getKey());
                nameCol = 0xFFFFD166;
            } else {
                namePart = infoOpt.map(i -> i.nameZh() + " " + i.formula()).orElse(e.getKey());
                nameCol = 0xFFEDF4FC;
            }
            String molPart = String.format("%.2fmol", e.getValue());
            int rowY = 92 + row * 15;
            ReactorPhaseModel.SpeciesPhaseDistribution dist = flask.getPhaseSnapshot().species().get(e.getKey());
            if (dist != null) {
                g.drawString(font, dist.primaryPhase().getBadgeZh(), 123, rowY, dist.primaryPhase().getColorArgb(), false);
            }
            g.drawString(font, trimText(namePart, 96), 133, rowY, nameCol, false);
            g.drawString(font, molPart, 272 - font.width(molPart), rowY, 0xFFAEEB8F, false);
        }
    }

    private void renderSpeciesHoverTooltip(GuiGraphics g, int mouseX, int mouseY) {
        ThreeNeckFlaskBlockEntity flask = menu.getBlockEntity();
        if (flask == null) return;
        if (mouseX>=leftPos+110 && mouseX<=leftPos+274 && mouseY>=topPos+27 && mouseY<=topPos+46) {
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


        // 悬停左侧恒压滴液漏斗图例时，展示滴液漏斗中的分子结构预览
        if (flask.hasDroppingFunnel() && !flask.getDropperMixture().isEmpty()
                && mouseX >= leftPos + 33 && mouseX <= leftPos + 47
                && mouseY >= topPos + 30 && mouseY <= topPos + 48) {
            List<Component> tips = new ArrayList<>();
            tips.add(Component.literal("恒压滴液漏斗内液"));
            for (Map.Entry<String, Double> e : flask.getDropperMixture().getMolesView().entrySet()) {
                String line;
                if (RealisticSynthesisManager.isHidden(null, e.getKey())) {
                    line = String.format("• %s: %.3f mol", RealisticSynthesisManager.unknownLabel(e.getKey()), e.getValue());
                } else {
                    line = ChemDatabase.getInstance().getCompound(e.getKey())
                            .map(c -> String.format("• %s (%s): %.3f mol", c.nameZh(), c.formula(), e.getValue()))
                            .orElseGet(() -> String.format("• %s: %.3f mol", e.getKey(), e.getValue()));
                }
                tips.add(Component.literal(line));
            }
            g.renderTooltip(font, tips, Optional.of(MoleculeTooltipComponent.fromMixture(flask.getDropperMixture(), 3)), mouseX, mouseY);
            return;
        }

        int left = leftPos + 110, right = leftPos + 274;
        if (mouseX < left || mouseX > right) return;
        List<Map.Entry<String, Double>> entries = new ArrayList<>(flask.getMixture().getMolesView().entrySet());
        for (int row = 0; row < VISIBLE_ROWS; row++) {
            int idx = scrollOffset + row;
            if (idx >= entries.size()) break;
            int top = topPos + 90 + row * 15;
            if (mouseY >= top && mouseY <= top + 14) {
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
                    double effBpC = ChemPhysics.effectiveBoilingPointK(info.boilingPointK(), flask.getMixture().getPressurePa()) - 273.15;
                    tips.add(Component.literal(info.nameZh() + " (" + info.formula() + ")"));
                    tips.add(Component.literal("SMILES: " + smiles));
                    tips.add(Component.literal(String.format("物质的量: %.4f mol | logP: %.2f", mol, info.logP())));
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
                    else tips.add(Component.literal(String.format("常压沸点: %.1f°C | 当前压强沸点: %.1f°C",
                            info.boilingPointK() - 273.15, effBpC)));
                } else {
                    tips.add(Component.literal("SMILES: " + smiles));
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
        int end = text.length();
        while (end > 1 && font.width(text.substring(0, end) + "...") > maxWidth) end--;
        return text.substring(0, end) + "...";
    }
}

