package com.yourmod.chemlab.client.screen;

import com.yourmod.chemlab.block.entity.SeparatoryFunnelBlockEntity;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.tooltip.MoleculeTooltipComponent;
import com.yourmod.chemlab.menu.SeparatoryFunnelMenu;
import com.yourmod.chemlab.network.ModNetwork;
import com.yourmod.chemlab.network.SeparatoryFunnelControlPacket;
import com.yourmod.chemlab.network.SeparatoryFunnelControlPacket.Action;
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
 * 梨形分液漏斗萃取与分层提纯控制台
 */
public class SeparatoryFunnelScreen extends AbstractContainerScreen<SeparatoryFunnelMenu> {
    private Button shakeBtn;
    private Button drainLowerBtn;
    private Button pourUpperBtn;
    private Button rmStopperBtn;

    public SeparatoryFunnelScreen(SeparatoryFunnelMenu menu, Inventory playerInv, Component title) {
        super(menu, playerInv, title);
        this.imageWidth = 276;
        this.imageHeight = 208;
    }

    @Override
    protected void init() {
        super.init();
        int x = this.leftPos;
        int y = this.topPos;

        shakeBtn = addRenderableWidget(Button.builder(Component.literal("振荡分层"), btn ->
                sendAction(Action.SHAKE_AND_SEPARATE)
        ).bounds(x + 10, y + 160, 62, 19).build());

        drainLowerBtn = addRenderableWidget(Button.builder(Component.literal("放出下层液"), btn ->
                sendAction(Action.DRAIN_LOWER_PHASE)
        ).bounds(x + 75, y + 160, 66, 19).build());

        pourUpperBtn = addRenderableWidget(Button.builder(Component.literal("倒出上层液"), btn ->
                sendAction(Action.POUR_UPPER_PHASE)
        ).bounds(x + 144, y + 160, 66, 19).build());

        rmStopperBtn = addRenderableWidget(Button.builder(Component.literal("拔顶塞"), btn ->
                sendAction(Action.REMOVE_STOPPER)
        ).bounds(x + 213, y + 160, 53, 19).build());

        addRenderableWidget(Button.builder(Component.literal("清空漏斗"), btn ->
                sendAction(Action.CLEAR_ALL)
        ).bounds(x + 206, y + 183, 60, 18).build());

        refreshButtonStates();
    }

    private void sendAction(Action action) {
        ModNetwork.sendToServer(new SeparatoryFunnelControlPacket(menu.getBlockPos(), action));
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        refreshButtonStates();
    }

    private void refreshButtonStates() {
        SeparatoryFunnelBlockEntity f = menu.getBlockEntity();
        if (f != null) {
            shakeBtn.active = f.getTotalMoles() > Mixture.EPSILON_MOLES;
            drainLowerBtn.active = !f.getLowerPhase().isEmpty();
            pourUpperBtn.active = !f.getUpperPhase().isEmpty();
            rmStopperBtn.active = f.isHasStopper();
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        super.render(g, mouseX, mouseY, partialTick);
        renderPhaseHoverTooltip(g, mouseX, mouseY);
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        int x = this.leftPos, y = this.topPos, w = this.imageWidth, h = this.imageHeight;
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF3E5066);
        g.fill(x, y, x + w, y + h, 0xFF161C24);
        g.fill(x, y, x + w, y + 22, 0xFF232D3B);
        g.fill(x, y + 22, x + w, y + 23, 0xFF3A4B63);

        // 左侧梨形漏斗示意图区
        g.fill(x + 10, y + 28, x + 98, y + 154, 0xFF0E141C);
        g.renderOutline(x + 10, y + 28, 88, 126, 0xFF2E3F54);

        // 右侧上层相 & 下层相分析框
        g.fill(x + 104, y + 28, x + w - 10, y + 89, 0xFF101824);
        g.renderOutline(x + 104, y + 28, w - 114, 61, 0xFF33475E);
        g.fill(x + 104, y + 93, x + w - 10, y + 154, 0xFF101824);
        g.renderOutline(x + 104, y + 93, w - 114, 61, 0xFF33475E);

        SeparatoryFunnelBlockEntity f = menu.getBlockEntity();
        if (f == null) return;

        // 梨形漏斗剖面图
        int fx = x + 32, fy = y + 48, fw = 44, fh = 66;
        if (f.isHasStopper()) {
            g.fill(x + 48, y + 33, x + 60, y + 40, 0xFFD9EEFF);
        }
        g.fill(x + 49, y + 39, x + 59, y + 49, 0xFF1B2736);
        g.renderOutline(x + 49, y + 39, 10, 10, 0xFF7FA8C9);
        g.fill(fx, fy, fx + fw, fy + fh, 0xFF16202C);
        g.renderOutline(fx, fy, fw, fh, 0xFF8DB8DB);
        // 底部 PTFE 旋塞
        g.fill(x + 51, y + 114, x + 57, y + 132, 0xFF7FA8C9);
        g.fill(x + 44, y + 120, x + 64, y + 124, 0xFFE8EEF5);

        double total = f.getTotalMoles();
        if (total > Mixture.EPSILON_MOLES) {
            int maxH = fh - 4;
            double lowerM = f.getLowerPhase().getTotalMoles();
            double upperM = f.getUpperPhase().getTotalMoles();
            double fillFrac = Math.max(0.2, Math.min(0.92, total / 4.0));
            int totalH = (int) Math.round(maxH * fillFrac);
            int lowerH = (int) Math.round(totalH * (lowerM / total));
            int upperH = totalH - lowerH;

            int bottomY = fy + fh - 2;
            if (lowerH > 0) {
                g.fill(fx + 2, bottomY - lowerH, fx + fw - 2, bottomY, 0xCC000000 | (f.getLowerColor() & 0xFFFFFF));
            }
            if (upperH > 0) {
                g.fill(fx + 2, bottomY - lowerH - upperH, fx + fw - 2, bottomY - lowerH,
                        0xCC000000 | (f.getUpperColor() & 0xFFFFFF));
                // 清晰液-液分界面线
                g.fill(fx + 2, bottomY - lowerH - 1, fx + fw - 2, bottomY - lowerH, 0xFFFFFFFF);
            }
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        SeparatoryFunnelBlockEntity f = menu.getBlockEntity();
        g.drawString(font, "梨形分液漏斗 · 液-液萃取分相台", 10, 7, 0xFFE6F0FA, false);
        if (f == null) return;

        String status = f.isSeparated() ? "● 已清晰分层" : "○ 未分层/单相";
        g.drawString(font, status, imageWidth - font.width(status) - 10, 7,
                f.isSeparated() ? 0xFF7CFF8B : 0xFFFFC15E, false);

        g.drawString(font, f.isHasStopper() ? "顶塞: 已塞紧" : "顶塞: 敞口", 16, 138,
                f.isHasStopper() ? 0xFF66D9FF : 0xFF8C9BB0, false);

        // 上层相信息
        if (f.getUpperPhase().isEmpty()) {
            g.drawString(font, "上层相: (无)", 110, 34, 0xFF7B8A9E, false);
            g.drawString(font, "倒入有机相+水相后点击「振荡分层」", 110, 52, 0xFF5D7086, false);
        } else {
            String uTitle = String.format("上层: %s ρ=%.2f (%.2fmol)",
                    f.isUpperIsOrganic() ? "有机相" : "水相", f.getUpperDensity(), f.getUpperPhase().getTotalMoles());
            g.drawString(font, uTitle, 110, 33, f.isUpperIsOrganic() ? 0xFFFFD670 : 0xFF7CDCF8, false);
            drawPhaseSpecies(g, f.getUpperPhase(), 110, 46);
        }

        // 下层相信息
        if (f.getLowerPhase().isEmpty()) {
            g.drawString(font, "下层相: (空)", 110, 99, 0xFF7B8A9E, false);
        } else {
            String lTitle = f.isSeparated()
                    ? String.format("下层: %s ρ=%.2f (%.2fmol)",
                    f.isUpperIsOrganic() ? "水相" : "有机相", f.getLowerDensity(), f.getLowerPhase().getTotalMoles())
                    : String.format("待分液混合相 ρ=%.2f (%.2fmol)", f.getLowerDensity(), f.getLowerPhase().getTotalMoles());
            g.drawString(font, lTitle, 110, 98, f.isSeparated()
                    ? (f.isUpperIsOrganic() ? 0xFF7CDCF8 : 0xFFFFD670) : 0xFFDCE6F2, false);
            drawPhaseSpecies(g, f.getLowerPhase(), 110, 111);
        }

        g.drawString(font, "空瓶右键=放底层 | 潜行+空瓶=倒上层", 10, 188, 0xFF6D7F96, false);
    }

    private void drawPhaseSpecies(GuiGraphics g, Mixture mix, int x, int startY) {
        List<Map.Entry<String, Double>> list = new ArrayList<>(mix.getMolesView().entrySet());
        for (int i = 0; i < Math.min(3, list.size()); i++) {
            Map.Entry<String, Double> e = list.get(i);
            String label;
            int col;
            if (RealisticSynthesisManager.isHidden(null, e.getKey())) {
                label = String.format("%s %.2fmol", RealisticSynthesisManager.unknownShortLabel(e.getKey()), e.getValue());
                col = 0xFFFFD166;
            } else {
                label = ChemDatabase.getInstance().getCompound(e.getKey())
                        .map(c -> String.format("%s (logP %.1f) %.2fmol", c.nameZh(), c.logP(), e.getValue()))
                        .orElseGet(() -> String.format("%s %.2fmol", e.getKey(), e.getValue()));
                col = 0xFFE6F0FA;
            }
            g.drawString(font, trimText(label, 152), x, startY + i * 13, col, false);
        }
    }

    private void renderPhaseHoverTooltip(GuiGraphics g, int mouseX, int mouseY) {
        SeparatoryFunnelBlockEntity f = menu.getBlockEntity();
        if (f == null) return;
        int left = leftPos + 106;
        int right = leftPos + imageWidth - 12;
        if (mouseX < left || mouseX > right) return;

        if (tryRenderPhaseRowTooltip(g, f.getUpperPhase(), topPos + 45, mouseX, mouseY)) return;
        tryRenderPhaseRowTooltip(g, f.getLowerPhase(), topPos + 110, mouseX, mouseY);
    }

    private boolean tryRenderPhaseRowTooltip(GuiGraphics g, Mixture mix, int startY, int mouseX, int mouseY) {
        if (mix.isEmpty()) return false;
        List<Map.Entry<String, Double>> list = new ArrayList<>(mix.getMolesView().entrySet());
        for (int i = 0; i < Math.min(3, list.size()); i++) {
            int rowTop = startY + i * 13;
            if (mouseY >= rowTop && mouseY <= rowTop + 12) {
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
                    CompoundInfo info = infoOpt.get();
                    tips.add(Component.literal(info.nameZh() + " (" + info.formula() + ")"));
                    tips.add(Component.literal("SMILES: " + smiles));
                    tips.add(Component.literal(String.format("物质的量: %.4f mol | 密度: %.2f g/cm³", mol, info.density())));
                    tips.add(Component.literal(String.format("沸点: %.1f°C | logP: %.2f",
                            info.boilingPointK() - 273.15, info.logP())));
                } else {
                    tips.add(Component.literal("SMILES: " + smiles));
                    tips.add(Component.literal(String.format("物质的量: %.4f mol", mol)));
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
