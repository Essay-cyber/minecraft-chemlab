package com.yourmod.chemlab.client.screen;

import com.yourmod.chemlab.block.entity.GloveboxBlockEntity;
import com.yourmod.chemlab.core.model.GasChemistryHelper;
import com.yourmod.chemlab.menu.GloveboxMenu;
import com.yourmod.chemlab.network.GloveboxControlPacket;
import com.yourmod.chemlab.network.GloveboxControlPacket.Action;
import com.yourmod.chemlab.network.ModNetwork;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * 5×2×4 无水无氧手套箱 PLC 工业触摸屏控制台界面
 */
public class GloveboxScreen extends AbstractContainerScreen<GloveboxMenu> {
    private Button purifierBtn;
    private Button purgeBtn;
    private Button anteBtn;
    private Button lightBtn;

    public GloveboxScreen(GloveboxMenu menu, Inventory playerInv, Component title) {
        super(menu, playerInv, title);
        this.imageWidth = 292;
        this.imageHeight = 208;
    }

    @Override
    protected void init() {
        super.init();
        int x = this.leftPos;
        int y = this.topPos;

        purifierBtn = addRenderableWidget(Button.builder(Component.literal("净化循环: 关"), btn ->
                send(Action.TOGGLE_PURIFIER)
        ).bounds(x + 12, y + 148, 86, 20).build());

        purgeBtn = addRenderableWidget(Button.builder(Component.literal("一键洗气置换"), btn ->
                send(Action.FAST_PURGE)
        ).bounds(x + 103, y + 148, 88, 20).build());

        anteBtn = addRenderableWidget(Button.builder(Component.literal("过渡舱抽换"), btn ->
                send(Action.CYCLE_ANTECHAMBER)
        ).bounds(x + 196, y + 148, 84, 20).build());

        lightBtn = addRenderableWidget(Button.builder(Component.literal("腔内照明: 开"), btn ->
                send(Action.TOGGLE_LIGHT)
        ).bounds(x + 12, y + 174, 130, 20).build());

        addRenderableWidget(Button.builder(Component.literal("模拟破空回大气"), btn ->
                send(Action.VENT_TO_AIR)
        ).bounds(x + 150, y + 174, 130, 20).build());

        refreshButtonStates();
    }

    private void send(Action action) {
        ModNetwork.sendToServer(new GloveboxControlPacket(menu.getBlockPos(), action));
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        refreshButtonStates();
    }

    private void refreshButtonStates() {
        GloveboxBlockEntity gb = menu.getBlockEntity();
        if (gb == null) return;
        purifierBtn.setMessage(Component.literal(gb.isPurifierOn() ? "净化循环: 开 ✔" : "净化循环: 关"));
        purgeBtn.active = gb.hasActiveInertSupply();
        anteBtn.setMessage(Component.literal(gb.isAntechamberPurged() ? "过渡舱: 已置换" : "过渡舱抽换"));
        lightBtn.setMessage(Component.literal(gb.isLightOn() ? "腔内照明: 开" : "腔内照明: 关"));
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

        // 工业控制屏外框
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF3A5168);
        g.fill(x, y, x + w, y + h, 0xFF141B23);
        g.fill(x, y, x + w, y + 22, 0xFF1E2B39);
        g.fill(x, y + 22, x + w, y + 23, 0xFF395066);

        // H2O 仪表卡
        g.fill(x + 12, y + 30, x + 142, y + 84, 0xFF0E151E);
        g.renderOutline(x + 12, y + 30, 130, 54, 0xFF2D4359);

        // O2 仪表卡
        g.fill(x + 150, y + 30, x + w - 12, y + 84, 0xFF0E151E);
        g.renderOutline(x + 150, y + 30, 130, 54, 0xFF2D4359);

        // 箱压与气源遥测框
        g.fill(x + 12, y + 90, x + w - 12, y + 141, 0xFF0F1721);
        g.renderOutline(x + 12, y + 90, w - 24, 51, 0xFF2D4359);

        GloveboxBlockEntity gb = menu.getBlockEntity();
        if (gb == null) return;

        // H2O / O2 对数级进度条（越低越绿）
        drawPpmBar(g, x + 18, y + 69, 118, gb.getH2oPpm(), GloveboxBlockEntity.AMBIENT_H2O_PPM);
        drawPpmBar(g, x + 156, y + 69, 118, gb.getO2Ppm(), GloveboxBlockEntity.AMBIENT_O2_PPM);
    }

    private void drawPpmBar(GuiGraphics g, int x, int y, int width, double ppm, double maxPpm) {
        g.fill(x, y, x + width, y + 8, 0xFF1A2430);
        g.renderOutline(x, y, width, 8, 0xFF364B61);
        double purity = 1.0 - Math.log10(Math.max(0.04, ppm) / 0.04) / Math.log10(maxPpm / 0.04);
        purity = Math.max(0.03, Math.min(1.0, purity));
        int fillW = (int) Math.round((width - 2) * purity);
        int color = ppm < 1.0 ? 0xFF38D47A : (ppm < 50.0 ? 0xFFFFC857 : 0xFFE85D5D);
        g.fill(x + 1, y + 1, x + 1 + fillW, y + 7, color);
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        GloveboxBlockEntity gb = menu.getBlockEntity();
        String headerTitle = (gb != null && gb.isLargeGlovebox())
                ? "GBOX-24 大型手套箱 · PLC 控制台"
                : "GBOX-12 无水无氧手套箱 · PLC 控制台";
        g.drawString(font, headerTitle, 10, 7, 0xFFE6F0FA, false);
        if (gb == null) return;

        boolean ready = gb.isInertReady();
        String badge = ready ? "● 无水无氧达标" : (gb.isPurifierOn() ? "⟳ 净化除水氧中" : "○ 大气状态");
        g.drawString(font, badge, imageWidth - font.width(badge) - 10, 7,
                ready ? 0xFF4BE388 : (gb.isPurifierOn() ? 0xFF5CE1E6 : 0xFFFFB84D), false);

        // H2O 数值
        g.drawString(font, "水含量 (H2O)", 18, 36, 0xFF8AA5BF, false);
        String h2oText = formatPpm(gb.getH2oPpm());
        g.drawString(font, h2oText, 18, 50, gb.getH2oPpm() < 1.0 ? 0xFF4BE388 : 0xFFFF9E57, false);

        // O2 数值
        g.drawString(font, "氧含量 (O2)", 156, 36, 0xFF8AA5BF, false);
        String o2Text = formatPpm(gb.getO2Ppm());
        g.drawString(font, o2Text, 156, 50, gb.getO2Ppm() < 1.0 ? 0xFF4BE388 : 0xFFFF9E57, false);

        // 箱压与气源详情
        String gasLine;
        int gasColor;
        if (gb.hasActiveInertSupply()) {
            gasLine = "工作气源: " + GasChemistryHelper.getGasDisplayName(gb.getWorkingGasSmiles()) + " (供气正常 ✔)";
            gasColor = 0xFF52E58C;
        } else if (gb.hasGasTubing()) {
            gasLine = "工作气源: 已接厚壁胶管，请装高纯 Ar/N2 并打开钢瓶主阀!";
            gasColor = 0xFFFFD166;
        } else {
            gasLine = "工作气源: 未接管（请用厚壁导气胶管连接高纯 Ar / N2 钢瓶）";
            gasColor = 0xFFFF6B6B;
        }
        g.drawString(font, gasLine, 18, 96, gasColor, false);

        g.drawString(font, String.format("箱内微正压: %+.1f mbar  |  过渡舱: %s",
                gb.getBoxPressureMbar(), gb.isAntechamberPurged() ? "惰性氛围已置换" : "大气待置换"),
                18, 110, 0xFF9AC3E8, false);

        String chamberSpec = gb.isLargeGlovebox() ? "8×2×3 大型工作腔" : "3×2 工作腔";
        String envHint = ready
                ? ("★ " + chamberSpec + "达无水无氧标准 (<1ppm)，腔内自动保护!")
                : "连 Ar/N2 钢瓶后点「一键洗气置换」并开净化即可达标";
        g.drawString(font, envHint, 18, 125, ready ? 0xFF7CFF8B : 0xFF8A9DB2, false);
    }

    private static String formatPpm(double ppm) {
        if (ppm < 1.0) return String.format("< %.2f ppm", Math.max(0.05, ppm));
        if (ppm < 100.0) return String.format("%.1f ppm", ppm);
        return String.format("%.0f ppm", ppm);
    }
}
