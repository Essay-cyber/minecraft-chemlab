package com.yourmod.chemlab.client.screen;

import com.yourmod.chemlab.block.*;
import com.yourmod.chemlab.block.entity.*;
import com.yourmod.chemlab.core.chemistry.ChemAnalyticsHelper;
import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.ILabHeatSource;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.TestTubeItem;
import com.yourmod.chemlab.item.tooltip.MoleculeTooltipComponent;
import com.yourmod.chemlab.menu.LabInstrumentMenu;
import com.yourmod.chemlab.network.LabInstrumentControlPacket;
import com.yourmod.chemlab.network.LabInstrumentControlPacket.Action;
import com.yourmod.chemlab.network.ModNetwork;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 实验室全仪器通用数显控制面板 UI：
 * - 深度定制温控仪器（加热磁力搅拌器、恒温水浴锅、油/沙浴锅、冰水浴、酒精灯、高温马弗炉、真空干燥箱）的精密调温与预设面板
 * - 覆盖接收瓶、冷阱、旋片油泵、Schlenk 双排管、层析柱、索氏提取器、升华装置、干燥器、试管架、研钵、坩埚及全部桌面/分析仪器
 * - 含混合物的仪器均支持鼠标悬停实时 2D 有机分子键线式结构预览
 */
public class LabInstrumentScreen extends AbstractContainerScreen<LabInstrumentMenu> {
    private Button powerBtn;
    private Button modeBtn;
    private Button stirBtn;
    private Button rpmBtn;
    private Button primaryBtn;
    private Button clearBtn;
    private Button openAboveBtn;
    private final List<Button> stageButtons = new ArrayList<>();
    private final List<HoverEntry> hoverEntries = new ArrayList<>();

    private record HoverEntry(int x0, int y0, int x1, int y1, String smiles, double moles) {}

    public LabInstrumentScreen(LabInstrumentMenu menu, Inventory playerInv, Component title) {
        super(menu, playerInv, title);
        this.imageWidth = 256;
        this.imageHeight = 206;
    }

    @Override
    protected void init() {
        super.init();
        powerBtn = null;
        modeBtn = null;
        stirBtn = null;
        rpmBtn = null;
        primaryBtn = null;
        clearBtn = null;
        openAboveBtn = null;
        stageButtons.clear();

        int x = this.leftPos;
        int y = this.topPos;
        BlockEntity be = menu.getBlockEntity();
        Block block = menu.getBlock();

        if (be instanceof LabHeaterBlockEntity heater) {
            initLabHeaterButtons(x, y, heater);
        } else if (be instanceof IceBathBlockEntity) {
            String[] labels = {"冰水 0°C", "冰盐 -15°C", "干冰 -78°C", "液氮 -196°C"};
            for (int i = 0; i < 4; i++) {
                int idx = i;
                Button b = addRenderableWidget(Button.builder(Component.literal(labels[i]), btn ->
                        sendAction(Action.SET_STAGE, idx)
                ).bounds(x + 12 + (i % 2) * 118, y + 80 + (i / 2) * 24, 114, 20).build());
                stageButtons.add(b);
            }
            powerBtn = addRenderableWidget(Button.builder(Component.literal("冷媒: 启用"), btn ->
                    sendAction(Action.TOGGLE_POWER, 0)
            ).bounds(x + 12, y + 132, 114, 20).build());
            openAboveBtn = addRenderableWidget(Button.builder(Component.literal("上方容器"), btn ->
                    sendAction(Action.OPEN_ABOVE_FLASK, 0)
            ).bounds(x + 178, y + 168, 64, 20).build());
        } else if (be instanceof DryIceAcetoneBathBlockEntity) {
            String[] labels = {"丙酮 -78°C", "乙腈 -41°C", "乙醇 -20°C"};
            for (int i = 0; i < 3; i++) {
                int idx = i;
                Button b = addRenderableWidget(Button.builder(Component.literal(labels[i]), btn ->
                        sendAction(Action.SET_STAGE, idx)
                ).bounds(x + 12 + i * 79, y + 78, 76, 18).build());
                stageButtons.add(b);
            }
            powerBtn = addRenderableWidget(Button.builder(Component.literal("深冷: 开启"), btn ->
                    sendAction(Action.TOGGLE_POWER, 0)
            ).bounds(x + 12, y + 101, 74, 20).build());
            primaryBtn = addRenderableWidget(Button.builder(Component.literal("补满丙酮干冰"), btn ->
                    sendAction(Action.PRIMARY_ACTION, 0)
            ).bounds(x + 90, y + 101, 90, 20).build());
            clearBtn = addRenderableWidget(Button.builder(Component.literal("清空"), btn ->
                    sendAction(Action.CLEAR_CONTENTS, 0)
            ).bounds(x + 184, y + 101, 60, 20).build());
            stirBtn = addRenderableWidget(Button.builder(Component.literal("低温搅拌: 开"), btn ->
                    sendAction(Action.TOGGLE_STIRRING, 0)
            ).bounds(x + 12, y + 126, 114, 20).build());
            rpmBtn = addRenderableWidget(Button.builder(Component.literal("600 RPM"), btn ->
                    sendAction(Action.CYCLE_RPM, 0)
            ).bounds(x + 130, y + 126, 114, 20).build());
            openAboveBtn = addRenderableWidget(Button.builder(Component.literal("上方容器"), btn ->
                    sendAction(Action.OPEN_ABOVE_FLASK, 0)
            ).bounds(x + 178, y + 168, 64, 20).build());
        } else if (be instanceof PhotochemLampBlockEntity) {
            String[] labels = {"365nm UVA", "254nm 汞灯", "450nm 蓝光"};
            for (int i = 0; i < 3; i++) {
                int modeIdx = i + 1;
                Button b = addRenderableWidget(Button.builder(Component.literal(labels[i]), btn ->
                        sendAction(Action.SET_STAGE, modeIdx)
                ).bounds(x + 12 + i * 79, y + 80, 76, 20).build());
                stageButtons.add(b);
            }
            powerBtn = addRenderableWidget(Button.builder(Component.literal("光源: 开启"), btn ->
                    sendAction(Action.TOGGLE_POWER, 0)
            ).bounds(x + 12, y + 106, 114, 20).build());
            openAboveBtn = addRenderableWidget(Button.builder(Component.literal("查看受光烧瓶"), btn ->
                    sendAction(Action.OPEN_ABOVE_FLASK, 0)
            ).bounds(x + 130, y + 106, 114, 20).build());
        } else if (be instanceof AlcoholLampBlockEntity) {
            powerBtn = addRenderableWidget(Button.builder(Component.literal("点燃酒精灯"), btn ->
                    sendAction(Action.TOGGLE_POWER, 0)
            ).bounds(x + 12, y + 92, 114, 22).build());
            openAboveBtn = addRenderableWidget(Button.builder(Component.literal("上方容器"), btn ->
                    sendAction(Action.OPEN_ABOVE_FLASK, 0)
            ).bounds(x + 178, y + 168, 64, 20).build());
        } else if (be instanceof MuffleFurnaceBlockEntity) {
            int[] deltas = {-200, -50, -10, 10, 50, 200};
            for (int i = 0; i < deltas.length; i++) {
                int d = deltas[i];
                addRenderableWidget(Button.builder(Component.literal(d > 0 ? "+" + d : String.valueOf(d)), btn ->
                        sendAction(Action.ADJUST_TEMP_C, d)
                ).bounds(x + 12 + i * 39, y + 78, 36, 18).build());
            }
            String[] pLabels = {"400°活化", "600°灰化", "850°煅烧", "1050°高温"};
            double[] pVals = {400, 600, 850, 1050};
            for (int i = 0; i < 4; i++) {
                double t = pVals[i];
                addRenderableWidget(Button.builder(Component.literal(pLabels[i]), btn ->
                        sendAction(Action.SET_TEMP_C, t)
                ).bounds(x + 12 + i * 59, y + 100, 56, 18).build());
            }
            powerBtn = addRenderableWidget(Button.builder(Component.literal("升温: 关"), btn ->
                    sendAction(Action.TOGGLE_POWER, 0)
            ).bounds(x + 12, y + 122, 112, 20).build());
            primaryBtn = addRenderableWidget(Button.builder(Component.literal("取出冷却坩埚"), btn ->
                    sendAction(Action.PRIMARY_ACTION, 0)
            ).bounds(x + 132, y + 122, 112, 20).build());
        } else if (be instanceof VacuumOvenBlockEntity) {
            int[] deltas = {-50, -10, -5, 5, 10, 50};
            for (int i = 0; i < deltas.length; i++) {
                int d = deltas[i];
                addRenderableWidget(Button.builder(Component.literal(d > 0 ? "+" + d : String.valueOf(d)), btn ->
                        sendAction(Action.ADJUST_TEMP_C, d)
                ).bounds(x + 12 + i * 39, y + 78, 36, 18).build());
            }
            String[] pLabels = {"50°低温", "65°真空", "120°烘干", "180°高温"};
            double[] pVals = {50, 65, 120, 180};
            for (int i = 0; i < 4; i++) {
                double t = pVals[i];
                addRenderableWidget(Button.builder(Component.literal(pLabels[i]), btn ->
                        sendAction(Action.SET_TEMP_C, t)
                ).bounds(x + 12 + i * 59, y + 100, 56, 18).build());
            }
            powerBtn = addRenderableWidget(Button.builder(Component.literal("电源: 关"), btn ->
                    sendAction(Action.TOGGLE_POWER, 0)
            ).bounds(x + 12, y + 124, 112, 20).build());
            modeBtn = addRenderableWidget(Button.builder(Component.literal("模式: 真空干燥"), btn ->
                    sendAction(Action.TOGGLE_MODE, 0)
            ).bounds(x + 132, y + 124, 112, 20).build());
        } else if (be instanceof ReceivingFlaskBlockEntity) {
            primaryBtn = addRenderableWidget(Button.builder(Component.literal("刷新对接"), btn ->
                    sendAction(Action.PRIMARY_ACTION, 0)
            ).bounds(x + 12, y + 174, 112, 20).build());
            clearBtn = addRenderableWidget(Button.builder(Component.literal("清空馏分"), btn ->
                    sendAction(Action.CLEAR_CONTENTS, 0)
            ).bounds(x + 132, y + 174, 112, 20).build());
        } else if (be instanceof VacuumTrapBlockEntity) {
            String[] cLabels = {"冰水 0°C", "干冰 -78°C", "液氮 -196°C"};
            for (int i = 0; i < 3; i++) {
                int idx = i;
                Button b = addRenderableWidget(Button.builder(Component.literal(cLabels[i]), btn ->
                        sendAction(Action.SET_STAGE, idx)
                ).bounds(x + 12 + i * 79, y + 78, 75, 20).build());
                stageButtons.add(b);
            }
            primaryBtn = addRenderableWidget(Button.builder(Component.literal("取出捕集物"), btn ->
                    sendAction(Action.PRIMARY_ACTION, 0)
            ).bounds(x + 12, y + 174, 112, 20).build());
            clearBtn = addRenderableWidget(Button.builder(Component.literal("清空捕集液"), btn ->
                    sendAction(Action.CLEAR_CONTENTS, 0)
            ).bounds(x + 132, y + 174, 112, 20).build());
        } else if (be instanceof OilVacuumPumpBlockEntity) {
            String[] sLabels = {"一档 2.0kPa", "二档 600Pa", "极限 200Pa"};
            for (int i = 0; i < 3; i++) {
                int idx = i;
                Button b = addRenderableWidget(Button.builder(Component.literal(sLabels[i]), btn ->
                        sendAction(Action.SET_STAGE, idx)
                ).bounds(x + 12 + i * 79, y + 84, 75, 20).build());
                stageButtons.add(b);
            }
            powerBtn = addRenderableWidget(Button.builder(Component.literal("油泵: 关"), btn ->
                    sendAction(Action.TOGGLE_POWER, 0)
            ).bounds(x + 12, y + 112, 112, 20).build());
            primaryBtn = addRenderableWidget(Button.builder(Component.literal("更换真空泵油"), btn ->
                    sendAction(Action.PRIMARY_ACTION, 0)
            ).bounds(x + 132, y + 112, 112, 20).build());
        } else if (be instanceof SchlenkLineBlockEntity) {
            primaryBtn = addRenderableWidget(Button.builder(Component.literal("抽真空-充惰气置换"), btn ->
                    sendAction(Action.PRIMARY_ACTION, 0)
            ).bounds(x + 12, y + 112, 128, 22).build());
            modeBtn = addRenderableWidget(Button.builder(Component.literal("切换三通气路"), btn ->
                    sendAction(Action.TOGGLE_MODE, 0)
            ).bounds(x + 146, y + 112, 98, 22).build());
        } else if (be instanceof ChromatographyColumnBlockEntity) {
            String[] eShort = {"纯PE", "10:1", "4:1", "1:1", "纯EA", "DCM:MeOH"};
            for (int i = 0; i < 6; i++) {
                int idx = i;
                int row = i / 3;
                int col = i % 3;
                Button b = addRenderableWidget(Button.builder(Component.literal(eShort[i]), btn ->
                        sendAction(Action.SET_STAGE, idx)
                ).bounds(x + 12 + col * 79, y + 72 + row * 22, 75, 18).build());
                stageButtons.add(b);
            }
            clearBtn = addRenderableWidget(Button.builder(Component.literal("清空柱床"), btn ->
                    sendAction(Action.CLEAR_CONTENTS, 0)
            ).bounds(x + 152, y + 176, 92, 18).build());
        } else if (be instanceof SoxhletExtractorBlockEntity || be instanceof SublimationApparatusBlockEntity || be instanceof CrucibleBlockEntity) {
            clearBtn = addRenderableWidget(Button.builder(Component.literal(
                    be instanceof SublimationApparatusBlockEntity ? "倾倒残渣" : "清空样品"
            ), btn -> sendAction(Action.CLEAR_CONTENTS, 0)).bounds(x + 144, y + 174, 100, 20).build());
        } else if (be instanceof DesiccatorBlockEntity) {
            primaryBtn = addRenderableWidget(Button.builder(Component.literal("再生深蓝活性硅胶"), btn ->
                    sendAction(Action.PRIMARY_ACTION, 0)
            ).bounds(x + 12, y + 108, 136, 22).build());
        } else if (be instanceof TestTubeRackBlockEntity) {
            primaryBtn = addRenderableWidget(Button.builder(Component.literal("取出末尾试管"), btn ->
                    sendAction(Action.PRIMARY_ACTION, 0)
            ).bounds(x + 12, y + 174, 112, 20).build());
        } else if (be instanceof MortarPestleBlockEntity) {
            primaryBtn = addRenderableWidget(Button.builder(Component.literal("研磨一步"), btn ->
                    sendAction(Action.PRIMARY_ACTION, 0)
            ).bounds(x + 12, y + 174, 112, 20).build());
            clearBtn = addRenderableWidget(Button.builder(Component.literal("清空研钵"), btn ->
                    sendAction(Action.CLEAR_CONTENTS, 0)
            ).bounds(x + 132, y + 174, 112, 20).build());
        } else if (block instanceof UltrasonicBathBlock) {
            powerBtn = addRenderableWidget(Button.builder(Component.literal("超声: 关闭"), btn ->
                    sendAction(Action.TOGGLE_POWER, 0)
            ).bounds(x + 12, y + 98, 114, 22).build());
        } else if (block instanceof VortexMixerBlock) {
            primaryBtn = addRenderableWidget(Button.builder(Component.literal("点动测试 2800RPM"), btn ->
                    sendAction(Action.PRIMARY_ACTION, 0)
            ).bounds(x + 12, y + 98, 132, 22).build());
        } else if (block instanceof AnalyticalBalanceBlock) {
            primaryBtn = addRenderableWidget(Button.builder(Component.literal("去皮归零 (TARE)"), btn ->
                    sendAction(Action.PRIMARY_ACTION, 0)
            ).bounds(x + 12, y + 98, 128, 22).build());
        } else if (block instanceof PhMeterBlock) {
            primaryBtn = addRenderableWidget(Button.builder(Component.literal("两点校准 (4.01/7.00)"), btn ->
                    sendAction(Action.PRIMARY_ACTION, 0)
            ).bounds(x + 12, y + 106, 140, 22).build());
        } else if (block instanceof TlcChamberBlock) {
            String[] eShort = {"纯PE", "PE:EA 10:1", "PE:EA 4:1", "PE:EA 1:1", "纯EA", "DCM:MeOH"};
            for (int i = 0; i < 6; i++) {
                int idx = i;
                Button b = addRenderableWidget(Button.builder(Component.literal(eShort[i]), btn ->
                        sendAction(Action.SET_STAGE, idx)
                ).bounds(x + 12 + (i % 3) * 79, y + 86 + (i / 3) * 24, 75, 20).build());
                stageButtons.add(b);
            }
        } else if (block instanceof UvLampBlock) {
            String[] uLabels = {"关闭光源", "254 nm 短波", "365 nm 长波"};
            for (int i = 0; i < 3; i++) {
                int idx = i;
                Button b = addRenderableWidget(Button.builder(Component.literal(uLabels[i]), btn ->
                        sendAction(Action.SET_STAGE, idx)
                ).bounds(x + 12 + i * 79, y + 92, 75, 22).build());
                stageButtons.add(b);
            }
        } else if (block instanceof LabStandBlock) {
            String[] hLabels = {"低位(水浴)", "中位(标准)", "高位(酒精灯)"};
            for (int i = 0; i < 3; i++) {
                int idx = i;
                Button b = addRenderableWidget(Button.builder(Component.literal(hLabels[i]), btn ->
                        sendAction(Action.SET_STAGE, idx)
                ).bounds(x + 12 + i * 79, y + 84, 75, 20).build());
                stageButtons.add(b);
            }
            openAboveBtn = addRenderableWidget(Button.builder(Component.literal("上方容器"), btn ->
                    sendAction(Action.OPEN_ABOVE_FLASK, 0)
            ).bounds(x + 178, y + 168, 64, 20).build());
        }

        refreshButtonStates();
    }

    private void initLabHeaterButtons(int x, int y, LabHeaterBlockEntity heater) {
        LabHeaterBlock.HeaterKind kind = heater.getHeaterKind();
        int[] deltas = switch (kind) {
            case CHILLER_BATH -> new int[]{-10, -5, -1, 1, 5, 10};
            case WATER_BATH -> new int[]{-20, -10, -1, 1, 10, 20};
            default -> new int[]{-50, -10, -1, 1, 10, 50};
        };
        for (int i = 0; i < deltas.length; i++) {
            int d = deltas[i];
            addRenderableWidget(Button.builder(Component.literal(d > 0 ? "+" + d : String.valueOf(d)), btn ->
                    sendAction(Action.ADJUST_TEMP_C, d)
            ).bounds(x + 12 + i * 39, y + 76, 36, 18).build());
        }

        String[] pLabels;
        double[] pVals;
        if (kind == LabHeaterBlock.HeaterKind.CHILLER_BATH) {
            pLabels = new String[]{"冰水0°", "冷藏5°", "低温10°", "凉浴15°", "常温20°"};
            pVals = new double[]{0, 5, 10, 15, 20};
        } else if (kind == LabHeaterBlock.HeaterKind.WATER_BATH) {
            pLabels = new String[]{"室温25°", "生理37°", "温和60°", "回流80°", "沸水100°"};
            pVals = new double[]{25, 37, 60, 80, 100};
        } else if (kind == LabHeaterBlock.HeaterKind.OIL_SAND_BATH) {
            pLabels = new String[]{"室温25°", "回流85°", "油浴140°", "高温210°", "沙浴320°"};
            pVals = new double[]{25, 85, 140, 210, 320};
        } else {
            pLabels = new String[]{"室温25°", "水浴60°", "回流100°", "油浴180°", "高温300°"};
            pVals = new double[]{25, 60, 100, 180, 300};
        }
        for (int i = 0; i < 5; i++) {
            double t = pVals[i];
            addRenderableWidget(Button.builder(Component.literal(pLabels[i]), btn ->
                    sendAction(Action.SET_TEMP_C, t)
            ).bounds(x + 12 + i * 47, y + 98, 44, 18).build());
        }

        powerBtn = addRenderableWidget(Button.builder(Component.literal(
                kind == LabHeaterBlock.HeaterKind.CHILLER_BATH ? "控温: 关" : "加热: 关"), btn ->
                sendAction(Action.TOGGLE_POWER, 0)
        ).bounds(x + 12, y + 122, 74, 20).build());

        if (kind == LabHeaterBlock.HeaterKind.HOTPLATE_STIRRER || kind == LabHeaterBlock.HeaterKind.CHILLER_BATH) {
            stirBtn = addRenderableWidget(Button.builder(Component.literal("搅拌: 开"), btn ->
                    sendAction(Action.TOGGLE_STIRRING, 0)
            ).bounds(x + 92, y + 122, 74, 20).build());
            rpmBtn = addRenderableWidget(Button.builder(Component.literal("600 RPM"), btn ->
                    sendAction(Action.CYCLE_RPM, 0)
            ).bounds(x + 172, y + 122, 72, 20).build());
        } else if (kind == LabHeaterBlock.HeaterKind.OIL_SAND_BATH) {
            modeBtn = addRenderableWidget(Button.builder(Component.literal("介质: 硅油浴"), btn ->
                    sendAction(Action.TOGGLE_MODE, 0)
            ).bounds(x + 94, y + 122, 150, 20).build());
        }

        openAboveBtn = addRenderableWidget(Button.builder(Component.literal("上方容器"), btn ->
                sendAction(Action.OPEN_ABOVE_FLASK, 0)
        ).bounds(x + 178, y + 168, 64, 20).build());
    }

    private void sendAction(Action action, double value) {
        ModNetwork.sendToServer(new LabInstrumentControlPacket(menu.getBlockPos(), action, value));
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        refreshButtonStates();
    }

    private void refreshButtonStates() {
        BlockEntity be = menu.getBlockEntity();
        BlockState state = menu.getLevel().getBlockState(menu.getBlockPos());
        Block block = state.getBlock();

        if (be instanceof LabHeaterBlockEntity heater) {
            if (powerBtn != null) {
                if (heater.getHeaterKind() == LabHeaterBlock.HeaterKind.CHILLER_BATH) {
                    powerBtn.setMessage(Component.literal(heater.isPowerOn() ? "控温: 开启" : "控温: 关闭"));
                } else {
                    powerBtn.setMessage(Component.literal(heater.isPowerOn() ? "加热: 开启" : "加热: 关闭"));
                }
            }
            if (stirBtn != null) stirBtn.setMessage(Component.literal(heater.isStirringSetting() ? "搅拌: 开启" : "搅拌: 关闭"));
            if (rpmBtn != null) rpmBtn.setMessage(Component.literal(heater.getStirRpmSetting() + " RPM"));
            if (modeBtn != null) modeBtn.setMessage(Component.literal(heater.isSandMode() ? "介质: 沙浴 (≤400°C)" : "介质: 硅油 (≤220°C)"));
        } else if (be instanceof IceBathBlockEntity bath) {
            if (powerBtn != null) powerBtn.setMessage(Component.literal(bath.isActive() ? "冷媒: 已装填" : "冷媒: 已清空"));
            for (int i = 0; i < stageButtons.size(); i++) {
                stageButtons.get(i).active = !(bath.isActive() && bath.getMode().ordinal() == i);
            }
        } else if (be instanceof DryIceAcetoneBathBlockEntity bath) {
            if (powerBtn != null) powerBtn.setMessage(Component.literal(bath.isPowerOn() ? "深冷: 开启" : "深冷: 暂停"));
            if (stirBtn != null) stirBtn.setMessage(Component.literal(bath.isStirringSetting() ? "低温搅拌: 开启" : "低温搅拌: 关闭"));
            if (rpmBtn != null) rpmBtn.setMessage(Component.literal("转速: " + bath.getStirRpmSetting() + " RPM"));
            for (int i = 0; i < stageButtons.size(); i++) {
                stageButtons.get(i).active = !(bath.isCryoEffective() && bath.getRecipe().ordinal() == i);
            }
        } else if (be instanceof PhotochemLampBlockEntity lamp) {
            if (powerBtn != null) powerBtn.setMessage(Component.literal(lamp.isLit() ? "电源: 运行中" : "电源: 已关闭"));
            for (int i = 0; i < stageButtons.size(); i++) {
                stageButtons.get(i).active = !(lamp.getMode().getStateIndex() == (i + 1));
            }
            if (openAboveBtn != null) {
                openAboveBtn.active = lamp.findNearestFlaskPos() != null;
            }
        } else if (be instanceof AlcoholLampBlockEntity lamp) {
            if (powerBtn != null) powerBtn.setMessage(Component.literal(lamp.isLit() ? "盖帽熄灭" : "点燃酒精灯"));
        } else if (be instanceof MuffleFurnaceBlockEntity furnace) {
            if (powerBtn != null) powerBtn.setMessage(Component.literal(furnace.isRunning() ? "程序升温: 开" : "程序升温: 关"));
            if (primaryBtn != null) {
                primaryBtn.active = furnace.hasCrucible();
                primaryBtn.setMessage(Component.literal(furnace.getCurrentTempC() >= 120.0 ? "炉温高(用坩埚钳)" : "取出冷却坩埚"));
            }
        } else if (be instanceof VacuumOvenBlockEntity oven) {
            if (powerBtn != null) powerBtn.setMessage(Component.literal(oven.isPowerOn() ? "电源: 运行中" : "电源: 已关闭"));
            if (modeBtn != null) modeBtn.setMessage(Component.literal(oven.isVacuumMode() ? "模式: 真空干燥" : "模式: 鼓风烘箱"));
        } else if (be instanceof ReceivingFlaskBlockEntity recv) {
            if (primaryBtn != null) primaryBtn.setMessage(Component.literal(recv.hasAdapter() ? "拆下牛角管" : "刷新蒸馏对接"));
            if (clearBtn != null) clearBtn.active = !recv.isEmpty();
        } else if (be instanceof VacuumTrapBlockEntity trap) {
            for (int i = 0; i < stageButtons.size(); i++) {
                stageButtons.get(i).active = trap.getCoolantStage() != i;
            }
            boolean hasTrapped = !trap.getTrappedVapor().isEmpty();
            if (primaryBtn != null) primaryBtn.active = hasTrapped;
            if (clearBtn != null) clearBtn.active = hasTrapped;
        } else if (be instanceof OilVacuumPumpBlockEntity pump) {
            if (powerBtn != null) powerBtn.setMessage(Component.literal(pump.isPowerOn() ? "油泵: 运行中" : "油泵: 已停机"));
            for (int i = 0; i < stageButtons.size(); i++) {
                stageButtons.get(i).active = !(pump.isPowerOn() && pump.getStage() == i);
            }
            if (primaryBtn != null) primaryBtn.active = pump.getOilHealth() < 100;
        } else if (be instanceof SchlenkLineBlockEntity schlenk) {
            if (modeBtn != null) modeBtn.setMessage(Component.literal(schlenk.isInertMode() ? "当前: 惰气线" : "当前: 真空线"));
        } else if (be instanceof ChromatographyColumnBlockEntity col) {
            for (int i = 0; i < stageButtons.size(); i++) {
                stageButtons.get(i).active = col.getEluentLevel() != i;
            }
            if (clearBtn != null) clearBtn.active = !col.getLoadedMix().isEmpty();
        } else if (be instanceof SoxhletExtractorBlockEntity sox) {
            if (clearBtn != null) clearBtn.active = !sox.getFlaskExtract().isEmpty() || sox.getRemainingExtractMoles() > 0.01;
        } else if (be instanceof SublimationApparatusBlockEntity sub) {
            if (clearBtn != null) clearBtn.active = !sub.getCrudeMix().isEmpty();
        } else if (be instanceof DesiccatorBlockEntity des) {
            if (primaryBtn != null) primaryBtn.active = des.getSilicaDryness() < 100;
        } else if (be instanceof TestTubeRackBlockEntity rack) {
            if (primaryBtn != null) primaryBtn.active = rack.getTubeCount() > 0;
        } else if (be instanceof MortarPestleBlockEntity mortar) {
            if (primaryBtn != null) {
                primaryBtn.active = !mortar.getContents().isEmpty() && !mortar.isFinePowder();
                primaryBtn.setMessage(Component.literal(mortar.isFinePowder() ? "已研细 (3/3)" : "研磨一步 (" + mortar.getGrindProgress() + "/3)"));
            }
            if (clearBtn != null) clearBtn.active = !mortar.getContents().isEmpty();
        } else if (be instanceof CrucibleBlockEntity cruc) {
            if (clearBtn != null) clearBtn.active = !cruc.getContents().isEmpty();
        } else if (block instanceof UltrasonicBathBlock) {
            boolean on = state.getValue(UltrasonicBathBlock.ACTIVE);
            if (powerBtn != null) powerBtn.setMessage(Component.literal(on ? "超声: 40kHz开" : "超声: 已关闭"));
        } else if (block instanceof TlcChamberBlock) {
            int el = state.getValue(TlcChamberBlock.ELUENT);
            for (int i = 0; i < stageButtons.size(); i++) stageButtons.get(i).active = (el != i);
        } else if (block instanceof UvLampBlock) {
            int m = state.getValue(UvLampBlock.MODE);
            for (int i = 0; i < stageButtons.size(); i++) stageButtons.get(i).active = (m != i);
        } else if (block instanceof LabStandBlock) {
            int h = state.getValue(LabStandBlock.RING_HEIGHT);
            for (int i = 0; i < stageButtons.size(); i++) stageButtons.get(i).active = (h != i);
        }

        if (openAboveBtn != null && !(be instanceof PhotochemLampBlockEntity)) {
            openAboveBtn.active = getLinkedAboveFlask() != null;
        }
    }

    @Nullable
    private ReactionFlaskBlockEntity getLinkedAboveFlask() {
        Level level = Minecraft.getInstance().level;
        if (level == null) return null;
        BlockPos pos = menu.getBlockPos();
        BlockPos target = pos.above();
        if (menu.getBlock() instanceof AlcoholLampBlock && level.getBlockState(target).getBlock() instanceof LabStandBlock) {
            target = pos.above(2);
        }
        return level.getBlockEntity(target) instanceof ReactionFlaskBlockEntity flask ? flask : null;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        hoverEntries.clear();
        super.render(g, mouseX, mouseY, partialTick);
        renderHoveredMoleculeTooltip(g, mouseX, mouseY);
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        int x = this.leftPos;
        int y = this.topPos;
        int w = this.imageWidth;
        int h = this.imageHeight;

        // 统一深蓝实验室仪器控制台底板
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF3E5066);
        g.fill(x, y, x + w, y + h, 0xFF171D26);
        g.fill(x, y, x + w, y + 22, 0xFF232D3B);
        g.fill(x, y + 22, x + w, y + 23, 0xFF3A4B63);

        // 主数显 LCD 区
        g.fill(x + 12, y + 28, x + w - 12, y + 70, 0xFF0D131B);
        g.renderOutline(x + 12, y + 28, w - 24, 42, 0xFF33475E);

        BlockEntity be = menu.getBlockEntity();
        BlockState state = menu.getLevel().getBlockState(menu.getBlockPos());
        Block block = state.getBlock();

        // 下方联动/组分信息区背景
        if (be instanceof LabHeaterBlockEntity || be instanceof IceBathBlockEntity
                || be instanceof DryIceAcetoneBathBlockEntity
                || be instanceof AlcoholLampBlockEntity || block instanceof LabStandBlock) {
            g.fill(x + 12, y + 156, x + w - 12, y + h - 10, 0xFF111720);
            g.renderOutline(x + 12, y + 156, w - 24, h - 166, 0xFF2E3D52);
        } else if (be instanceof MuffleFurnaceBlockEntity || be instanceof VacuumOvenBlockEntity) {
            g.fill(x + 12, y + 150, x + w - 12, y + h - 10, 0xFF111720);
            g.renderOutline(x + 12, y + 150, w - 24, h - 160, 0xFF2E3D52);
        } else if (be instanceof ReceivingFlaskBlockEntity || be instanceof VacuumTrapBlockEntity
                || be instanceof ChromatographyColumnBlockEntity || be instanceof SoxhletExtractorBlockEntity
                || be instanceof SublimationApparatusBlockEntity || be instanceof TestTubeRackBlockEntity
                || be instanceof MortarPestleBlockEntity || be instanceof CrucibleBlockEntity) {
            int boxTop = (be instanceof ChromatographyColumnBlockEntity) ? y + 118 : (be instanceof VacuumTrapBlockEntity ? y + 104 : y + 76);
            int boxBottom = y + 168;
            g.fill(x + 12, boxTop, x + w - 12, boxBottom, 0xFF10161F);
            g.renderOutline(x + 12, boxTop, w - 24, boxBottom - boxTop, 0xFF2E3D52);
        } else {
            g.fill(x + 12, y + 136, x + w - 12, y + h - 12, 0xFF111720);
            g.renderOutline(x + 12, y + 136, w - 24, h - 148, 0xFF2E3D52);
        }

        // 各仪器进度条
        int barX = x + 20;
        int barY = y + 57;
        int barW = w - 40;
        if (be instanceof LabHeaterBlockEntity heater) {
            double ratio = (heater.getTargetTempC() - heater.getMinTempC()) / Math.max(1.0, heater.getMaxTempC() - heater.getMinTempC());
            int color = !heater.isPowerOn() ? 0xFF4A5B70 : tempColor(heater.getTargetTempC());
            drawBar(g, barX, barY, barW, 7, ratio, color);
        } else if (be instanceof IceBathBlockEntity bath) {
            double ratio = bath.isActive() ? Math.min(1.0, (25.0 - bath.getMode().getTempC()) / 225.0) : 0.0;
            drawBar(g, barX, barY, barW, 7, ratio, bath.isActive() ? 0xFF3FA9F5 : 0xFF4A5B70);
        } else if (be instanceof DryIceAcetoneBathBlockEntity bath) {
            double ratio = bath.isCryoEffective() ? (bath.getDryIcePercent() / 100.0) : 0.0;
            int barColor = !bath.isCryoEffective() ? 0xFF4A5B70 : (bath.getDryIcePercent() > 25 ? 0xFF38D4FF : 0xFFFFB74D);
            drawBar(g, barX, barY, barW, 7, ratio, barColor);
        } else if (be instanceof PhotochemLampBlockEntity lamp) {
            double ratio = lamp.isLit() ? (lamp.getMode() == PhotochemLampBlockEntity.LampMode.UVC_254 ? 1.0 : 0.65) : 0.0;
            drawBar(g, barX, barY, barW, 7, ratio, lamp.getMode().getArgb());
        } else if (be instanceof AlcoholLampBlockEntity lamp) {
            drawBar(g, barX, barY, barW, 7, lamp.getEthanolMoles() / 3.0, lamp.isLit() ? 0xFFF5A623 : 0xFF4EA8DE);
        } else if (be instanceof MuffleFurnaceBlockEntity furnace) {
            drawBar(g, barX, barY, barW, 7, (furnace.getCurrentTempC() - 25.0) / 1175.0,
                    furnace.getCurrentTempC() > 400 ? 0xFFE84A3C : (furnace.isRunning() ? 0xFFF5A623 : 0xFF4A5B70));
        } else if (be instanceof VacuumOvenBlockEntity oven) {
            double max = oven.isVacuumMode() ? 200.0 : 250.0;
            drawBar(g, barX, barY, barW, 7, (oven.getTargetTempC() - 25.0) / (max - 25.0),
                    oven.isPowerOn() ? tempColor(oven.getTargetTempC()) : 0xFF4A5B70);
        } else if (be instanceof OilVacuumPumpBlockEntity pump) {
            drawBar(g, barX, barY, barW, 7, pump.getOilHealth() / 100.0,
                    pump.getOilHealth() > 50 ? 0xFF45C97B : (pump.getOilHealth() > 20 ? 0xFFF0B429 : 0xFFE85A4F));
        } else if (be instanceof SchlenkLineBlockEntity schlenk) {
            drawBar(g, barX, barY, barW, 7, schlenk.getPurgeCycles() / 3.0,
                    schlenk.isAnhydrousReady() ? 0xFF3EDB84 : 0xFF4EA8DE);
        } else if (be instanceof DesiccatorBlockEntity des) {
            float dry = des.getSilicaDryness() / 100.0f;
            int r = (int) (235 - 185 * dry);
            int gr = (int) (108 + 42 * dry);
            int b = (int) (165 + 80 * dry);
            drawBar(g, barX, barY, barW, 7, dry, 0xFF000000 | (r << 16) | (gr << 8) | b);
        } else if (be instanceof SoxhletExtractorBlockEntity sox) {
            drawBar(g, barX, barY, barW, 7, sox.getSiphonLevel(), 0xFFD99B38);
        } else if (be instanceof MortarPestleBlockEntity mortar) {
            drawBar(g, barX, barY, barW, 7, mortar.getGrindProgress() / 3.0, mortar.isFinePowder() ? 0xFF3EDB84 : 0xFFF0B429);
        } else if (block instanceof PhMeterBlock) {
            ReactionFlaskBlockEntity near = findAdjacentFlask();
            if (near != null && !near.getMixture().isEmpty()) {
                double ph = ChemAnalyticsHelper.estimateMixturePh(near.getMixture());
                int phColor = ph < 3 ? 0xFFE85A4F : (ph < 6.5 ? 0xFFF5A623 : (ph <= 7.5 ? 0xFF3EDB84 : 0xFF4EA8DE));
                drawBar(g, barX, barY, barW, 7, ph / 14.0, phColor);
            }
        }
    }

    private void drawBar(GuiGraphics g, int x, int y, int w, int h, double ratio, int color) {
        g.fill(x, y, x + w, y + h, 0xFF1E2936);
        int fill = (int) Math.round(w * Math.max(0.0, Math.min(1.0, ratio)));
        if (fill > 0) g.fill(x, y, x + fill, y + h, color);
    }

    private static int tempColor(double tempC) {
        if (tempC < 10) return 0xFF4FC3F7;
        if (tempC < 90) return 0xFF3CB371;
        if (tempC < 170) return 0xFFF5A623;
        return 0xFFE84A3C;
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        BlockEntity be = menu.getBlockEntity();
        BlockState state = menu.getLevel().getBlockState(menu.getBlockPos());
        Block block = state.getBlock();

        // 顶栏标题
        String heading = this.title.getString() + " · 仪器控制台";
        g.drawString(font, heading, 10, 7, 0xFFE6F1FF, false);

        // 右上角状态灯
        String badge = "○ 待机";
        int badgeColor = 0xFF8C9EB5;
        if (be instanceof LabHeaterBlockEntity h && h.isHeatingActive()) {
            if (h.getHeaterKind() == LabHeaterBlock.HeaterKind.CHILLER_BATH) {
                if (h.getTargetTempC() < 24.5) { badge = "● 制冷恒温"; badgeColor = 0xFF38D4FF; }
                else if (h.getTargetTempC() > 25.5) { badge = "● 加热恒温"; badgeColor = 0xFFFF8C42; }
                else { badge = "● 恒温 25°C"; badgeColor = 0xFF5CE1A6; }
            } else {
                badge = "● 加热中"; badgeColor = 0xFFFF8C42;
            }
        }
        else if (be instanceof IceBathBlockEntity b && b.isActive()) { badge = "● 深冷中"; badgeColor = 0xFF56CCF2; }
        else if (be instanceof DryIceAcetoneBathBlockEntity d && d.isCryoEffective()) { badge = "● -78°C深冷"; badgeColor = 0xFF38D4FF; }
        else if (be instanceof PhotochemLampBlockEntity l && l.isLit()) { badge = "☀ " + l.getMode().getShortTag(); badgeColor = l.getMode().getArgb(); }
        else if (be instanceof AlcoholLampBlockEntity l && l.isLit()) { badge = "● 燃烧中"; badgeColor = 0xFFFFA94D; }
        else if (be instanceof MuffleFurnaceBlockEntity f && f.isRunning()) { badge = "● 煅烧中"; badgeColor = 0xFFFF6B6B; }
        else if (be instanceof VacuumOvenBlockEntity o && o.isPowerOn()) { badge = "● 烘干中"; badgeColor = 0xFF5CE1A6; }
        else if (be instanceof OilVacuumPumpBlockEntity p && p.isPowerOn()) { badge = "● 抽真空"; badgeColor = 0xFF5CE1A6; }
        else if (be instanceof VacuumTrapBlockEntity t && t.isRunning()) { badge = "● 捕集中"; badgeColor = 0xFF56CCF2; }
        else if (be instanceof SchlenkLineBlockEntity s && s.isAnhydrousReady()) { badge = "● 无水无氧"; badgeColor = 0xFF5CE1A6; }
        else if (block instanceof UltrasonicBathBlock && state.getValue(UltrasonicBathBlock.ACTIVE)) { badge = "● 40kHz"; badgeColor = 0xFF56CCF2; }
        else if (block instanceof UvLampBlock && state.getValue(UvLampBlock.MODE) > 0) { badge = "● UV 开启"; badgeColor = 0xFFD08BFF; }
        g.drawString(font, badge, this.imageWidth - font.width(badge) - 10, 7, badgeColor, false);

        // 分类型渲染 LCD 文本与内容区
        if (be instanceof LabHeaterBlockEntity heater) {
            if (heater.getHeaterKind() == LabHeaterBlock.HeaterKind.CHILLER_BATH) {
                g.drawString(font, String.format("设定温度: %.0f°C (%.0f~%.0f°C)",
                        heater.getTargetTempC(), heater.getMinTempC(), heater.getMaxTempC()), 20, 34, 0xFF7BE3FF, false);
                String sub = String.format("搅拌: %s", heater.isMagneticStirringActive() ? heater.getMagneticStirRpm() + " RPM" : "关闭");
                g.drawString(font, sub, this.imageWidth - font.width(sub) - 20, 34, 0xFF8BE9FD, false);
                g.drawString(font, heater.isPowerOn() ? "精准控温 0~25°C · 压缩机制冷循环" : "电源关闭 · 上方容器维持室温 25°C", 20, 45, 0xFFA4B8CF, false);
            } else {
                g.drawString(font, String.format("设定温度: %.0f°C / %.0f°C", heater.getTargetTempC(), heater.getMaxTempC()), 20, 34, 0xFFFFD166, false);
                String sub = heater.getHeaterKind() == LabHeaterBlock.HeaterKind.HOTPLATE_STIRRER
                        ? String.format("搅拌: %s", heater.isMagneticStirringActive() ? heater.getMagneticStirRpm() + " RPM" : "关闭")
                        : (heater.getHeaterKind() == LabHeaterBlock.HeaterKind.OIL_SAND_BATH
                        ? (heater.isSandMode() ? "石英沙浴" : "硅油浴") : "恒温水浴");
                g.drawString(font, sub, this.imageWidth - font.width(sub) - 20, 34, 0xFF8BE9FD, false);
                g.drawString(font, heater.isPowerOn() ? "控温反馈正常 · 自动传导至上方容器" : "电源关闭 · 上方容器维持室温 25°C", 20, 45, 0xFFA4B8CF, false);
            }
            renderAboveFlaskSummary(g);
        } else if (be instanceof IceBathBlockEntity bath) {
            g.drawString(font, bath.isActive() ? ("当前冷浴: " + bath.getMode().getLabel()) : "当前状态: 槽体为空 (25°C)", 20, 34, 0xFF7BE3FF, false);
            g.drawString(font, "用于重氮化、强放热反应压温与低温结晶", 20, 45, 0xFFA4B8CF, false);
            renderAboveFlaskSummary(g);
        } else if (be instanceof DryIceAcetoneBathBlockEntity bath) {
            double effC = bath.getEffectiveTargetTempK() - 273.15;
            g.drawString(font, String.format("%s", bath.getEffectiveLabel()), 20, 34, 0xFF7BE3FF, false);
            String sub = String.format("%.0f°C", effC);
            g.drawString(font, sub, this.imageWidth - font.width(sub) - 20, 34, 0xFF38D4FF, false);
            g.drawString(font, String.format("干冰: %d%% | %s液位: %d%% | 搅拌: %s",
                    bath.getDryIcePercent(), bath.getRecipe().getSolventNameZh(), bath.getSolventPercent(),
                    bath.isMagneticStirringActive() ? bath.getMagneticStirRpm() + "R" : "关"), 20, 45, 0xFFA4B8CF, false);
            renderAboveFlaskSummary(g);
        } else if (be instanceof PhotochemLampBlockEntity lamp) {
            PhotochemLampBlockEntity.LampMode m = lamp.getMode();
            g.drawString(font, m.isLit() ? ("波段: " + m.getShortTag() + " (" + m.getPowerWatts() + "W)") : "光源已关闭 (无光催化输出)", 20, 34, m.getArgb(), false);
            g.drawString(font, m.isLit() ? String.format("照射半径 3 格 · 覆盖 %d 个反应容器", lamp.getLitFlaskCount()) : "将本灯放在烧瓶旁 3 格内并开机即可光催化", 20, 45, 0xFFA4B8CF, false);
            g.drawString(font, "适用: 丙酮+Cl2(一氯丙酮) / 烷烃与苄位光卤代 / NBS", 18, 146, 0xFFB8CCE0, false);
            g.drawString(font, "      苯+Cl2加成 / 苯频哪醇光偶联 / [2+2] 光环加成", 18, 159, 0xFFB8CCE0, false);
            if (m == PhotochemLampBlockEntity.LampMode.UVC_254) {
                g.drawString(font, "⚠ 254nm 高压汞灯属强 UVC 辐射，建议置于通风橱内操作", 18, 174, 0xFFFFB74D, false);
            } else {
                g.drawString(font, "提示: 暗处 FeCl3 走芳环取代，开灯 hν 走侧链自由基卤代", 18, 174, 0xFF7CE8A8, false);
            }
        } else if (be instanceof AlcoholLampBlockEntity lamp) {
            g.drawString(font, String.format("外焰加热: %s", lamp.isLit() ? "185°C (燃着)" : "25°C (已熄灭)"), 20, 34, 0xFFFFD166, false);
            g.drawString(font, String.format("剩余乙醇燃料: %.2f / 3.00 mol", lamp.getEthanolMoles()), 20, 45, 0xFF8BE9FD, false);
            g.drawString(font, "提示: 熄灭后手持乙醇试剂瓶右键补加燃料", 16, 126, 0xFF9DB2C9, false);
            g.drawString(font, "      可置于铁架台下方对上方烧瓶/烧杯温和加热", 16, 138, 0xFF9DB2C9, false);
            renderAboveFlaskSummary(g);
        } else if (be instanceof MuffleFurnaceBlockEntity furnace) {
            g.drawString(font, String.format("实时炉温: %.0f°C", furnace.getCurrentTempC()), 20, 34,
                    furnace.getCurrentTempC() >= 400 ? 0xFFFF6B6B : 0xFFFFD166, false);
            String tgt = String.format("设定: %.0f°C", furnace.getTargetTempC());
            g.drawString(font, tgt, this.imageWidth - font.width(tgt) - 20, 34, 0xFF8BE9FD, false);
            g.drawString(font, furnace.hasCrucible()
                    ? (furnace.isCalcined() ? "炉膛内坩埚已完成高温煅烧 (请用坩埚钳或降温取出)" : "炉膛内有坩埚 · ≥550°C 自动开始高温煅烧")
                    : "炉膛空置 · 手持陶瓷坩埚右键马弗炉装入", 20, 45, 0xFFA4B8CF, false);
            if (furnace.hasCrucible()) {
                renderMixtureLines(g, furnace.getCrucibleMix(), 20, 156, 3, "炉内空坩埚");
            } else {
                g.drawString(font, "安全提示: 炉温 ≥120°C 严禁徒手取坩埚", 20, 166, 0xFFFF9F68, false);
            }
        } else if (be instanceof VacuumOvenBlockEntity oven) {
            g.drawString(font, String.format("%s · 设定 %.0f°C",
                    oven.isVacuumMode() ? "真空干燥模式" : "鼓风烘箱模式", oven.getTargetTempC()), 20, 34, 0xFFFFD166, false);
            String vac = oven.isUnderVacuum()
                    ? String.format("%.1f kPa", oven.getVacuumPressurePa() / 1000.0) : "常压 101kPa";
            g.drawString(font, vac, this.imageWidth - font.width(vac) - 20, 34, 0xFF8BE9FD, false);
            g.drawString(font, oven.isVacuumMode()
                    ? "低温脱除残留有机溶剂与水分 (可胶皮管接真空泵)"
                    : "烘干玻璃器皿 · 严禁放入含易燃有机溶剂样品!", 20, 45, oven.isVacuumMode() ? 0xFFA4B8CF : 0xFFFF8A80, false);
            g.drawString(font, "操作: 手持待干燥样品试剂瓶或空瓶右键干燥箱", 20, 160, 0xFF9DB2C9, false);
            g.drawString(font, "      支持用胶皮管串联循环水泵/油泵抽真空", 20, 174, 0xFF9DB2C9, false);
        } else if (be instanceof ReceivingFlaskBlockEntity recv) {
            String src = recv.getLinkedSourcePos() != null ? "已对接蒸馏源" : "未检测到相邻蒸馏源";
            String vac = recv.isUnderVacuum() ? String.format("减压 %.1fkPa", recv.getVacuumPressurePa() / 1000.0) : "常压";
            g.drawString(font, (recv.hasAdapter() ? "牛角接收管: 已装配" : "牛角接收管: 未安装") + " | " + vac, 20, 34, 0xFF8BE9FD, false);
            g.drawString(font, src + " · 手持空试剂瓶右键收取全部馏分", 20, 48, 0xFFA4B8CF, false);
            renderMixtureLines(g, recv.getContents(), 20, 82, 6, "暂无收集到的馏分");
        } else if (be instanceof VacuumTrapBlockEntity trap) {
            String outStr = trap.isRunning()
                    ? String.format("减压捕集 %.2f kPa | %s", trap.getEffectiveOutputPressurePa() / 1000.0, trap.getCoolantName())
                    : String.format("常压深冷就绪 | 冷媒: %s", trap.getCoolantName());
            g.drawString(font, outStr, 20, 34, 0xFF7BE3FF, false);
            g.drawString(font, "点下方「取出捕集物」或手持空试剂瓶/空钢瓶右键取出", 20, 48, 0xFFA4B8CF, false);
            renderMixtureLines(g, trap.getTrappedVapor(), 20, 110, 4, "冷阱捕集管洁净，尚无深冷捕集物");
        } else if (be instanceof OilVacuumPumpBlockEntity pump) {
            g.drawString(font, String.format("输出绝压: %.0f Pa (%.4f atm)",
                    pump.getTargetPressurePa(), pump.getTargetPressurePa() / 101325.0), 20, 34, 0xFF7BE3FF, false);
            g.drawString(font, String.format("泵油健康度: %d%% | 已连下游: %d 台",
                    pump.getOilHealth(), pump.getLinkedTargets().size()), 20, 45, 0xFFA4B8CF, false);
            g.drawString(font, "建议在油泵与反应体系之间串联「杜瓦冷阱」", 20, 148, 0xFF9DB2C9, false);
            g.drawString(font, "可防溶剂蒸汽污染泵油，并进一步压低极限真空", 20, 162, 0xFF9DB2C9, false);
        } else if (be instanceof SchlenkLineBlockEntity schlenk) {
            g.drawString(font, String.format("置换进度: %d/3 | %s",
                    schlenk.getPurgeCycles(), schlenk.isAnhydrousReady() ? "无水无氧已就绪!" : "待完成 3 次抽充"), 20, 34,
                    schlenk.isAnhydrousReady() ? 0xFF5CE1A6 : 0xFFFFD166, false);
            String vOk = schlenk.isVacuumReady() ? "真空源✓" : "缺真空泵✗";
            String gOk = schlenk.isGasFlowing() ? ("惰气✓(" + ("[Ar]".equals(schlenk.getInertGasSmiles()) ? "Ar" : "N2") + ")") : "缺Ar/N2✗";
            g.drawString(font, vOk + "   " + gOk, 20, 45, 0xFF8BE9FD, false);
            g.drawString(font, "上排接普通胶皮管(真空泵)，下排接厚壁导气管(Ar/N2)", 18, 148, 0xFF9DB2C9, false);
            g.drawString(font, "置换 3/3 后自动保护周围 3 格内全部反应烧瓶！", 18, 162, 0xFF5CE1A6, false);
        } else if (be instanceof ChromatographyColumnBlockEntity col) {
            g.drawString(font, "流动相: " + col.getEluentName(), 20, 34, 0xFFFFD166, false);
            g.drawString(font, "剩余待分离组分: " + col.getLoadedMix().getPresentSpecies().size() + " 种 · 空瓶右键分段接纯品", 20, 48, 0xFFA4B8CF, false);
            renderMixtureLines(g, col.getLoadedMix(), 20, 123, 3, "柱内空置，手持混合物试剂瓶右键上样");
        } else if (be instanceof SoxhletExtractorBlockEntity sox) {
            g.drawString(font, "套管样品: " + (sox.getThimbleLabel().isEmpty() ? "(空)" : sox.getThimbleLabel()), 20, 34, 0xFFFFD166, false);
            g.drawString(font, String.format("虹吸循环: %d 次 | 残余可萃 %.2f mol", sox.getCycleCount(), sox.getRemainingExtractMoles()), 20, 45, 0xFF8BE9FD, false);
            renderMixtureLines(g, sox.getFlaskExtract(), 20, 82, 6, "底部提取瓶暂无产物 (需下方热源 ≥65°C)");
        } else if (be instanceof SublimationApparatusBlockEntity sub) {
            g.drawString(font, String.format("底部粗品: %.2f mol | 冷指纯品结晶: %.2f mol",
                    sub.getCrudeMix().getTotalMoles(), sub.getSublimateCrystals().getTotalMoles()), 20, 34, 0xFF8BE9FD, false);
            g.drawString(font, "下方热源 ≥75°C 自动升华 · 刮刀或空瓶右键收结晶", 20, 48, 0xFFA4B8CF, false);
            if (!sub.getSublimateCrystals().isEmpty()) {
                g.drawString(font, "冷指高纯结晶:", 20, 80, 0xFF5CE1A6, false);
                renderMixtureLines(g, sub.getSublimateCrystals(), 20, 92, 5, "");
            } else {
                renderMixtureLines(g, sub.getCrudeMix(), 20, 82, 6, "装置空置，手持粗品试剂瓶右键装料");
            }
        } else if (be instanceof DesiccatorBlockEntity des) {
            g.drawString(font, String.format("变色硅胶活性: %d%% (%s)", des.getSilicaDryness(),
                    des.getSilicaDryness() > 35 ? "深蓝有效" : "粉红吸湿饱和"), 20, 34, 0xFF8BE9FD, false);
            g.drawString(font, "密封状态: " + (des.isUnderVacuum() ? "真空干燥 (双倍除水)" : "常压干燥密封"), 20, 45, 0xFFA4B8CF, false);
            g.drawString(font, "• 手持含水试剂瓶右键：深度吸附水分制无水试剂", 18, 146, 0xFF9DB2C9, false);
            g.drawString(font, "• 手持灼热陶瓷坩埚右键：隔潮冷却至室温 25°C", 18, 160, 0xFF9DB2C9, false);
        } else if (be instanceof TestTubeRackBlockEntity rack) {
            g.drawString(font, String.format("已插放试管/离心管: %d / %d", rack.getTubeCount(), TestTubeRackBlockEntity.SLOT_COUNT), 20, 34, 0xFF8BE9FD, false);
            g.drawString(font, "手持试管或离心管右键试管架插放", 20, 48, 0xFFA4B8CF, false);
            for (int i = 0; i < TestTubeRackBlockEntity.SLOT_COUNT; i++) {
                int ry = 82 + i * 13;
                ItemStack tube = rack.getTube(i);
                if (tube.isEmpty()) {
                    g.drawString(font, String.format("孔位 #%d : (空)", i + 1), 20, ry, 0xFF6B7D93, false);
                } else {
                    Mixture m = TestTubeItem.getMixture(tube);
                    String kindStr = (tube.getItem() instanceof TestTubeItem ti && ti.isCentrifuge()) ? "离心管" : "试管";
                    if (m.isEmpty()) {
                        g.drawString(font, String.format("孔位 #%d : 空%s", i + 1, kindStr), 20, ry, 0xFFC5D4E6, false);
                    } else {
                        String topSmi = m.getMolesView().entrySet().stream()
                                .max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse("");
                        String rawName = ChemDatabase.getInstance().getCompound(topSmi).map(CompoundInfo::nameZh).orElse(topSmi);
                        String name = RealisticSynthesisManager.displayShortName(null, topSmi, rawName);
                        int rowCol = RealisticSynthesisManager.isHidden(null, topSmi) ? 0xFFFFD166 : 0xFFE6F1FF;
                        g.fill(20, ry + 1, 27, ry + 8, 0xFF000000 | rack.getTubeLiquidColor(i));
                        g.drawString(font, String.format("#%d %s: %s (%.2fmol)", i + 1, kindStr, trimText(name, 10), m.getTotalMoles()), 31, ry, rowCol, false);
                        hoverEntries.add(new HoverEntry(this.leftPos + 18, this.topPos + ry - 1, this.leftPos + this.imageWidth - 18, this.topPos + ry + 11, topSmi, m.getMoles(topSmi)));
                    }
                }
            }
        } else if (be instanceof MortarPestleBlockEntity mortar) {
            g.drawString(font, String.format("研磨进度: %d / 3 (%s)", mortar.getGrindProgress(),
                    mortar.isFinePowder() ? "已成均匀细粉" : "待研磨"), 20, 34, 0xFFFFD166, false);
            g.drawString(font, "⚠ 警告: 严禁研磨干燥叠氮盐/重氮盐等撞击敏感物", 20, 45, 0xFFFF8A80, false);
            renderMixtureLines(g, mortar.getContents(), 20, 82, 6, "研钵空置，手持固体试剂瓶右键倒入");
        } else if (be instanceof CrucibleBlockEntity cruc) {
            g.drawString(font, String.format("当前温度: %.0f°C | %s", cruc.getTemperatureC(),
                    cruc.isCalcined() ? "已完成煅烧" : "未煅烧"), 20, 34, cruc.isHot() ? 0xFFFF6B6B : 0xFF8BE9FD, false);
            g.drawString(font, cruc.isHot() ? "⚠ 余温过烫！请使用坩埚钳夹取并移入干燥器冷却" : "常温安全 · 可手持坩埚钳装入马弗炉或空瓶取样", 20, 48, 0xFFA4B8CF, false);
            renderMixtureLines(g, cruc.getContents(), 20, 82, 6, "陶瓷坩埚空置，手持试剂瓶右键装样");
        } else if (block instanceof UltrasonicBathBlock) {
            boolean on = state.getValue(UltrasonicBathBlock.ACTIVE);
            g.drawString(font, "工作频率: 40 kHz | 状态: " + (on ? "超声空化运行中" : "已停机"), 20, 34, 0xFF7BE3FF, false);
            g.drawString(font, "功能: 难溶物超声分散助溶 + 溶剂脱除溶解氧", 20, 48, 0xFFA4B8CF, false);
            g.drawString(font, "手持试剂瓶或试管右键水浴槽即可执行超声处理", 18, 150, 0xFF9DB2C9, false);
        } else if (block instanceof VortexMixerBlock) {
            g.drawString(font, "额定转速: 2800 RPM | 点动触压式振荡杯", 20, 34, 0xFF7BE3FF, false);
            g.drawString(font, "瞬间高速涡旋混匀，消除微相分层", 20, 48, 0xFFA4B8CF, false);
            g.drawString(font, "手持试管、离心管或试剂瓶右键振荡头立即混匀", 18, 150, 0xFF9DB2C9, false);
        } else if (block instanceof AnalyticalBalanceBlock) {
            g.drawString(font, "读数: 0.0000 g | 分度值 0.1 mg (万分之一)", 20, 34, 0xFF5CE1A6, false);
            g.drawString(font, "防风玻璃门已闭合 · 支持自动扣除器皿皮重", 20, 48, 0xFFA4B8CF, false);
            g.drawString(font, "• 手持试剂瓶/试管/冷却后坩埚右键即可精确称重", 18, 148, 0xFF9DB2C9, false);
            g.drawString(font, "• 严禁直接称量 ≥60°C 灼热坩埚", 18, 162, 0xFFFF9F68, false);
        } else if (block instanceof MeltingPointApparatusBlock) {
            g.drawString(font, "显微毛细管熔点仪 · 升温速率 2.0 °C/min", 20, 34, 0xFFFFD166, false);
            g.drawString(font, "测温范围: 25 ~ 350°C | 自动判定初熔/终熔与熔程", 20, 48, 0xFFA4B8CF, false);
            g.drawString(font, "• 手持固体样品试剂瓶右键仪器直接测熔程与纯度", 18, 148, 0xFF9DB2C9, false);
            g.drawString(font, "• 先在研钵研成细粉可显著提高熔点测定精度", 18, 162, 0xFF9DB2C9, false);
        } else if (block instanceof TlcChamberBlock) {
            int el = state.getValue(TlcChamberBlock.ELUENT);
            g.drawString(font, "当前展开剂: " + ChromatographyColumnBlockEntity.ELUENT_NAMES[el], 20, 34, 0xFFFFD166, false);
            g.drawString(font, "下方一键切换展开剂极性梯度 (由弱至强)", 20, 48, 0xFFA4B8CF, false);
            g.drawString(font, "手持已点样 TLC 板或试剂瓶右键缸体即可展开测 Rf", 18, 150, 0xFF9DB2C9, false);
        } else if (block instanceof UvLampBlock) {
            int m = state.getValue(UvLampBlock.MODE);
            String[] desc = {"光源关闭", "254 nm 短波 (GF254 暗斑显色)", "365 nm 长波 (共轭荧光激发)"};
            g.drawString(font, "当前波长: " + desc[m], 20, 34, 0xFFD08BFF, false);
            g.drawString(font, "暗箱式双波长薄层色谱紫外分析仪", 20, 48, 0xFFA4B8CF, false);
            g.drawString(font, "手持已展开的 TLC 薄层板右键即可打开高清荧光图谱", 18, 150, 0xFF9DB2C9, false);
        } else if (block instanceof PhMeterBlock) {
            ReactionFlaskBlockEntity near = findAdjacentFlask();
            if (near != null && !near.getMixture().isEmpty()) {
                double ph = ChemAnalyticsHelper.estimateMixturePh(near.getMixture());
                g.drawString(font, String.format("相邻容器实时 pH = %.2f", ph), 20, 34, 0xFF5CE1A6, false);
                g.drawString(font, near.getMixture().hasWater() ? "玻璃复合电极读数稳定 (25°C 温补)" : "表观读数 (非水有机相仅供参考)", 20, 45, 0xFFA4B8CF, false);
            } else {
                g.drawString(font, "精密玻璃复合电极 pH 计 (0.00 ~ 14.00)", 20, 34, 0xFF8BE9FD, false);
                g.drawString(font, "旁边放烧杯/烧瓶可实时读 pH，或持试剂瓶右键测样", 20, 48, 0xFFA4B8CF, false);
            }
            g.drawString(font, "校准状态: pH 4.01 / 7.00 两点校准斜率 99.4%", 18, 150, 0xFF9DB2C9, false);
        } else if (block instanceof IrSpectrometerBlock) {
            g.drawString(font, "FTIR-ATR 傅里叶红外光谱仪 (4000~400 cm⁻¹)", 20, 34, 0xFF7BE3FF, false);
            g.drawString(font, "分辨率 4 cm⁻¹ · 金刚石 ATR 晶体探头就绪", 20, 48, 0xFFA4B8CF, false);
            g.drawString(font, "手持任意试剂瓶或试管右键光谱仪立即采集红外谱图", 18, 150, 0xFF9DB2C9, false);
            g.drawString(font, "自动标注 O-H / N-H / C=O / C≡N / NO2 / 芳环特征峰", 18, 164, 0xFF9DB2C9, false);
        } else if (block instanceof GcMsAnalyzerBlock) {
            g.drawString(font, "GC-MS 气相色谱-质谱联用仪 (EI 70 eV)", 20, 34, 0xFF7BE3FF, false);
            g.drawString(font, "毛细管柱温箱就绪 · 高纯氦气载气在线", 20, 48, 0xFFA4B8CF, false);
            g.drawString(font, "手持有机混合物试剂瓶或试管右键自动进样口", 18, 150, 0xFF9DB2C9, false);
            g.drawString(font, "即刻绘制 TIC 总离子流色谱图与 EI 分子离子峰质谱", 18, 164, 0xFF9DB2C9, false);
        } else if (block instanceof LabStandBlock) {
            String[] hLabels = {"低位 (水浴/烧杯)", "中位 (标准烧瓶)", "高位 (酒精灯加热)"};
            g.drawString(font, "铁圈与烧瓶夹高度: " + hLabels[state.getValue(LabStandBlock.RING_HEIGHT)], 20, 34, 0xFF8BE9FD, false);
            BlockEntity below = menu.getLevel().getBlockEntity(menu.getBlockPos().below());
            String belowInfo = below instanceof ILabHeatSource hs
                    ? String.format("下方热源: %s (%.0f°C)", hs.getHeaterLabel(), hs.getEffectiveTargetTempK() - 273.15)
                    : "下方热源: 无 (可在铁架台正下方放酒精灯)";
            g.drawString(font, belowInfo, 20, 48, 0xFFFFD166, false);
            renderAboveFlaskSummary(g);
        }
    }

    private void renderAboveFlaskSummary(GuiGraphics g) {
        ReactionFlaskBlockEntity flask = getLinkedAboveFlask();
        if (flask == null) {
            g.drawString(font, "上方容器: 未检测到反应烧瓶或玻璃容器", 18, 164, 0xFF8C9EB5, false);
            g.drawString(font, "可直接将烧瓶/烧杯/锥形瓶放在设备正上方", 18, 178, 0xFF6B7D93, false);
        } else {
            double tempC = flask.getMixture().getTemperatureK() - 273.15;
            g.drawString(font, String.format("上方容器温度: %.1f°C", tempC), 18, 164, 0xFFE6F1FF, false);
            g.drawString(font, String.format("总物质的量: %.2f mol (%d 组分)",
                    flask.getMixture().getTotalMoles(), flask.getMixture().getPresentSpecies().size()), 18, 178, 0xFF9ED8FF, false);
        }
    }

    private void renderMixtureLines(GuiGraphics g, Mixture mix, int startX, int startY, int maxRows, String emptyText) {
        if (mix == null || mix.isEmpty()) {
            if (!emptyText.isEmpty()) g.drawString(font, emptyText, startX, startY + 6, 0xFF7B8FA6, false);
            return;
        }
        List<Map.Entry<String, Double>> entries = mix.getMolesView().entrySet().stream()
                .filter(e -> e.getValue() > Mixture.EPSILON_MOLES)
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(maxRows)
                .toList();
        for (int i = 0; i < entries.size(); i++) {
            var e = entries.get(i);
            String smi = e.getKey();
            double mol = e.getValue();
            int ry = startY + i * 13;
            Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(smi);
            String label;
            int labelCol;
            if (RealisticSynthesisManager.isHidden(null, smi)) {
                label = trimText(RealisticSynthesisManager.unknownShortLabel(smi), 18);
                labelCol = 0xFFFFD166;
            } else {
                String name = infoOpt.map(CompoundInfo::nameZh).orElse(smi);
                String formula = infoOpt.map(CompoundInfo::formula).orElse("");
                label = trimText(name + (formula.isEmpty() ? "" : " " + formula), 18);
                labelCol = 0xFFE6F1FF;
            }
            int color = infoOpt.map(CompoundInfo::colorRgb).orElse(0x9AD9F5);
            g.fill(startX, ry + 1, startX + 7, ry + 8, 0xFF000000 | color);
            g.drawString(font, label, startX + 11, ry, labelCol, false);
            String molStr = String.format("%.2fmol", mol);
            g.drawString(font, molStr, this.imageWidth - font.width(molStr) - 20, ry, 0xFF9FE870, false);
            hoverEntries.add(new HoverEntry(
                    this.leftPos + startX - 2, this.topPos + ry - 1,
                    this.leftPos + this.imageWidth - 16, this.topPos + ry + 11, smi, mol));
        }
    }

    private void renderHoveredMoleculeTooltip(GuiGraphics g, int mouseX, int mouseY) {
        for (HoverEntry he : hoverEntries) {
            if (mouseX >= he.x0 && mouseX <= he.x1 && mouseY >= he.y0 && mouseY <= he.y1) {
                if (RealisticSynthesisManager.isHidden(null, he.smiles)) {
                    List<Component> lockedTips = RealisticSynthesisManager.buildLockedTooltipLines(null, he.smiles, he.moles);
                    g.renderTooltip(font, lockedTips, Optional.of(MoleculeTooltipComponent.single(he.smiles, he.moles)), mouseX, mouseY);
                    return;
                }
                Optional<CompoundInfo> infoOpt = ChemDatabase.getInstance().getCompound(he.smiles);
                List<Component> tips = new ArrayList<>();
                String titleStr = infoOpt.map(i -> i.nameZh() + " (" + i.formula() + ")").orElse(he.smiles);
                tips.add(Component.literal(titleStr).withStyle(ChatFormatting.WHITE));
                tips.add(Component.literal("SMILES: " + he.smiles).withStyle(ChatFormatting.GRAY));
                tips.add(Component.literal(String.format("物质的量: %.4f mol", he.moles)).withStyle(ChatFormatting.AQUA));
                infoOpt.ifPresent(info -> tips.add(Component.literal(String.format(
                        "沸点: %.1f°C | 熔点: %.1f°C", info.boilingPointK() - 273.15, info.meltingPointK() - 273.15))
                        .withStyle(ChatFormatting.YELLOW)));
                g.renderTooltip(font, tips, Optional.of(MoleculeTooltipComponent.single(he.smiles, he.moles)), mouseX, mouseY);
                return;
            }
        }
        renderTooltip(g, mouseX, mouseY);
    }

    @Nullable
    private ReactionFlaskBlockEntity findAdjacentFlask() {
        Level level = menu.getLevel();
        BlockPos pos = menu.getBlockPos();
        for (Direction d : Direction.Plane.HORIZONTAL) {
            if (level.getBlockEntity(pos.relative(d)) instanceof ReactionFlaskBlockEntity flask && !flask.getMixture().isEmpty()) {
                return flask;
            }
        }
        return null;
    }

    private static String trimText(String s, int maxLen) {
        if (s == null || s.length() <= maxLen) return s == null ? "" : s;
        return s.substring(0, maxLen - 1) + "…";
    }
}
