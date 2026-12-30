package com.yourmod.chemlab.client.tooltip;

import com.mojang.blaze3d.vertex.PoseStack;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.item.tooltip.MoleculeTooltipComponent;
import com.yourmod.chemlab.item.tooltip.MoleculeTooltipComponent.Entry;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;

import java.util.List;
import java.util.Optional;

/**
 * Forge 客户端自定义 Tooltip 卡片渲染器：
 * - 单一物种：渲染 144×88 高清 2D 键线式卡片 + 分子式/分子量/沸点/logP 物性底栏
 * - 混合试剂：按摩尔占比并排渲染最多 3 张 76×76 迷你键线式卡片
 */
public class ClientMoleculeTooltip implements ClientTooltipComponent {
    private static final int SINGLE_W = 148;
    private static final int SINGLE_H = 88;
    private static final int MINI_W = 76;
    private static final int MINI_H = 74;
    private static final int MINI_GAP = 4;

    private final MoleculeTooltipComponent data;

    public ClientMoleculeTooltip(MoleculeTooltipComponent data) {
        this.data = data;
    }

    @Override
    public int getHeight() {
        if (data.isEmpty()) return 0;
        return (data.entries().size() == 1 ? SINGLE_H : MINI_H) + 4;
    }

    @Override
    public int getWidth(Font font) {
        if (data.isEmpty()) return 0;
        int count = data.entries().size();
        if (count == 1) {
            return SINGLE_W;
        }
        return count * MINI_W + (count - 1) * MINI_GAP;
    }

    @Override
    public void renderImage(Font font, int x, int y, GuiGraphics g) {
        List<Entry> entries = data.entries();
        if (entries.isEmpty()) return;

        if (entries.size() == 1) {
            renderSingleCard(g, font, entries.get(0), x, y + 2);
        } else {
            for (int i = 0; i < entries.size(); i++) {
                int cx = x + i * (MINI_W + MINI_GAP);
                renderMiniCard(g, font, entries.get(i), cx, y + 2);
            }
        }
    }

    private void renderSingleCard(GuiGraphics g, Font font, Entry entry, int x, int y) {
        Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(entry.smiles());
        int accentRgb = infoOpt.map(CompoundInfo::colorRgb).orElse(0x7FD4FF) & 0xFFFFFF;
        boolean hidden = RealisticSynthesisManager.isHidden(entry.smiles());

        // 实验室深色玻璃底板 + 外框
        g.fill(x, y, x + SINGLE_W, y + SINGLE_H, hidden ? 0xF212101A : 0xF20C141F);
        g.renderOutline(x, y, SINGLE_W, SINGLE_H, hidden ? 0xFF6B5238 : 0xFF334E6B);

        // 顶部标题条
        g.fill(x + 1, y + 1, x + SINGLE_W - 1, y + 14, hidden ? 0xFF241B29 : 0xFF162436);
        g.fill(x + 1, y + 14, x + SINGLE_W - 1, y + 15, hidden ? 0xFF54402C : 0xFF283E57);

        // 液色指示点
        g.fill(x + SINGLE_W - 10, y + 5, x + SINGLE_W - 5, y + 10, 0xFF000000 | accentRgb);
        g.renderOutline(x + SINGLE_W - 10, y + 5, 5, 5, 0xFF7B9AB8);

        if (hidden) {
            String anon = RealisticSynthesisManager.unknownLabel(entry.smiles());
            drawScaledText(g, font, trim(font, anon, 168), x + 5, y + 4, 0.78f, 0xFFFFD166);

            int canvasX = x + 2;
            int canvasY = y + 16;
            int canvasW = SINGLE_W - 4;
            int canvasH = SINGLE_H - 30;
            for (int gx = canvasX + 12; gx < canvasX + canvasW - 6; gx += 16) {
                for (int gy = canvasY + 10; gy < canvasY + canvasH - 4; gy += 16) {
                    g.fill(gx, gy, gx + 1, gy + 1, 0x268C6B4D);
                }
            }
            // 中央锁定问号图标
            drawScaledText(g, font, "?", x + SINGLE_W / 2 - 6, y + 25, 2.2f, 0xFFFFB74D);
            String l1 = "结构式未解锁";
            String l2 = "需纯品(杂质≤5%)测 NMR+FTIR";
            drawScaledText(g, font, l1, x + (SINGLE_W - (int) (font.width(l1) * 0.78f)) / 2, y + 49, 0.78f, 0xFFE6D5C3);
            drawScaledText(g, font, l2, x + (SINGLE_W - (int) (font.width(l2) * 0.68f)) / 2, y + 60, 0.68f, 0xFFB09E8B);

            g.fill(x + 1, y + SINGLE_H - 13, x + SINGLE_W - 1, y + SINGLE_H - 1, 0xFF1A1520);
            g.fill(x + 1, y + SINGLE_H - 14, x + SINGLE_W - 1, y + SINGLE_H - 13, 0xFF4A3828);
            String prog = RealisticSynthesisManager.formatScanProgressCompact(null, entry.smiles()) + " | 物性已隐藏";
            drawScaledText(g, font, prog, x + 5, y + SINGLE_H - 10, 0.70f, 0xFFFFCC80);
            return;
        }

        String title;
        String formula = "";
        MoleculeGraph2D graph = null;
        if (infoOpt.isPresent()) {
            CompoundInfo c = infoOpt.get();
            formula = c.formula();
            title = c.nameZh() + " · " + MoleculeGraph2D.prettifyFormula(formula);
            graph = MoleculeGraph2D.parseCached(c.graph2d());
        } else {
            title = entry.smiles();
        }
        drawScaledText(g, font, trim(font, title, 168), x + 5, y + 4, 0.78f, 0xFFE6F1FC);

        // 中央 2D 键线式画布微网格点装饰
        int canvasX = x + 2;
        int canvasY = y + 16;
        int canvasW = SINGLE_W - 4;
        int canvasH = SINGLE_H - 30;
        for (int gx = canvasX + 12; gx < canvasX + canvasW - 6; gx += 16) {
            for (int gy = canvasY + 10; gy < canvasY + canvasH - 4; gy += 16) {
                g.fill(gx, gy, gx + 1, gy + 1, 0x264D6E91);
            }
        }

        Molecule2DRenderer.render(g, font, graph, entry.smiles(), formula,
                canvasX, canvasY, canvasW, canvasH, false);

        // 底部物性状态栏
        g.fill(x + 1, y + SINGLE_H - 13, x + SINGLE_W - 1, y + SINGLE_H - 1, 0xFF121D2C);
        g.fill(x + 1, y + SINGLE_H - 14, x + SINGLE_W - 1, y + SINGLE_H - 13, 0xFF24374E);

        if (infoOpt.isPresent()) {
            CompoundInfo c = infoOpt.get();
            String props = c.isIonicSalt() ? String.format("MW %.1f | 离子盐 · 不蒸馏",c.molarMass()) : String.format("MW %.1f | bp %.0f°C | logP %.1f",
                    c.molarMass(), c.boilingPointK() - 273.15, c.logP());
            drawScaledText(g, font, props, x + 5, y + SINGLE_H - 10, 0.72f, 0xFF8EB6DA);
        } else {
            drawScaledText(g, font, "SMILES: " + trim(font, entry.smiles(), 150),
                    x + 5, y + SINGLE_H - 10, 0.72f, 0xFF8EB6DA);
        }
    }

    private void renderMiniCard(GuiGraphics g, Font font, Entry entry, int x, int y) {
        Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(entry.smiles());
        int accentRgb = infoOpt.map(CompoundInfo::colorRgb).orElse(0x7FD4FF) & 0xFFFFFF;
        boolean hidden = RealisticSynthesisManager.isHidden(entry.smiles());

        g.fill(x, y, x + MINI_W, y + MINI_H, hidden ? 0xF212101A : 0xF20C141F);
        g.renderOutline(x, y, MINI_W, MINI_H, hidden ? 0xFF6B5238 : 0xFF334E6B);

        // 顶栏：名称与摩尔百分比
        g.fill(x + 1, y + 1, x + MINI_W - 1, y + 12, hidden ? 0xFF241B29 : 0xFF162436);
        g.fill(x + 1, y + 12, x + MINI_W - 1, y + 13, hidden ? 0xFF54402C : 0xFF283E57);
        g.fill(x + 3, y + 4, x + 6, y + 7, 0xFF000000 | accentRgb);

        int pct = Math.max(1, (int) Math.round(entry.moleFraction() * 100.0));
        if (hidden) {
            String header = trim(font, RealisticSynthesisManager.unknownShortLabel(entry.smiles()), 64) + " " + pct + "%";
            drawScaledText(g, font, header, x + 8, y + 4, 0.64f, 0xFFFFD166);
            drawScaledText(g, font, "?", x + MINI_W / 2 - 5, y + 22, 1.9f, 0xFFFFB74D);
            String mid = "未解锁";
            drawScaledText(g, font, mid, x + (MINI_W - (int) (font.width(mid) * 0.72f)) / 2, y + 45, 0.72f, 0xFFE6D5C3);
            g.fill(x + 1, y + MINI_H - 10, x + MINI_W - 1, y + MINI_H - 1, 0xFF1A1520);
            drawScaledText(g, font, "需测 NMR+IR", x + 10, y + MINI_H - 8, 0.64f, 0xFFFFCC80);
            return;
        }

        String name = infoOpt.map(CompoundInfo::nameZh).orElse(entry.smiles());
        String header = trim(font, name, 66) + " " + pct + "%";
        drawScaledText(g, font, header, x + 8, y + 4, 0.68f, 0xFFE6F1FC);

        String formula = infoOpt.map(CompoundInfo::formula).orElse("");
        MoleculeGraph2D graph = infoOpt.map(c -> MoleculeGraph2D.parseCached(c.graph2d())).orElse(null);

        Molecule2DRenderer.render(g, font, graph, entry.smiles(), formula,
                x + 2, y + 14, MINI_W - 4, MINI_H - 25, true);

        // 底栏：分子式
        g.fill(x + 1, y + MINI_H - 10, x + MINI_W - 1, y + MINI_H - 1, 0xFF121D2C);
        String sub = formula.isEmpty() ? entry.smiles() : MoleculeGraph2D.prettifyFormula(formula);
        drawScaledText(g, font, trim(font, sub, 95), x + 4, y + MINI_H - 8, 0.68f, 0xFF8EB6DA);
    }

    private static void drawScaledText(GuiGraphics g, Font font, String text, int x, int y, float scale, int color) {
        PoseStack pose = g.pose();
        pose.pushPose();
        pose.translate(x, y, 0.0f);
        pose.scale(scale, scale, 1.0f);
        g.drawString(font, text, 0, 0, color, false);
        pose.popPose();
    }

    private static String trim(Font font, String text, int maxWidth) {
        if (font.width(text) <= maxWidth) return text;
        int end = text.length();
        while (end > 1 && font.width(text.substring(0, end) + "…") > maxWidth) {
            end--;
        }
        return text.substring(0, end) + "…";
    }
}
