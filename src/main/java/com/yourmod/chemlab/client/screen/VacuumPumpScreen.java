package com.yourmod.chemlab.client.screen;

import com.yourmod.chemlab.block.entity.VacuumPumpBlockEntity;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.menu.VacuumPumpMenu;
import com.yourmod.chemlab.network.ModNetwork;
import com.yourmod.chemlab.network.VacuumPumpControlPacket;
import com.yourmod.chemlab.network.VacuumPumpControlPacket.Action;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * 循环水式多用真空泵（SHZ-D III）拟真双功能控制台 UI：
 * - 左侧：动态圆形机械指针真空表（-0.10 ~ 0.00 MPa）+ 绝压/表压数显
 * - 右侧：循环冷水箱动态水流波纹监测 + 真空/水冷双路管路计数
 * - 下方：4 档真空度预设 + 主电源开关 + 胶皮管接法提示
 */
public class VacuumPumpScreen extends AbstractContainerScreen<VacuumPumpMenu> {
    private Button powerBtn;
    private final Button[] levelButtons = new Button[4];

    public VacuumPumpScreen(VacuumPumpMenu menu, Inventory playerInv, Component title) {
        super(menu, playerInv, title);
        this.imageWidth = 268;
        this.imageHeight = 216;
    }

    @Override
    protected void init() {
        super.init();
        int x = this.leftPos;
        int y = this.topPos;

        String[] shortLabels = {"40 kPa", "15 kPa", "5.0 kPa", "2.5 kPa"};
        for (int i = 0; i < shortLabels.length; i++) {
            int lv = i;
            levelButtons[i] = addRenderableWidget(Button.builder(Component.literal(shortLabels[i]), btn ->
                    ModNetwork.sendToServer(new VacuumPumpControlPacket(menu.getBlockPos(), Action.SET_LEVEL, lv))
            ).bounds(x + 12 + i * 62, y + 114, 58, 19).build());
        }

        powerBtn = addRenderableWidget(Button.builder(Component.literal("循环水真空泵: 已停机（点击启动）"), btn ->
                ModNetwork.sendToServer(new VacuumPumpControlPacket(menu.getBlockPos(), Action.TOGGLE_POWER, 0))
        ).bounds(x + 12, y + 138, 244, 20).build());

        refreshButtonStates();
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        refreshButtonStates();
    }

    private void refreshButtonStates() {
        VacuumPumpBlockEntity pump = menu.getBlockEntity();
        if (pump == null) return;
        boolean on = pump.isPowerOn();
        int curLv = pump.getVacuumLevel();
        powerBtn.setMessage(Component.literal(
                on ? "● 电源运行中：抽真空 + 循环水供流（点击停机）"
                        : "○ 电源已关闭（点击启动真空泵与循环水泵）"
        ));
        String[] shortLabels = {"40 kPa", "15 kPa", "5.0 kPa", "2.5 kPa"};
        for (int i = 0; i < levelButtons.length; i++) {
            if (levelButtons[i] != null) {
                levelButtons[i].setMessage(Component.literal(i == curLv ? ("[" + shortLabels[i] + "]") : shortLabels[i]));
            }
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
        int x = this.leftPos, y = this.topPos, w = this.imageWidth, h = this.imageHeight;
        // 工业实验室金属外壳 + 标题栏
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF3E526A);
        g.fill(x, y, x + w, y + h, 0xFF141C25);
        g.fill(x, y, x + w, y + 22, 0xFF1F2B3A);
        g.fill(x, y + 22, x + w, y + 23, 0xFF3A4E66);

        // 左侧面板：模拟指针真空表 + 数字压强
        int lx = x + 12, ly = y + 28, lw = 122, lh = 80;
        g.fill(lx, ly, lx + lw, ly + lh, 0xFF0C131B);
        g.renderOutline(lx, ly, lw, lh, 0xFF31465E);

        // 右侧面板：循环冷水箱状态与水流波纹
        int rx = x + 140, ry = y + 28, rw = 116, rh = 80;
        g.fill(rx, ry, rx + rw, ry + rh, 0xFF0C131B);
        g.renderOutline(rx, ry, rw, rh, 0xFF31465E);

        // 底部管路连接状态区
        g.fill(x + 12, y + 163, x + w - 12, y + h - 9, 0xFF0F161F);
        g.renderOutline(x + 12, y + 163, w - 24, h - 172, 0xFF2B3D52);

        VacuumPumpBlockEntity pump = menu.getBlockEntity();
        if (pump == null) return;

        boolean on = pump.isPowerOn();
        double vacRatio = 1.0 - (pump.getTargetPressurePa() / Mixture.ATM_PRESSURE_PA);
        vacRatio = Math.max(0.0, Math.min(1.0, vacRatio));

        // 1. 绘制左侧圆形指针真空表
        int cx = lx + 30;
        int cy = ly + 36;
        int r = 22;
        drawFilledCircle(g, cx, cy, r + 2, 0xFF495E75);
        drawFilledCircle(g, cx, cy, r, 0xFF101923);
        // 刻度点（从左下 -210° 到右下 +30°）
        for (int i = 0; i <= 10; i++) {
            double ang = Math.toRadians(150.0 + i * 24.0);
            int tx = cx + (int) Math.round(Math.cos(ang) * (r - 3));
            int ty = cy + (int) Math.round(Math.sin(ang) * (r - 3));
            int tickCol = i >= 8 ? 0xFF46E3FF : (i >= 5 ? 0xFF7CFF8B : 0xFF8C9BB0);
            g.fill(tx, ty, tx + 2, ty + 2, tickCol);
        }
        // 动态红色表针（运行时指向目标真空度，停机指 0 MPa）
        double needleRatio = on ? vacRatio : 0.0;
        double needleAng = Math.toRadians(150.0 + needleRatio * 240.0);
        int nx = cx + (int) Math.round(Math.cos(needleAng) * (r - 5));
        int ny = cy + (int) Math.round(Math.sin(needleAng) * (r - 5));
        drawLine(g, cx, cy, nx, ny, on ? 0xFFFF5E5E : 0xFF7A8899);
        g.fill(cx - 2, cy - 2, cx + 2, cy + 2, 0xFFD9E6F2);

        // 左侧底部真空度进度条
        int barX = lx + 6, barY = ly + lh - 11, barW = lw - 12, barH = 5;
        g.fill(barX, barY, barX + barW, barY + barH, 0xFF1B2734);
        int fill = (int) Math.round(barW * vacRatio);
        if (fill > 0) {
            g.fill(barX, barY, barX + fill, barY + barH, on ? 0xFF38D4E8 : 0xFF47586B);
        }

        // 2. 绘制右侧循环冷水箱液位与流动波纹
        int tx = rx + 8, ty = ry + 18, tw = rw - 16, th = 36;
        g.fill(tx, ty, tx + tw, ty + th, 0xFF0A141F);
        g.renderOutline(tx, ty, tw, th, 0xFF3E6182);
        int waterTop = ty + 8;
        int waterColor = on ? 0xCC2CA9E0 : 0xAA245C7A;
        g.fill(tx + 1, waterTop, tx + tw - 1, ty + th - 1, waterColor);
        // 动态流动波纹条（开机流动，停机静止）
        long tick = System.currentTimeMillis() / 90L;
        int shift = on ? (int) (tick % 16) : 0;
        for (int wx = tx + 2 + shift; wx < tx + tw - 6; wx += 16) {
            g.fill(wx, waterTop + 4, Math.min(tx + tw - 2, wx + 8), waterTop + 6, on ? 0xCC9BEFFF : 0x667FA8C4);
        }
        for (int wx = tx + 2 + ((shift + 8) % 16); wx < tx + tw - 6; wx += 16) {
            g.fill(wx, waterTop + 13, Math.min(tx + tw - 2, wx + 7), waterTop + 15, on ? 0xAA7CE5FF : 0x556D95B0);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        VacuumPumpBlockEntity pump = menu.getBlockEntity();
        g.drawString(font, "SHZ-D(III) 循环水式多用真空泵", 10, 7, 0xFFE6F0FA, false);
        if (pump == null) return;

        boolean on = pump.isPowerOn();
        String badge = on ? "● 双路运行中" : "○ 待机";
        g.drawString(font, badge, imageWidth - font.width(badge) - 10, 7,
                on ? 0xFF5CE1E6 : 0xFF8C9BB0, false);

        // 左侧表盘旁数字读数
        double kPa = pump.getTargetPressurePa() / 1000.0;
        double gaugeMpa = pump.getGaugeMpa();
        g.drawString(font, "绝压", 72, 34, 0xFF7D92AA, false);
        g.drawString(font, String.format("%.1fkPa", kPa), 72, 45, on ? 0xFF66E3FF : 0xFFAAB8C9, false);
        g.drawString(font, "表压", 72, 58, 0xFF7D92AA, false);
        g.drawString(font, String.format("%.3fM", gaugeMpa), 72, 69, on ? 0xFF7CFF8B : 0xFF7B8A9E, false);
        g.drawString(font, "档:" + (pump.getVacuumLevel() + 1) + "/4", 18, 86, 0xFF8EA5BD, false);

        // 右侧循环冷水箱文字
        g.drawString(font, "循环冷却水箱", 148, 33, 0xFF9CD8F5, false);
        String waterState = on ? "● 循环水供流中" : "○ 水泵未启动";
        g.drawString(font, waterState, 148, 87, on ? 0xFF5CE1E6 : 0xFFFFC15E, false);
        g.drawString(font, "水冷接入: " + pump.getLinkedCoolingTargetCount() + " 台", 148, 97, 0xFFA9C4DC, false);

        // 底部双路管路汇总与操作指引
        int linkedVac = pump.getLinkedTargetCount();
        int linkedCool = pump.getLinkedCoolingTargetCount();
        if (linkedVac > 0 || linkedCool > 0) {
            g.drawString(font, String.format("已接管路 -> 抽真空: %d 台 | 循环水冷: %d 台", linkedVac, linkedCool),
                    18, 170, 0xFF7CFF8B, false);
            g.drawString(font, on ? "双路同步运行：负压抽气与冷凝管水冷已生效"
                            : "点击上方电源按钮即可同步开启抽真空与循环冷却水",
                    18, 184, on ? 0xFF66E3FF : 0xFFFFC15E, false);
        } else {
            g.drawString(font, "胶皮管连法: 点本泵1次=真空口 | 连点2次=循环水口",
                    18, 170, 0xFFFFD166, false);
            g.drawString(font, "对同一台烧瓶/旋蒸连2根管可自动补齐真空+循环水",
                    18, 184, 0xFF7D94AC, false);
        }
    }

    private static void drawFilledCircle(GuiGraphics g, int cx, int cy, int r, int color) {
        int r2 = r * r;
        for (int dy = -r; dy <= r; dy++) {
            int dx = (int) Math.floor(Math.sqrt(Math.max(0, r2 - dy * dy)));
            g.fill(cx - dx, cy + dy, cx + dx + 1, cy + dy + 1, color);
        }
    }

    private static void drawLine(GuiGraphics g, int x0, int y0, int x1, int y1, int color) {
        int dx = Math.abs(x1 - x0), dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1;
        int err = dx - dy;
        while (true) {
            g.fill(x0, y0, x0 + 2, y0 + 2, color);
            if (x0 == x1 && y0 == y1) break;
            int e2 = 2 * err;
            if (e2 > -dy) { err -= dy; x0 += sx; }
            if (e2 < dx) { err += dx; y0 += sy; }
        }
    }
}
