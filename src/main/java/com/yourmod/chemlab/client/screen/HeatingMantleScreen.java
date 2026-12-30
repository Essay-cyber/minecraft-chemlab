package com.yourmod.chemlab.client.screen;

import com.yourmod.chemlab.block.entity.HeatingMantleBlockEntity;
import com.yourmod.chemlab.block.entity.ReactionFlaskBlockEntity;
import com.yourmod.chemlab.menu.HeatingMantleMenu;
import com.yourmod.chemlab.network.HeatingMantleControlPacket;
import com.yourmod.chemlab.network.HeatingMantleControlPacket.Action;
import com.yourmod.chemlab.network.ModNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.Level;

/**
 * 磁力控温电热套控制与调试界面
 */
public class HeatingMantleScreen extends AbstractContainerScreen<HeatingMantleMenu> {
    private Button powerBtn;
    private Button stirBtn;
    private Button rpmBtn;
    private Button openFlaskBtn;

    public HeatingMantleScreen(HeatingMantleMenu menu, Inventory playerInv, Component title) {
        super(menu, playerInv, title);
        this.imageWidth = 248;
        this.imageHeight = 196;
    }

    @Override
    protected void init() {
        super.init();
        int x = this.leftPos;
        int y = this.topPos;

        // 精细调温行 (-50, -10, -1, +1, +10, +50)
        int[] deltas = {-50, -10, -1, 1, 10, 50};
        for (int i = 0; i < deltas.length; i++) {
            int delta = deltas[i];
            String label = delta > 0 ? ("+" + delta) : String.valueOf(delta);
            addRenderableWidget(Button.builder(Component.literal(label), btn ->
                    sendAction(Action.ADJUST_TARGET_TEMP_C, delta)
            ).bounds(x + 12 + i * 38, y + 78, 34, 18).build());
        }

        // 有机实验常用温度预设行
        String[] presetLabels = {"室温25°", "水浴60°", "回流85°", "油浴140°", "高温200°"};
        double[] presetTemps = {25.0, 60.0, 85.0, 140.0, 200.0};
        for (int i = 0; i < presetLabels.length; i++) {
            double target = presetTemps[i];
            addRenderableWidget(Button.builder(Component.literal(presetLabels[i]), btn ->
                    sendAction(Action.SET_TARGET_TEMP_C, target)
            ).bounds(x + 12 + i * 45, y + 101, 43, 18).build());
        }

        // 电源与磁力搅拌控制行
        powerBtn = addRenderableWidget(Button.builder(Component.literal("电源: 关"), btn ->
                sendAction(Action.TOGGLE_POWER, 0)
        ).bounds(x + 12, y + 124, 74, 20).build());

        stirBtn = addRenderableWidget(Button.builder(Component.literal("搅拌: 开"), btn ->
                sendAction(Action.TOGGLE_STIRRING, 0)
        ).bounds(x + 90, y + 124, 72, 20).build());

        rpmBtn = addRenderableWidget(Button.builder(Component.literal("600 RPM"), btn ->
                sendAction(Action.CYCLE_STIR_RPM, 0)
        ).bounds(x + 166, y + 124, 70, 20).build());

        // 跳转上方烧瓶调试界面按钮
        openFlaskBtn = addRenderableWidget(Button.builder(Component.literal("烧瓶调试"), btn ->
                sendAction(Action.OPEN_ABOVE_FLASK, 0)
        ).bounds(x + 174, y + 160, 58, 20).build());

        refreshButtonStates();
    }

    private void sendAction(Action action, double value) {
        ModNetwork.sendToServer(new HeatingMantleControlPacket(menu.getBlockPos(), action, value));
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        refreshButtonStates();
    }

    private void refreshButtonStates() {
        HeatingMantleBlockEntity mantle = menu.getBlockEntity();
        if (mantle != null) {
            powerBtn.setMessage(Component.literal(mantle.isPowerOn() ? "加热: 开启" : "加热: 关闭"));
            stirBtn.setMessage(Component.literal(mantle.isStirring() ? "搅拌: 开启" : "搅拌: 关闭"));
            rpmBtn.setMessage(Component.literal(mantle.getStirRpm() + " RPM"));
        }
        openFlaskBtn.active = getAboveFlask() != null;
    }

    private ReactionFlaskBlockEntity getAboveFlask() {
        Level level = Minecraft.getInstance().level;
        if (level != null && level.getBlockEntity(menu.getBlockPos().above()) instanceof ReactionFlaskBlockEntity flask) {
            return flask;
        }
        return null;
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

        // 外框与深色实验仪器面板
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF3E5066);
        g.fill(x, y, x + w, y + h, 0xFF171D26);

        // 顶栏
        g.fill(x, y, x + w, y + 22, 0xFF232D3B);
        g.fill(x, y + 22, x + w, y + 23, 0xFF3A4B63);

        // 数显温控 LCD 区域
        g.fill(x + 12, y + 28, x + w - 12, y + 72, 0xFF0D131B);
        g.renderOutline(x + 12, y + 28, w - 24, 44, 0xFF33475E);

        // 上方烧瓶状态区
        g.fill(x + 12, y + 150, x + w - 12, y + h - 10, 0xFF111720);
        g.renderOutline(x + 12, y + 150, w - 24, h - 160, 0xFF2E3D52);

        HeatingMantleBlockEntity mantle = menu.getBlockEntity();
        if (mantle == null) return;

        // 温度进度条 (25°C ~ 350°C)
        int barX = x + 20;
        int barY = y + 58;
        int barW = w - 40;
        int barH = 7;
        g.fill(barX, barY, barX + barW, barY + barH, 0xFF1E2936);

        double ratio = Math.max(0.0, Math.min(1.0,
                (mantle.getTargetTempC() - HeatingMantleBlockEntity.MIN_TEMP_C)
                        / (HeatingMantleBlockEntity.MAX_TEMP_C - HeatingMantleBlockEntity.MIN_TEMP_C)));
        int fillW = (int) Math.round(barW * ratio);
        int barColor = !mantle.isPowerOn()
                ? 0xFF4A5B70
                : (mantle.getTargetTempC() < 90 ? 0xFF3CB371 : (mantle.getTargetTempC() < 160 ? 0xFFF5A623 : 0xFFE84A3C));
        if (fillW > 0) {
            g.fill(barX, barY, barX + fillW, barY + barH, barColor);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        HeatingMantleBlockEntity mantle = menu.getBlockEntity();
        g.drawString(font, "磁力控温电热套 · 控制台", 12, 7, 0xFFE6F0FA, false);

        if (mantle != null) {
            boolean on = mantle.isPowerOn();
            String badge = on ? "● 加热中" : "○ 待机";
            int badgeColor = on ? 0xFFFF8844 : 0xFF8C9BB0;
            g.drawString(font, badge, imageWidth - font.width(badge) - 12, 7, badgeColor, false);

            double targetC = mantle.getTargetTempC();
            double targetK = targetC + 273.15;
            String tempStr = String.format("设定: %.0f°C (%.1f K)", targetC, targetK);
            g.drawString(font, tempStr, 20, 34, on ? 0xFFFFC15E : 0xFFAAB8C9, false);

            String stirStr = mantle.isStirring()
                    ? String.format("搅拌: %d RPM", mantle.getStirRpm())
                    : "搅拌: 停止";
            g.drawString(font, stirStr, imageWidth - font.width(stirStr) - 20, 34,
                    mantle.isStirring() ? 0xFF66D9FF : 0xFF7B8A9E, false);

            String rangeHint = "温区 25°C ~ 350°C";
            g.drawString(font, rangeHint, 20, 46, 0xFF6D7F96, false);
        }

        // 上方烧瓶联动遥测信息
        ReactionFlaskBlockEntity flask = getAboveFlask();
        if (flask != null) {
            double flaskC = flask.getMixture().getTemperatureK() - 273.15;
            double totalMol = flask.getMixture().getTotalMoles();
            g.drawString(font,
                    String.format("上方烧瓶: %.1f°C | %.2f mol", flaskC, totalMol),
                    18, 156, 0xFFB8E994, false);

            String rxn = flask.getActiveReactionName();
            if (rxn != null && !rxn.isBlank()) {
                g.drawString(font, "反应: " + trimText(rxn, 148), 18, 170, 0xFFE8A4FF, false);
            } else if (flask.hasDistillate()) {
                g.drawString(font, String.format("直形冷凝管已收集馏分 %.2f mol", flask.getDistillate().getTotalMoles()), 18, 170, 0xFF7CFF8B, false);
            } else if (mantle != null && mantle.isStirring() && !flask.hasStirBar()) {
                g.drawString(font, "提示: 烧瓶未放入磁力搅拌子", 18, 170, 0xFFFFC15E, false);
            } else if (flask.hasCondenser()) {
                g.drawString(font, "冷凝: " + flask.getCondenserType().getNameZh() + " (" + flask.getCondenserType().getRoleBadge() + ")", 18, 170, 0xFF66D9FF, false);
            } else if (flask.hasStirBar()) {
                g.drawString(font, "已装: " + flask.getStirBarShape().getNameZh(), 18, 170, 0xFF66D9FF, false);
            } else {
                g.drawString(font, "状态: 无正在进行的反应", 18, 170, 0xFF8E9FB3, false);
            }
        } else {
            g.drawString(font, "上方未放置圆底烧瓶", 18, 158, 0xFF8C9BB0, false);
            g.drawString(font, "将烧瓶放上后将自动嵌合入加热碗", 18, 171, 0xFF63748A, false);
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
