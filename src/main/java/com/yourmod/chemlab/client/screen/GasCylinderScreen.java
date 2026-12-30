package com.yourmod.chemlab.client.screen;

import com.yourmod.chemlab.block.entity.GasCylinderBlockEntity;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.model.GasChemistryHelper;
import com.yourmod.chemlab.core.model.GasChemistryHelper.GasPreset;
import com.yourmod.chemlab.menu.GasCylinderMenu;
import com.yourmod.chemlab.network.GasCylinderControlPacket;
import com.yourmod.chemlab.network.GasCylinderControlPacket.Action;
import com.yourmod.chemlab.network.ModNetwork;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

import java.util.List;

/**
 * 高压气体钢瓶减压阀与配气控制台 UI
 */
public class GasCylinderScreen extends AbstractContainerScreen<GasCylinderMenu> {
    private static final int PRESETS_PER_PAGE = 9;
    private Button valveBtn;
    private Button flowBtn;
    private Button modeBtn;
    private Button disconnectBtn;
    private Button prevPageBtn;
    private Button nextPageBtn;
    private final Button[] presetButtons = new Button[PRESETS_PER_PAGE];
    private int page = 0;

    public GasCylinderScreen(GasCylinderMenu menu, Inventory playerInv, Component title) {
        super(menu, playerInv, title);
        this.imageWidth = 292;
        this.imageHeight = 222;
    }

    @Override
    protected void init() {
        super.init();
        int x = this.leftPos;
        int y = this.topPos;

        // 左侧阀门与流量主控按钮
        valveBtn = addRenderableWidget(Button.builder(Component.literal("主阀: 关闭"), btn ->
                send(Action.TOGGLE_VALVE, "")
        ).bounds(x + 12, y + 170, 92, 19).build());

        flowBtn = addRenderableWidget(Button.builder(Component.literal("流量: 标准"), btn ->
                send(Action.CYCLE_FLOW, "")
        ).bounds(x + 12, y + 193, 92, 19).build());

        // 右侧快捷配气/换气 3×3 按钮网格
        int gridX = x + 114;
        int gridY = y + 84;
        for (int i = 0; i < PRESETS_PER_PAGE; i++) {
            final int slot = i;
            int col = i % 3;
            int row = i / 3;
            presetButtons[i] = addRenderableWidget(Button.builder(Component.literal("--"), btn -> {
                List<GasPreset> list = GasChemistryHelper.STANDARD_GASES;
                int idx = page * PRESETS_PER_PAGE + slot;
                if (idx < list.size()) {
                    send(Action.SET_GAS_PRESET, list.get(idx).smiles());
                }
            }).bounds(gridX + col * 56, gridY + row * 22, 53, 19).build());
        }

        prevPageBtn = addRenderableWidget(Button.builder(Component.literal("◀"), btn -> {
            if (page > 0) {
                page--;
                refreshButtonStates();
            }
        }).bounds(x + 114, y + 153, 22, 17).build());

        nextPageBtn = addRenderableWidget(Button.builder(Component.literal("▶"), btn -> {
            int maxPage = (GasChemistryHelper.STANDARD_GASES.size() - 1) / PRESETS_PER_PAGE;
            if (page < maxPage) {
                page++;
                refreshButtonStates();
            }
        }).bounds(x + 139, y + 153, 22, 17).build());

        addRenderableWidget(Button.builder(Component.literal("补气 +50mol"), btn ->
                send(Action.REFILL_CURRENT, "")
        ).bounds(x + 165, y + 153, 62, 17).build());

        addRenderableWidget(Button.builder(Component.literal("排空"), btn ->
                send(Action.CLEAR_GAS, "")
        ).bounds(x + 230, y + 153, 49, 17).build());

        modeBtn = addRenderableWidget(Button.builder(Component.literal("模式: 供气输出"), btn ->
                send(Action.TOGGLE_COLLECT_MODE, "")
        ).bounds(x + 114, y + 193, 76, 19).build());

        disconnectBtn = addRenderableWidget(Button.builder(Component.literal("断开导气管"), btn ->
                send(Action.DISCONNECT_ALL, "")
        ).bounds(x + 193, y + 193, 86, 19).build());

        refreshButtonStates();
    }

    private void send(Action action, String smiles) {
        ModNetwork.sendToServer(new GasCylinderControlPacket(menu.getBlockPos(), action, smiles));
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        refreshButtonStates();
    }

    private void refreshButtonStates() {
        GasCylinderBlockEntity be = menu.getBlockEntity();
        List<GasPreset> list = GasChemistryHelper.STANDARD_GASES;
        int maxPage = Math.max(0, (list.size() - 1) / PRESETS_PER_PAGE);
        if (page > maxPage) page = maxPage;

        for (int i = 0; i < PRESETS_PER_PAGE; i++) {
            int idx = page * PRESETS_PER_PAGE + i;
            if (idx < list.size()) {
                GasPreset p = list.get(idx);
                presetButtons[i].visible = true;
                presetButtons[i].setMessage(Component.literal(p.shortName()));
            } else {
                presetButtons[i].visible = false;
            }
        }
        prevPageBtn.active = page > 0;
        nextPageBtn.active = page < maxPage;

        if (be != null) {
            boolean collect = be.isCollectMode();
            valveBtn.active = collect
                    ? (be.getGasMoles() < GasCylinderBlockEntity.MAX_CAPACITY_MOL - 1e-4)
                    : be.hasGas();
            if (collect) {
                valveBtn.setMessage(Component.literal(be.isActivelyCollecting() ? "进气阀: 开启 ✔" : "进气阀: 关闭"));
            } else {
                valveBtn.setMessage(Component.literal(be.isActivelySupplying() ? "主阀: 开启 ✔" : "主阀: 关闭"));
            }
            modeBtn.setMessage(Component.literal(collect ? "模式: 收气充装" : "模式: 供气输出"));
            flowBtn.setMessage(Component.literal("档位: " + be.getFlowLabel()));
            disconnectBtn.active = be.getLinkedTargetCount() > 0;
            disconnectBtn.setMessage(Component.literal(
                    be.getLinkedTargetCount() > 0
                            ? String.format("断开 (%d路)", be.getLinkedTargetCount())
                            : "未连胶管"
            ));
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        super.render(g, mouseX, mouseY, partialTick);
        renderTooltip(g, mouseX, mouseY);
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        int x = this.leftPos;
        int y = this.topPos;
        int w = this.imageWidth;
        int h = this.imageHeight;

        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF3E5268);
        g.fill(x, y, x + w, y + h, 0xFF151C24);
        g.fill(x, y, x + w, y + 22, 0xFF212D3B);
        g.fill(x, y + 22, x + w, y + 23, 0xFF3B4F66);

        // 左侧钢瓶立面与压力表框
        g.fill(x + 10, y + 28, x + 106, y + 165, 0xFF0E141C);
        g.renderOutline(x + 10, y + 28, 96, 137, 0xFF2E4054);

        // 右侧气体信息卡
        g.fill(x + 112, y + 28, x + w - 10, y + 77, 0xFF101822);
        g.renderOutline(x + 112, y + 28, w - 122, 49, 0xFF31465D);

        // 右下导气管状态条
        g.fill(x + 112, y + 174, x + w - 10, y + 190, 0xFF0E151F);
        g.renderOutline(x + 112, y + 174, w - 122, 16, 0xFF2A3B4F);

        GasCylinderBlockEntity be = menu.getBlockEntity();
        if (be == null) return;

        // 绘制彩色钢瓶示意图
        int bodyColor = 0xFF000000 | (GasChemistryHelper.getCylinderBodyColor(be.getGasSmiles()) & 0xFFFFFF);
        int bandColor = 0xFF000000 | (GasChemistryHelper.getCylinderBandColor(be.getGasSmiles()) & 0xFFFFFF);

        int cx = x + 44;
        // 阀门手轮
        g.fill(cx + 6, y + 36, cx + 22, y + 39, be.isActivelySupplying() ? 0xFF38D47A : 0xFFC74646);
        g.fill(cx + 12, y + 39, cx + 16, y + 46, 0xFFD4B24A);
        // 减压阀表头示意
        g.fill(cx + 16, y + 41, cx + 28, y + 45, 0xFFD4B24A);
        g.fill(cx + 22, y + 34, cx + 31, y + 41, 0xFFEAF3FA);
        g.renderOutline(cx + 22, y + 34, 9, 7, 0xFF42556B);
        g.fill(cx + 33, y + 34, cx + 42, y + 41, be.isActivelySupplying() ? 0xFFD8FFE6 : 0xFFEAF3FA);
        g.renderOutline(cx + 33, y + 34, 9, 7, 0xFF42556B);

        // 瓶肩与瓶身
        g.fill(cx + 5, y + 46, cx + 23, y + 53, bodyColor);
        g.fill(cx, y + 53, cx + 28, y + 120, bodyColor);
        g.renderOutline(cx, y + 53, 28, 67, 0xFF2B3540);
        // 国标色环
        g.fill(cx + 1, y + 61, cx + 27, y + 69, bandColor);
        // 底部防倾底座
        g.fill(cx - 2, y + 120, cx + 30, y + 124, 0xFF303842);

        // 左侧余气竖条
        int barX = x + 18;
        int barY = y + 48;
        int barH = 74;
        g.fill(barX, barY, barX + 10, barY + barH, 0xFF1B2430);
        g.renderOutline(barX, barY, 10, barH, 0xFF42566D);
        double ratio = Math.max(0.0, Math.min(1.0, be.getGasMoles() / GasCylinderBlockEntity.MAX_CAPACITY_MOL));
        int fillH = (int) Math.round((barH - 2) * ratio);
        if (fillH > 0) {
            g.fill(barX + 1, barY + barH - 1 - fillH, barX + 9, barY + barH - 1,
                    be.isActivelySupplying() ? 0xFF38D47A : 0xFF4EA8DE);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        GasCylinderBlockEntity be = menu.getBlockEntity();
        g.drawString(font, "高压气体钢瓶 · 减压阀与配气台", 10, 7, 0xFFE6F0FA, false);
        if (be == null) return;

        String badge;
        int badgeColor;
        if (be.isActivelyCollecting()) {
            badge = "● 收气充装中";
            badgeColor = 0xFF38D4FF;
        } else if (be.isCollectMode()) {
            badge = "○ 收气待机";
            badgeColor = 0xFF7CDCF8;
        } else if (be.isActivelySupplying()) {
            badge = "● 供气中";
            badgeColor = 0xFF52E58C;
        } else if (be.hasGas()) {
            badge = "○ 待机";
            badgeColor = 0xFFFFD166;
        } else {
            badge = "○ 空瓶";
            badgeColor = 0xFF8C9BB0;
        }
        g.drawString(font, badge, imageWidth - font.width(badge) - 10, 7, badgeColor, false);

        // 左侧压力与余气数字
        g.drawString(font, String.format("余气: %.1f mol", be.getGasMoles()), 15, 130, 0xFFB8E994, false);
        g.drawString(font, String.format("瓶压: %.2f MPa", be.getCylinderPressureMpa()), 15, 141, 0xFF7CDCF8, false);
        g.drawString(font, String.format("出口: %.0f kPa", be.getOutletPressureKpa()), 15, 152,
                be.isActivelySupplying() ? 0xFF52E58C : 0xFF8C9BB0, false);

        // 右侧气体信息卡
        String gasSmi = be.getGasSmiles();
        boolean hiddenGas = gasSmi != null && !gasSmi.isBlank() && RealisticSynthesisManager.isHidden(null, gasSmi);
        String name = hiddenGas
                ? RealisticSynthesisManager.unknownGasLabel(gasSmi)
                : GasChemistryHelper.getGasDisplayName(gasSmi);
        String cat = hiddenGas ? "未表征压缩气体" : GasChemistryHelper.getGasCategory(gasSmi);
        boolean isInert = !hiddenGas && GasChemistryHelper.isInertGas(gasSmi);
        g.drawString(font, "介质: " + name, 118, 34, hiddenGas ? 0xFFFFD166 : 0xFFF2F7FC, false);
        g.drawString(font, "分类: " + cat + (isInert ? " (无水无氧保护)" : ""),
                118, 46, isInert ? 0xFFFFD166 : (hiddenGas ? 0xFFFFB74D : 0xFF8AD8FF), false);
        g.drawString(font, String.format("最大分气路数: %d / %d  (用厚壁橡胶管连接)",
                be.getLinkedTargetCount(), GasCylinderBlockEntity.MAX_LINKED_TARGETS), 118, 60, 0xFF9FB0C4, false);

        g.drawString(font, "潜行右键开关阀 · 用厚壁胶管导气", 116, 178, 0xFF7C92AA, false);
    }
}
