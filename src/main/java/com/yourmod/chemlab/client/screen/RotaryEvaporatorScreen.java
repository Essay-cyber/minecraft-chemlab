package com.yourmod.chemlab.client.screen;

import com.yourmod.chemlab.block.entity.RotaryEvaporatorBlockEntity;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.ChemPhysics;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.tooltip.MoleculeTooltipComponent;
import com.yourmod.chemlab.menu.RotaryEvaporatorMenu;
import com.yourmod.chemlab.network.ModNetwork;
import com.yourmod.chemlab.network.RotaryEvaporatorControlPacket;
import com.yourmod.chemlab.network.RotaryEvaporatorControlPacket.Action;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 旋转蒸发仪恒温水浴、转速与双管路浓缩控制台
 */
public class RotaryEvaporatorScreen extends AbstractContainerScreen<RotaryEvaporatorMenu> {
    private Button powerBtn;
    private Button rpmBtn;
    private Button concBtn;
    private Button solvBtn;

    public RotaryEvaporatorScreen(RotaryEvaporatorMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        this.imageWidth = 300;
        this.imageHeight = 232;
    }

    @Override
    protected void init() {
        super.init();
        int x = leftPos, y = topPos;

        // 第一排：电源、水浴控温与转速 (总宽 280: 66+4+46+4+46+4+58+4+48 = 280)
        powerBtn = addRenderableWidget(Button.builder(Component.literal("旋蒸: 停机"), btn ->
                send(Action.TOGGLE_POWER, 0)
        ).bounds(x + 10, y + 174, 66, 19).build());

        addRenderableWidget(Button.builder(Component.literal("水浴-10°"), btn ->
                send(Action.ADJUST_BATH_TEMP, -10.0)
        ).bounds(x + 80, y + 174, 46, 19).build());

        addRenderableWidget(Button.builder(Component.literal("水浴+10°"), btn ->
                send(Action.ADJUST_BATH_TEMP, 10.0)
        ).bounds(x + 130, y + 174, 46, 19).build());

        rpmBtn = addRenderableWidget(Button.builder(Component.literal("转速:80R"), btn ->
                send(Action.CYCLE_RPM, 0)
        ).bounds(x + 180, y + 174, 58, 19).build());

        addRenderableWidget(Button.builder(Component.literal("清空"), btn ->
                send(Action.CLEAR_ALL, 0)
        ).bounds(x + 242, y + 174, 48, 19).build());

        // 第二排：取浓缩产物与收回收溶剂
        concBtn = addRenderableWidget(Button.builder(Component.literal("取出蒸发瓶浓缩产物"), btn ->
                send(Action.COLLECT_CONCENTRATE, 0)
        ).bounds(x + 10, y + 198, 138, 19).build());

        solvBtn = addRenderableWidget(Button.builder(Component.literal("收集接收瓶回收溶剂"), btn ->
                send(Action.COLLECT_SOLVENT, 0)
        ).bounds(x + 152, y + 198, 138, 19).build());

        refreshButtons();
    }

    private void send(Action action, double value) {
        ModNetwork.sendToServer(new RotaryEvaporatorControlPacket(menu.getBlockPos(), action, value));
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        refreshButtons();
    }

    private void refreshButtons() {
        RotaryEvaporatorBlockEntity be = menu.getBlockEntity();
        if (be != null) {
            powerBtn.setMessage(Component.literal(be.isPowerOn() ? "旋蒸: 运行" : "旋蒸: 停机"));
            rpmBtn.setMessage(Component.literal("转速:" + be.getRotationRpm() + "R"));
            concBtn.active = be.hasEvapContent();
            solvBtn.active = be.hasReceivingContent();
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        super.render(g, mouseX, mouseY, partialTick);
        renderSpeciesHover(g, mouseX, mouseY);
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        int x = leftPos, y = topPos, w = imageWidth, h = imageHeight;
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF3E5066);
        g.fill(x, y, x + w, y + h, 0xFF161C24);
        g.fill(x, y, x + w, y + 22, 0xFF232D3B);
        g.fill(x, y + 22, x + w, y + 23, 0xFF3A4B63);

        // 左侧旋蒸遥测示意区
        g.fill(x + 10, y + 28, x + 108, y + 168, 0xFF0E141C);
        g.renderOutline(x + 10, y + 28, 98, 140, 0xFF2E3F54);

        // 右侧上区：蒸发瓶（待浓缩/产物）
        g.fill(x + 114, y + 28, x + w - 10, y + 96, 0xFF101824);
        g.renderOutline(x + 114, y + 28, w - 124, 68, 0xFF33475E);

        // 右侧下区：接收瓶（冷凝回收溶剂）
        g.fill(x + 114, y + 100, x + w - 10, y + 168, 0xFF101824);
        g.renderOutline(x + 114, y + 100, w - 124, 68, 0xFF33475E);

        RotaryEvaporatorBlockEntity be = menu.getBlockEntity();
        if (be == null) return;

        // 左侧微缩旋蒸示意图：左水浴锅+斜瓶，右蛇形冷凝柱+接收瓶
        // 水浴锅
        g.fill(x + 16, y + 76, x + 52, y + 98, 0xFF243447);
        g.renderOutline(x + 16, y + 76, 36, 22, 0xFF7B94B0);
        g.fill(x + 18, y + 80, x + 50, y + 96, be.isPowerOn() ? 0x664DA8E0 : 0x4436526E);
        // 旋转蒸发瓶
        int ex = x + 22, ey = y + 58, ew = 24, eh = 24;
        g.fill(ex, ey, ex + ew, ey + eh, 0xFF162230);
        g.renderOutline(ex, ey, ew, eh, be.isRotating() ? 0xFF7CE8FF : 0xFF8DB8DB);
        double eMol = be.getEvapMixture().getTotalMoles();
        if (eMol > Mixture.EPSILON_MOLES) {
            int lh = (int) Math.round(18 * Math.max(0.2, Math.min(0.9, eMol / 3.5)));
            g.fill(ex + 2, ey + eh - 2 - lh, ex + ew - 2, ey + eh - 2, 0xCC000000 | (be.getEvapColor() & 0xFFFFFF));
        }

        // 中央旋转轴 + 竖直蛇形冷凝柱
        g.fill(x + 46, y + 54, x + 70, y + 58, 0xFF9AB4CC);
        int cx = x + 68, cy = y + 34, cw = 20, ch = 36;
        g.fill(cx, cy, cx + cw, cy + ch, be.hasCoolingWater() ? 0x663CC8F0 : 0x33354454);
        g.renderOutline(cx, cy, cw, ch, be.hasCoolingWater() ? 0xFF78E2FF : 0xFF6B7D92);
        // 蛇形盘管示意
        for (int s = 0; s < 4; s++) {
            g.fill(cx + 3, cy + 5 + s * 7, cx + cw - 3, cy + 7 + s * 7, 0xFFEAF7FF);
        }

        // 下方圆底接收瓶
        int rx = x + 67, ry = y + 73, rw = 22, rh = 24;
        g.fill(rx, ry, rx + rw, ry + rh, 0xFF162230);
        g.renderOutline(rx, ry, rw, rh, 0xFF8DB8DB);
        double rMol = be.getReceivingMixture().getTotalMoles();
        if (rMol > Mixture.EPSILON_MOLES) {
            int rhFill = (int) Math.round(18 * Math.max(0.2, Math.min(0.9, rMol / 3.5)));
            g.fill(rx + 2, ry + rh - 2 - rhFill, rx + rw - 2, ry + rh - 2, 0xCC000000 | (be.getReceivingColor() & 0xFFFFFF));
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        RotaryEvaporatorBlockEntity be = menu.getBlockEntity();
        g.drawString(font, "旋转蒸发仪 · 低温减压溶剂浓缩台", 10, 7, 0xFFE6F0FA, false);
        if (be == null) return;

        String badge = be.isPowerOn()
                ? String.format("● 运行中 %dRPM", be.getRotationRpm())
                : "○ 待机";
        g.drawString(font, badge, imageWidth - font.width(badge) - 10, 7,
                be.isPowerOn() ? 0xFF7CFF8B : 0xFF8C9BB0, false);

        // 左侧遥测文字
        g.drawString(font, String.format("水浴: %.0f/%.0f°C", be.getCurrentBathTempC(), be.getBathTargetTempC()),
                15, 105, be.getCurrentBathTempC() > 45 ? 0xFFFFAE42 : 0xFF8AD8FF, false);
        String vacTxt = be.isUnderVacuum()
                ? String.format("真空: %.1fkPa", be.getVacuumPressurePa() / 1000.0)
                : (be.hasVacuumTubing() ? "真空: 泵未开" : "真空: 未接管!");
        g.drawString(font, vacTxt, 15, 117,
                be.isUnderVacuum() ? 0xFF5CE1E6 : (be.hasVacuumTubing() ? 0xFFFFC15E : 0xFFFF7A7A), false);

        String cwTxt = be.hasCoolingWater()
                ? "水冷: 已通水"
                : (be.hasCoolingTubing() ? "水冷: 待开泵" : "水冷: 未接管!");
        int cwCol = be.hasCoolingWater() ? 0xFF5CE1E6 : (be.hasCoolingTubing() ? 0xFFFFC15E : 0xFFFF7A7A);
        g.drawString(font, cwTxt, 15, 129, cwCol, false);

        if (be.hasEvapContent()) {
            if (RealisticSynthesisManager.hasHiddenSpecies(null, be.getEvapMixture())) {
                g.drawString(font, "最低沸点: 未知", 15, 141, 0xFFFFD670, false);
            } else {
                double bp = be.computeLowestEffectiveBpC();
                g.drawString(font, String.format("最低沸点: %.0f°C", bp), 15, 141, 0xFFFFD670, false);
            }
        } else {
            g.drawString(font, "最低沸点: --", 15, 141, 0xFF6D7F96, false);
        }
        g.drawString(font, "需接真空+水冷管", 15, 154, 0xFF62758C, false);

        // 右上：蒸发瓶
        g.drawString(font, String.format("旋转蒸发瓶 · 浓缩残留 (%.2f mol)", be.getEvapMixture().getTotalMoles()),
                120, 33, 0xFFFFE082, false);
        if (be.getEvapMixture().isEmpty()) {
            g.drawString(font, "(手持试剂瓶右键倒入待浓缩溶液)", 120, 52, 0xFF63768C, false);
        } else {
            drawSpeciesRows(g, be.getEvapMixture(), 120, 47);
        }

        // 右下：接收瓶
        g.drawString(font, String.format("冷凝接收瓶 · 回收溶剂 (%.2f mol)", be.getReceivingMixture().getTotalMoles()),
                120, 105, 0xFF7CDCF8, false);
        if (be.getReceivingMixture().isEmpty()) {
            g.drawString(font, "(蒸出的低沸点溶剂经冷凝收集于此)", 120, 124, 0xFF63768C, false);
        } else {
            drawSpeciesRows(g, be.getReceivingMixture(), 120, 119);
        }
    }

    private void drawSpeciesRows(GuiGraphics g, Mixture mix, int x, int startY) {
        List<Map.Entry<String, Double>> list = new ArrayList<>(mix.getMolesView().entrySet());
        for (int i = 0; i < Math.min(3, list.size()); i++) {
            Map.Entry<String, Double> e = list.get(i);
            String text;
            int col;
            if (RealisticSynthesisManager.isHidden(null, e.getKey())) {
                text = String.format("%s %.2fmol", RealisticSynthesisManager.unknownShortLabel(e.getKey()), e.getValue());
                col = 0xFFFFD166;
            } else {
                text = ChemDatabase.getInstance().getCompound(e.getKey())
                        .map(c -> String.format("%s (%s) %.2fmol", c.nameZh(), c.formula(), e.getValue()))
                        .orElseGet(() -> String.format("%s %.2fmol", e.getKey(), e.getValue()));
                col = 0xFFEDF4FC;
            }
            g.drawString(font, trimText(text, 162), x, startY + i * 14, col, false);
        }
    }

    private void renderSpeciesHover(GuiGraphics g, int mouseX, int mouseY) {
        RotaryEvaporatorBlockEntity be = menu.getBlockEntity();
        if (be == null) return;
        if (mouseX < leftPos + 116 || mouseX > leftPos + imageWidth - 12) return;
        if (tryHoverMixture(g, be.getEvapMixture(), topPos + 46, mouseX, mouseY, be.getVacuumPressurePa())) return;
        tryHoverMixture(g, be.getReceivingMixture(), topPos + 118, mouseX, mouseY, be.getVacuumPressurePa());
    }

    private boolean tryHoverMixture(GuiGraphics g, Mixture mix, int startY, int mouseX, int mouseY, double vacPa) {
        if (mix.isEmpty()) return false;
        List<Map.Entry<String, Double>> list = new ArrayList<>(mix.getMolesView().entrySet());
        for (int i = 0; i < Math.min(3, list.size()); i++) {
            int rowTop = startY + i * 14;
            if (mouseY >= rowTop && mouseY <= rowTop + 13) {
                String smiles = list.get(i).getKey();
                double mol = list.get(i).getValue();
                if (RealisticSynthesisManager.isHidden(null, smiles)) {
                    List<Component> lockedTips = RealisticSynthesisManager.buildLockedTooltipLines(null, smiles, mol);
                    g.renderTooltip(font, lockedTips, Optional.of(MoleculeTooltipComponent.single(smiles, mol)), mouseX, mouseY);
                    return true;
                }
                List<Component> tips = new ArrayList<>();
                Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(smiles);
                if (infoOpt.isPresent()) {
                    CompoundInfo c = infoOpt.get();
                    double effBpC = ChemPhysics.effectiveBoilingPointK(c.boilingPointK(), vacPa) - 273.15;
                    tips.add(Component.literal(c.nameZh() + " (" + c.formula() + ")"));
                    tips.add(Component.literal("SMILES: " + smiles));
                    tips.add(Component.literal(String.format("物质的量: %.4f mol | 熔点: %.1f°C", mol, c.meltingPointK() - 273.15)));
                    tips.add(Component.literal(String.format("常压沸点: %.1f°C | 当前减压沸点: %.1f°C",
                            c.boilingPointK() - 273.15, effBpC)));
                } else {
                    tips.add(Component.literal("SMILES: " + smiles));
                }
                g.renderTooltip(font, tips, Optional.of(MoleculeTooltipComponent.single(smiles, mol)), mouseX, mouseY);
                return true;
            }
        }
        return false;
    }

    private String trimText(String text, int maxWidth) {
        if (font.width(text) <= maxWidth) return text;
        int end = text.length();
        while (end > 1 && font.width(text.substring(0, end) + "...") > maxWidth) end--;
        return text.substring(0, end) + "...";
    }
}
