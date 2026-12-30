package com.yourmod.chemlab.client.screen;

import com.yourmod.chemlab.menu.LabStorageMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * 实验室家具统一深色科技风储物界面（实验台抽屉 / 双层试剂架 / 玻璃门试剂柜）
 */
public class LabStorageScreen extends AbstractContainerScreen<LabStorageMenu> {
    private final int rows;

    public LabStorageScreen(LabStorageMenu menu, Inventory playerInv, Component title) {
        super(menu, playerInv, title);
        this.rows = menu.getRows();
        this.imageWidth = 176;
        this.imageHeight = 22 + this.rows * 18 + 14 + 82;
        this.titleLabelX = 8;
        this.titleLabelY = 7;
        this.inventoryLabelX = 8;
        this.inventoryLabelY = 22 + this.rows * 18 + 3;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        super.render(g, mouseX, mouseY, partialTick);
        renderTooltip(g, mouseX, mouseY);
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        int x = leftPos, y = topPos, w = imageWidth, h = imageHeight;

        // 外框与底色
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF3E5066);
        g.fill(x, y, x + w, y + h, 0xFF171D26);
        g.fill(x, y, x + w, y + 18, 0xFF232D3B);
        g.fill(x, y + 18, x + w, y + 19, 0xFF3A4B63);

        // 容器槽位格
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < 9; c++) {
                drawSlotBox(g, x + 7 + c * 18, y + 21 + r * 18);
            }
        }

        // 玩家背包槽位格
        int invTop = y + 21 + rows * 18 + 14;
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 9; c++) {
                drawSlotBox(g, x + 7 + c * 18, invTop + r * 18);
            }
        }
        int hotbarTop = invTop + 58;
        for (int c = 0; c < 9; c++) {
            drawSlotBox(g, x + 7 + c * 18, hotbarTop);
        }
    }

    private static void drawSlotBox(GuiGraphics g, int sx, int sy) {
        g.fill(sx, sy, sx + 18, sy + 18, 0xFF0E141C);
        g.renderOutline(sx, sy, 18, 18, 0xFF2E3F54);
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        g.drawString(font, this.title, this.titleLabelX, this.titleLabelY, 0xFFE6F0FA, false);
        g.drawString(font, this.playerInventoryTitle, this.inventoryLabelX, this.inventoryLabelY, 0xFF9BB0C6, false);
    }
}
