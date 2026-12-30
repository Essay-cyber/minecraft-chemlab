package com.yourmod.chemlab.client.screen;

import com.yourmod.chemlab.block.entity.LabInfoBoardBlockEntity;
import com.yourmod.chemlab.core.model.HazardSignType;
import com.yourmod.chemlab.network.LabInfoBoardPacket;
import com.yourmod.chemlab.network.ModNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;

/**
 * 实验室安全信息卡全字段可视化编辑界面：
 * 支持自定义实验室名称、类别、风险等级、负责人、手机、应急电话、注意事项、灭火要点多选与 4 枚重点警示图标
 */
public class LabInfoBoardScreen extends Screen {
    private static final int PANEL_W = 336;
    private static final int PANEL_H = 246;

    private final BlockPos blockPos;
    private int leftPos, topPos;

    private EditBox labNameBox;
    private EditBox categoryBox;
    private EditBox leaderBox;
    private EditBox phoneBox;
    private EditBox emergencyBox;
    private EditBox notesBox;

    private Button riskBtn;
    private final Button[] extinguishBtns = new Button[5];

    private int riskGrade = 1;
    private int extinguishMask = 0b10101;
    private final int[] hazardSlots = {2, 14, 9, 11};
    private boolean initializedFromBe = false;

    public LabInfoBoardScreen(BlockPos pos) {
        super(Component.literal("实验室安全信息卡编辑器"));
        this.blockPos = pos;
    }

    @Override
    protected void init() {
        super.init();
        this.leftPos = (this.width - PANEL_W) / 2;
        this.topPos = (this.height - PANEL_H) / 2;

        String initName = labNameBox != null ? labNameBox.getValue() : "有机合成化学实验室";
        String initCat = categoryBox != null ? categoryBox.getValue() : "有机化学实验室";
        String initLeader = leaderBox != null ? leaderBox.getValue() : "待填写";
        String initPhone = phoneBox != null ? phoneBox.getValue() : "119 / 120";
        String initEmerg = emergencyBox != null ? emergencyBox.getValue() : "校内火警: 119  急救: 120";
        String initNotes = notesBox != null ? notesBox.getValue() : "进入请佩戴护目镜与实验服，危险反应须在通风橱内操作";

        if (!initializedFromBe) {
            Level level = Minecraft.getInstance().level;
            if (level != null && level.getBlockEntity(blockPos) instanceof LabInfoBoardBlockEntity be) {
                initName = be.getLabName();
                initCat = be.getLabCategory();
                this.riskGrade = be.getRiskGrade();
                initLeader = be.getLeaderName();
                initPhone = be.getPhone();
                initEmerg = be.getEmergencyPhone();
                initNotes = be.getNotes();
                this.extinguishMask = be.getExtinguishMask();
                int[] loaded = be.getHazardSlots();
                System.arraycopy(loaded, 0, this.hazardSlots, 0, Math.min(4, loaded.length));
            }
            initializedFromBe = true;
        }

        int x = leftPos;
        int y = topPos;

        // 1. 实验室名称
        labNameBox = createBox(x + 68, y + 30, 256, 16, 36, initName);

        // 2. 实验室类别 & 风险等级
        categoryBox = createBox(x + 68, y + 52, 108, 16, 24, initCat);
        riskBtn = addRenderableWidget(Button.builder(Component.literal(LabInfoBoardBlockEntity.RISK_GRADES[riskGrade]), btn -> {
            riskGrade = (riskGrade + 1) % LabInfoBoardBlockEntity.RISK_GRADES.length;
            riskBtn.setMessage(Component.literal(LabInfoBoardBlockEntity.RISK_GRADES[riskGrade]));
        }).bounds(x + 214, y + 51, 110, 18).build());

        // 3. 安全负责人 & 联系电话
        leaderBox = createBox(x + 68, y + 74, 108, 16, 24, initLeader);
        phoneBox = createBox(x + 214, y + 74, 110, 16, 24, initPhone);

        // 4. 校内应急电话
        emergencyBox = createBox(x + 68, y + 96, 256, 16, 40, initEmerg);

        // 5. 灭火要点 5 项多选复选按钮
        int bx = x + 68;
        int[] widths = {50, 50, 38, 44, 52};
        for (int i = 0; i < 5; i++) {
            int idx = i;
            extinguishBtns[i] = addRenderableWidget(Button.builder(Component.literal(extLabel(idx)), btn -> {
                extinguishMask ^= (1 << idx);
                extinguishBtns[idx].setMessage(Component.literal(extLabel(idx)));
            }).bounds(bx, y + 118, widths[i], 17).build());
            bx += widths[i] + 3;
        }

        // 6. 注意事项
        notesBox = createBox(x + 68, y + 141, 256, 16, 64, initNotes);

        // 7. 底部保存与取消
        addRenderableWidget(Button.builder(Component.literal("保存并同步上墙"), btn -> {
            ModNetwork.sendToServer(new LabInfoBoardPacket(
                    blockPos,
                    labNameBox.getValue(),
                    categoryBox.getValue(),
                    riskGrade,
                    leaderBox.getValue(),
                    phoneBox.getValue(),
                    emergencyBox.getValue(),
                    notesBox.getValue(),
                    extinguishMask,
                    hazardSlots.clone()
            ));
            onClose();
        }).bounds(x + 12, y + PANEL_H - 25, 198, 19).build());

        addRenderableWidget(Button.builder(Component.literal("取消"), btn -> onClose())
                .bounds(x + 218, y + PANEL_H - 25, 106, 19).build());

        setInitialFocus(labNameBox);
    }

    @Override
    public void tick() {
        super.tick();
        if (labNameBox != null) labNameBox.tick();
        if (categoryBox != null) categoryBox.tick();
        if (leaderBox != null) leaderBox.tick();
        if (phoneBox != null) phoneBox.tick();
        if (emergencyBox != null) emergencyBox.tick();
        if (notesBox != null) notesBox.tick();
    }

    private EditBox createBox(int x, int y, int w, int h, int maxLen, String initial) {
        EditBox box = new EditBox(font, x, y, w, h, Component.empty());
        box.setMaxLength(maxLen);
        box.setValue(initial != null ? initial : "");
        addRenderableWidget(box);
        return box;
    }

    private String extLabel(int idx) {
        boolean on = (extinguishMask & (1 << idx)) != 0;
        return (on ? "■" : "□") + LabInfoBoardBlockEntity.EXTINGUISH_LABELS[idx];
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        // 点击 4 个重点警示图标预览槽：左键切换下一个图标，右键清空该槽位
        int slotY = topPos + 165;
        int totalIcons = HazardSignType.values().length;
        for (int i = 0; i < 4; i++) {
            int sx = leftPos + 68 + i * 64;
            if (mouseX >= sx && mouseX <= sx + 58 && mouseY >= slotY && mouseY <= slotY + 46) {
                if (button == 1) {
                    hazardSlots[i] = -1;
                } else if (button == 0) {
                    hazardSlots[i] = (hazardSlots[i] + 1) >= totalIcons ? -1 : (hazardSlots[i] + 1);
                }
                setFocused(null);
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        int x = leftPos, y = topPos;

        g.fill(x - 1, y - 1, x + PANEL_W + 1, y + PANEL_H + 1, 0xFF3E5066);
        g.fill(x, y, x + PANEL_W, y + PANEL_H, 0xFF161E28);
        g.fill(x, y, x + PANEL_W, y + 22, 0xFF14427A);
        g.drawString(font, "实验室安全信息卡 · 自定义内容编辑", x + 10, y + 7, 0xFFFFFFFF, false);

        g.drawString(font, "实验室名称:", x + 10, y + 34, 0xFFD2E4F6, false);
        g.drawString(font, "实验室类别:", x + 10, y + 56, 0xFFD2E4F6, false);
        g.drawString(font, "等级:", x + 184, y + 56, 0xFFD2E4F6, false);
        g.drawString(font, "安全负责人:", x + 10, y + 78, 0xFFD2E4F6, false);
        g.drawString(font, "电话:", x + 184, y + 78, 0xFFD2E4F6, false);
        g.drawString(font, "应急电话:", x + 10, y + 100, 0xFFD2E4F6, false);
        g.drawString(font, "灭火要点:", x + 10, y + 123, 0xFFD2E4F6, false);
        g.drawString(font, "注意事项:", x + 10, y + 145, 0xFFD2E4F6, false);
        g.drawString(font, "重点警示:", x + 10, y + 174, 0xFFD2E4F6, false);
        g.drawString(font, "(左键切换", x + 10, y + 187, 0xFF7B93AC, false);
        g.drawString(font, " 右键清空)", x + 10, y + 198, 0xFF7B93AC, false);

        // 渲染 4 个重点警示槽高清图标预览
        int slotY = y + 165;
        for (int i = 0; i < 4; i++) {
            int sx = x + 68 + i * 64;
            boolean hover = mouseX >= sx && mouseX <= sx + 58 && mouseY >= slotY && mouseY <= slotY + 46;
            g.fill(sx, slotY, sx + 58, slotY + 46, hover ? 0xFF283A50 : 0xFFEDF4FA);
            g.renderOutline(sx, slotY, 58, 46, hover ? 0xFF5CE1E6 : 0xFF54708F);
            int ord = hazardSlots[i];
            if (ord >= 0 && ord < HazardSignType.values().length) {
                HazardSignType sign = HazardSignType.values()[ord];
                g.blit(sign.getTexture(), sx + 16, slotY + 4, 0, 0, 26, 26, 26, 26);
                String name = sign.getNameZh();
                int nw = font.width(name);
                g.pose().pushPose();
                g.pose().translate(sx + 29f, slotY + 34f, 0);
                float sc = nw > 50 ? 0.72f : 0.80f;
                g.pose().scale(sc, sc, 1f);
                g.drawString(font, name, Math.round(-nw * 0.5f), 0, hover ? 0xFFFFFFFF : 0xFF1A2530, false);
                g.pose().popPose();
            } else {
                g.drawCenteredString(font, "(空槽)", sx + 29, slotY + 19, hover ? 0xFFD8EEFF : 0xFF6B7D92);
            }
        }

        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
