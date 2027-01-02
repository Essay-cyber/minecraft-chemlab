package com.yourmod.chemlab.client.screen;

import com.yourmod.chemlab.block.entity.VacuumFiltrationBlockEntity;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.chemistry.SolubilityHelper;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.tooltip.MoleculeTooltipComponent;
import com.yourmod.chemlab.menu.VacuumFiltrationMenu;
import com.yourmod.chemlab.network.ModNetwork;
import com.yourmod.chemlab.network.VacuumFiltrationControlPacket;
import com.yourmod.chemlab.network.VacuumFiltrationControlPacket.Action;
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
 * 布氏漏斗减压抽滤装置实时监控与取料界面
 */
public class VacuumFiltrationScreen extends AbstractContainerScreen<VacuumFiltrationMenu> {
    private Button cakeBtn;
    private Button filtrateBtn;

    public VacuumFiltrationScreen(VacuumFiltrationMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        this.imageWidth = 286;
        this.imageHeight = 216;
    }

    @Override
    protected void init() {
        super.init();
        int x = leftPos;
        int y = topPos;

        cakeBtn = addRenderableWidget(Button.builder(Component.literal("刮取固态滤饼"), btn ->
                ModNetwork.sendToServer(new VacuumFiltrationControlPacket(menu.getBlockPos(), Action.COLLECT_CAKE))
        ).bounds(x + 10, y + 170, 92, 19).build());

        filtrateBtn = addRenderableWidget(Button.builder(Component.literal("倒出下方滤液"), btn ->
                ModNetwork.sendToServer(new VacuumFiltrationControlPacket(menu.getBlockPos(), Action.COLLECT_FILTRATE))
        ).bounds(x + 106, y + 170, 92, 19).build());

        addRenderableWidget(Button.builder(Component.literal("清洗清空"), btn ->
                ModNetwork.sendToServer(new VacuumFiltrationControlPacket(menu.getBlockPos(), Action.CLEAR_ALL))
        ).bounds(x + 202, y + 170, 74, 19).build());

        refreshButtons();
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        refreshButtons();
    }

    private void refreshButtons() {
        VacuumFiltrationBlockEntity be = menu.getBlockEntity();
        if (be != null) {
            cakeBtn.active = be.hasFilterCake();
            filtrateBtn.active = be.hasFiltrate();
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

        // 左侧布氏漏斗 + 抽滤瓶示意图框
        g.fill(x + 10, y + 28, x + 100, y + 164, 0xFF0E141C);
        g.renderOutline(x + 10, y + 28, 90, 136, 0xFF2E3F54);

        // 右侧上区：固态滤饼
        g.fill(x + 106, y + 28, x + w - 10, y + 94, 0xFF101824);
        g.renderOutline(x + 106, y + 28, w - 116, 66, 0xFF33475E);

        // 右侧下区：下方滤液（母液）
        g.fill(x + 106, y + 98, x + w - 10, y + 164, 0xFF101824);
        g.renderOutline(x + 106, y + 98, w - 116, 66, 0xFF33475E);

        VacuumFiltrationBlockEntity be = menu.getBlockEntity();
        if (be == null) return;

        // 瓷质布氏漏斗剖面
        int fx = x + 31, fy = y + 36, fw = 48, fh = 26;
        g.fill(fx, fy, fx + fw, fy + fh, 0xFF202B3A);
        g.renderOutline(fx, fy, fw, fh, 0xFFE6EEF6);
        // 滤纸水平白线
        g.fill(fx + 2, fy + fh - 3, fx + fw - 2, fy + fh - 1, 0xFFFFFFFF);
        // 固态滤饼堆积层
        double cakeMol = be.getFilterCake().getTotalMoles();
        if (cakeMol > Mixture.EPSILON_MOLES) {
            int ch = (int) Math.round(11 * Math.max(0.22, Math.min(1.0, cakeMol / 2.5)));
            g.fill(fx + 3, fy + fh - 3 - ch, fx + fw - 3, fy + fh - 3, 0xFF000000 | (be.getCakeColor() & 0xFFFFFF));
        }
        // 待滤悬浊液层
        double slurryMol = be.getSlurry().getTotalMoles();
        if (slurryMol > Mixture.EPSILON_MOLES) {
            int sh = (int) Math.round(10 * Math.max(0.2, Math.min(1.0, slurryMol / 2.5)));
            g.fill(fx + 3, fy + 2, fx + fw - 3, fy + 2 + sh, 0xAA000000 | (be.getSlurryColor() & 0xFFFFFF));
        }

        // 橡胶塞 + 锥形抽滤瓶
        g.fill(x + 48, y + 62, x + 62, y + 70, 0xFF2D333B);
        int bx = x + 28, by = y + 70, bw = 54, bh = 46;
        g.fill(bx, by, bx + bw, by + bh, 0xFF16202C);
        g.renderOutline(bx, by, bw, bh, 0xFF8DB8DB);
        // 侧支抽气嘴与胶皮管提示色
        g.fill(bx + bw, y + 76, bx + bw + 11, y + 80, be.hasVacuumTubing() ? (be.isUnderVacuum() ? 0xFF5CE1E6 : 0xFFD99B3C) : 0xFF4F6074);

        double filMol = be.getFiltrate().getTotalMoles();
        if (filMol > Mixture.EPSILON_MOLES) {
            int lh = (int) Math.round((bh - 4) * Math.max(0.15, Math.min(0.9, filMol / 4.0)));
            g.fill(bx + 2, by + bh - 2 - lh, bx + bw - 2, by + bh - 2, 0xCC000000 | (be.getFiltrateColor() & 0xFFFFFF));
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        VacuumFiltrationBlockEntity be = menu.getBlockEntity();
        g.drawString(font, "布氏漏斗 · 减压抽滤固液分离台", 10, 7, 0xFFE6F0FA, false);
        if (be == null) return;

        String badge = be.isUnderVacuum()
                ? String.format("● 减压抽滤 %.1fkPa", be.getVacuumPressurePa() / 1000.0)
                : (be.hasVacuumTubing() ? "○ 泵未开机" : "○ 重力慢滤");
        g.drawString(font, badge, imageWidth - font.width(badge) - 10, 7,
                be.isUnderVacuum() ? 0xFF5CE1E6 : 0xFFFFC15E, false);

        // 左侧状态
        g.drawString(font, be.hasVacuumTubing() ? "真空管: 已接" : "真空管: 未接!", 16, 122,
                be.hasVacuumTubing() ? 0xFF66E3FF : 0xFFFF7A7A, false);
        g.drawString(font, String.format("待滤: %.2fmol", be.getSlurry().getTotalMoles()), 16, 134, 0xFFAAB8C9, false);
        if (be.hasFilterCake()) {
            g.drawString(font, String.format("固含: %.0f%%", be.getCakePurityPercent()), 16, 146, 0xFF7CFF8B, false);
        } else {
            g.drawString(font, "滤饼: 空", 16, 146, 0xFF6D7F96, false);
        }

        // 右上：滤纸固态滤饼
        g.drawString(font, String.format("滤纸固态滤饼 (%.2f mol)", be.getFilterCake().getTotalMoles()),
                112, 33, 0xFFFFE082, false);
        if (be.getFilterCake().isEmpty()) {
            g.drawString(font, "(倒入含固态晶体的混合液自动截留)", 112, 52, 0xFF63768C, false);
        } else {
            drawSpeciesRows(g, be.getFilterCake(), 112, 47);
        }

        // 右下：抽滤瓶滤液
        g.drawString(font, String.format("抽滤瓶清澈滤液 (%.2f mol)", be.getFiltrate().getTotalMoles()),
                112, 103, 0xFF7CDCF8, false);
        if (be.getFiltrate().isEmpty()) {
            g.drawString(font, "(液态溶剂与可溶母液抽入此处)", 112, 122, 0xFF63768C, false);
        } else {
            drawSpeciesRows(g, be.getFiltrate(), 112, 117);
        }

        g.drawString(font, "提示: 胶皮管连真空泵可高速抽滤并抽干滤饼残余溶剂", 10, 196, 0xFF6D7F96, false);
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
            g.drawString(font, trimText(text, 158), x, startY + i * 14, col, false);
        }
    }

    private void renderSpeciesHover(GuiGraphics g, int mouseX, int mouseY) {
        VacuumFiltrationBlockEntity be = menu.getBlockEntity();
        if (be == null) return;
        if (mouseX < leftPos + 108 || mouseX > leftPos + imageWidth - 12) return;
        if (tryHoverMixture(g, be.getFilterCake(), topPos + 46, mouseX, mouseY)) return;
        tryHoverMixture(g, be.getFiltrate(), topPos + 116, mouseX, mouseY);
    }

    private boolean tryHoverMixture(GuiGraphics g, Mixture mix, int startY, int mouseX, int mouseY) {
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
                    boolean solid = SolubilityHelper.isIntrinsicallySolid(smiles, Mixture.ROOM_TEMP_K);
                    boolean gas = !solid && c.isGasAt(Mixture.ROOM_TEMP_K);
                    String phaseLabel = solid ? "常温固态" : (gas ? "常温气态" : "常温液态");
                    tips.add(Component.literal(c.nameZh() + " (" + c.formula() + ") · " + phaseLabel));
                    tips.add(Component.literal("SMILES: " + smiles));
                    tips.add(Component.literal(String.format("物质的量: %.4f mol | 熔点: %.1f°C | 沸点: %.1f°C",
                            mol, c.meltingPointK() - 273.15, c.boilingPointK() - 273.15)));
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
