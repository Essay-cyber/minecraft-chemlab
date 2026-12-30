package com.yourmod.chemlab.client.screen;

import com.yourmod.chemlab.block.entity.LabHazardSignBlockEntity;
import com.yourmod.chemlab.core.model.HazardSignType;
import com.yourmod.chemlab.network.LabHazardSignPacket;
import com.yourmod.chemlab.network.ModNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;

/**
 * 实验室国标警示标志 4×5 可视化选择界面（20 种高清危险标志一键点选切换）
 */
public class LabHazardSignScreen extends Screen {
    private static final int PANEL_W = 316;
    private static final int PANEL_H = 258;
    private static final int COLS = 5;
    private static final int CELL_W = 58;
    private static final int CELL_H = 48;
    private static final int GAP = 3;

    private final BlockPos blockPos;
    private HazardSignType selected = HazardSignType.FLAMMABLE_LIQUID;
    private int leftPos, topPos;

    public LabHazardSignScreen(BlockPos pos) {
        super(Component.literal("实验室安全警示标志选择"));
        this.blockPos = pos;
    }

    @Override
    protected void init() {
        super.init();
        this.leftPos = (this.width - PANEL_W) / 2;
        this.topPos = (this.height - PANEL_H) / 2;

        Level level = Minecraft.getInstance().level;
        if (level != null && level.getBlockEntity(blockPos) instanceof LabHazardSignBlockEntity be) {
            this.selected = be.getSignType();
        }

        addRenderableWidget(Button.builder(Component.literal("关闭"), btn -> onClose())
                .bounds(leftPos + PANEL_W - 60, topPos + PANEL_H - 24, 50, 18).build());
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            HazardSignType[] all = HazardSignType.values();
            int startX = leftPos + 8;
            int startY = topPos + 28;
            for (int i = 0; i < all.length; i++) {
                int col = i % COLS;
                int row = i / COLS;
                int cx = startX + col * (CELL_W + GAP);
                int cy = startY + row * (CELL_H + GAP);
                if (mouseX >= cx && mouseX <= cx + CELL_W && mouseY >= cy && mouseY <= cy + CELL_H) {
                    this.selected = all[i];
                    ModNetwork.sendToServer(new LabHazardSignPacket(blockPos, selected.getId()));
                    onClose();
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        int x = leftPos, y = topPos;

        // 蓝白实验面板底板
        g.fill(x - 1, y - 1, x + PANEL_W + 1, y + PANEL_H + 1, 0xFF3E5066);
        g.fill(x, y, x + PANEL_W, y + PANEL_H, 0xFF161E28);
        g.fill(x, y, x + PANEL_W, y + 22, 0xFF14427A);
        g.drawString(font, "实验室安全警示标志 · 20 种国标图标选择", x + 10, y + 7, 0xFFFFFFFF, false);

        HazardSignType[] all = HazardSignType.values();
        int startX = x + 8;
        int startY = y + 28;
        for (int i = 0; i < all.length; i++) {
            HazardSignType type = all[i];
            int col = i % COLS;
            int row = i / COLS;
            int cx = startX + col * (CELL_W + GAP);
            int cy = startY + row * (CELL_H + GAP);
            boolean hovered = mouseX >= cx && mouseX <= cx + CELL_W && mouseY >= cy && mouseY <= cy + CELL_H;
            boolean isSel = (type == selected);

            g.fill(cx, cy, cx + CELL_W, cy + CELL_H, isSel ? 0xFF284363 : (hovered ? 0xFF233245 : 0xFFEDF4FA));
            int border = isSel ? 0xFFFFD54F : (hovered ? 0xFF5CE1E6 : 0xFF5A7391);
            g.renderOutline(cx, cy, CELL_W, CELL_H, border);

            // 高清 64x64 图标缩略预览 (28x28)
            g.blit(type.getTexture(), cx + (CELL_W - 28) / 2, cy + 4, 0, 0, 28, 28, 28, 28);

            // 下方中文标签
            String label = type.getNameZh();
            int lw = font.width(label);
            int textColor = (isSel || hovered) ? 0xFFFFFFFF : 0xFF1A2530;
            g.pose().pushPose();
            g.pose().translate(cx + CELL_W * 0.5f, cy + 36.0f, 0);
            float sc = lw > 52 ? 0.72f : 0.82f;
            g.pose().scale(sc, sc, 1.0f);
            g.drawString(font, label, Math.round(-lw * 0.5f), 0, textColor, false);
            g.pose().popPose();
        }

        g.drawString(font, "左键点击任意警示图标立即上墙（潜行右键牌子亦可快速切换）", x + 10, y + PANEL_H - 19, 0xFF8CA4BE, false);
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
