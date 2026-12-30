package com.yourmod.chemlab.item;

import com.yourmod.chemlab.core.chemistry.RealisticSynthesisManager;
import com.yourmod.chemlab.core.model.GasChemistryHelper;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.tooltip.MoleculeTooltipComponent;
import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.DoubleHighBlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Optional;

/**
 * 高压气体钢瓶方块物品：
 * - 用于盛装常温气态试剂与保护气（Ar、N2、H2、O2、CO2、Cl2、HCl、NH3、乙烯、乙炔、丁二烯等）
 * - 携带气体 SMILES、装量与国标分类，悬停附带 2D 分子键线式预览
 */
public class GasCylinderBlockItem extends DoubleHighBlockItem {
    public static final String TAG_GAS_SMILES = "GasSmiles";
    public static final String TAG_GAS_MOLES = "GasMoles";
    public static final String TAG_GAS_LABEL = "GasLabel";
    public static final double DEFAULT_CAPACITY_MOL = 50.0;

    public GasCylinderBlockItem(Block block, Properties properties) {
        super(block, properties);
    }

    public static ItemStack createEmpty() {
        return new ItemStack(ModItems.GAS_CYLINDER.get());
    }

    public static ItemStack createWithGas(String smiles, double moles, @Nullable String label) {
        ItemStack stack = new ItemStack(ModItems.GAS_CYLINDER.get());
        if (smiles != null && !smiles.isBlank() && moles > 0.0) {
            CompoundTag tag = stack.getOrCreateTag();
            tag.putString(TAG_GAS_SMILES, smiles);
            tag.putDouble(TAG_GAS_MOLES, Math.max(0.0, Math.min(200.0, moles)));
            if (label != null && !label.isBlank()) {
                tag.putString(TAG_GAS_LABEL, label);
            }
        }
        return stack;
    }

    @Nullable
    public static String getGasSmiles(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.contains(TAG_GAS_SMILES)) return null;
        String s = tag.getString(TAG_GAS_SMILES);
        return s.isBlank() ? null : s;
    }

    public static double getGasMoles(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        if (tag == null || !tag.contains(TAG_GAS_MOLES)) return 0.0;
        return Math.max(0.0, tag.getDouble(TAG_GAS_MOLES));
    }

    @Override
    public Component getName(ItemStack stack) {
        String smiles = getGasSmiles(stack);
        double mol = getGasMoles(stack);
        if (smiles == null || mol <= Mixture.EPSILON_MOLES) {
            return Component.translatable(getDescriptionId(stack));
        }
        if (RealisticSynthesisManager.isHidden(smiles)) {
            return Component.literal("气体钢瓶: " + RealisticSynthesisManager.unknownGasLabel(smiles));
        }
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.contains(TAG_GAS_LABEL) && !tag.getString(TAG_GAS_LABEL).isBlank()) {
            return Component.literal("气体钢瓶: " + tag.getString(TAG_GAS_LABEL));
        }
        return Component.literal("气体钢瓶: " + GasChemistryHelper.getGasDisplayName(smiles));
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        String smiles = getGasSmiles(stack);
        double mol = getGasMoles(stack);
        if (smiles == null || mol <= Mixture.EPSILON_MOLES) {
            tooltip.add(Component.literal("空高压钢瓶（放置后右键打开减压阀控制台充装/切换气体）").withStyle(ChatFormatting.GRAY));
            tooltip.add(Component.literal("配合「厚壁导气橡胶管」可连接烧瓶通气或手套箱供气").withStyle(ChatFormatting.DARK_AQUA));
            return;
        }
        double pressureMpa = estimatePressureMpa(mol);
        if (RealisticSynthesisManager.isHidden(level, smiles)) {
            tooltip.add(Component.literal(String.format("气体: %s  |  分类: 未表征压缩气体",
                    RealisticSynthesisManager.unknownGasLabel(smiles))).withStyle(ChatFormatting.GOLD));
            tooltip.add(Component.literal(String.format("余量: %.1f mol  |  瓶压: %.2f MPa", mol, pressureMpa))
                    .withStyle(ChatFormatting.GREEN));
            tooltip.add(Component.literal("请手持钢瓶右键核磁共振仪与红外光谱仪解锁 | "
                    + RealisticSynthesisManager.formatScanProgress(level, smiles)).withStyle(ChatFormatting.YELLOW));
            return;
        }
        tooltip.add(Component.literal(String.format("气体: %s  |  分类: %s",
                GasChemistryHelper.getGasDisplayName(smiles),
                GasChemistryHelper.getGasCategory(smiles))).withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.literal(String.format("余量: %.1f mol  |  瓶压: %.2f MPa", mol, pressureMpa))
                .withStyle(ChatFormatting.GREEN));
        if (GasChemistryHelper.isInertGas(smiles)) {
            tooltip.add(Component.literal("★ 惰性保护气：接手套箱可制无水无氧环境，接烧瓶可做惰性气保护")
                    .withStyle(ChatFormatting.GOLD));
        } else {
            tooltip.add(Component.literal("使用「厚壁导气橡胶管」连接烧瓶，开阀即可持续鼓泡通气")
                    .withStyle(ChatFormatting.DARK_GREEN));
        }
    }

    public static double estimatePressureMpa(double moles) {
        // 近似 40 L 标准实验室钢瓶在 298 K 下的理想气体表压换算（50 mol ≈ 3.1 MPa，满充 200 mol ≈ 12.4 MPa）
        return Math.max(0.0, (moles * 8.314 * 298.15) / 0.040 / 1_000_000.0);
    }

    @Override
    public Optional<TooltipComponent> getTooltipImage(ItemStack stack) {
        String smiles = getGasSmiles(stack);
        double mol = getGasMoles(stack);
        if (smiles == null || mol <= Mixture.EPSILON_MOLES) return Optional.empty();
        Mixture m = new Mixture();
        m.addSpecies(smiles, mol, Mixture.ROOM_TEMP_K);
        return Optional.of(MoleculeTooltipComponent.fromMixture(m, 1));
    }
}
