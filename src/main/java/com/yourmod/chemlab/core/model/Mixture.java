package com.yourmod.chemlab.core.model;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.util.*;

/**
 * 容器内的化学混合物状态（烧瓶、试剂瓶、分液漏斗通用）
 * 所有物质以 Canonical SMILES -> 摩尔数 的形式存储，支持直接序列化到 MC 1.20.1 NBT
 */
public class Mixture {
    public static final double ROOM_TEMP_K = 298.15;
    public static final double ATM_PRESSURE_PA = 101_325.0;
    public static final double EPSILON_MOLES = 1e-6;
    public static final String WATER_SMILES = "O";

    private final Map<String, Double> moles = new LinkedHashMap<>();
    private final Set<String> catalysts = new LinkedHashSet<>();
    private double temperatureK = ROOM_TEMP_K;
    private double pressurePa = ATM_PRESSURE_PA;
    private boolean inertAtmosphere = false;

    public boolean isEmpty() {
        return moles.isEmpty();
    }

    public Set<String> getPresentSpecies() {
        return Collections.unmodifiableSet(moles.keySet());
    }

    public Map<String, Double> getMolesView() {
        return Collections.unmodifiableMap(moles);
    }

    public Set<String> getCatalystsView() {
        return Collections.unmodifiableSet(catalysts);
    }

    public double getMoles(String smiles) {
        return moles.getOrDefault(smiles, 0.0);
    }

    /** Preserve fractional coproducts below the UI/transfer threshold. */
    public void applyReactionDelta(Map<String,Double> net) {
        for (var e:net.entrySet()) {
            double amount=getMoles(e.getKey())+e.getValue();
            if (!Double.isFinite(amount) || amount < -1e-12)
                throw new IllegalArgumentException("Invalid reaction inventory for "+e.getKey());
        }
        net.forEach((s,delta)->{
            double amount=getMoles(s)+delta;
            if (amount<=1e-12) moles.remove(s);
            else moles.put(s,amount);
        });
    }

    public double getTotalMoles() {
        double sum = 0.0;
        for (double v : moles.values()) sum += v;
        return sum;
    }

    public boolean hasWater() {
        return getMoles(WATER_SMILES) > 1e-4;
    }

    public double getTemperatureK() {
        return temperatureK;
    }

    public void setTemperatureK(double tempK) {
        if (!Double.isFinite(tempK)) return;
        this.temperatureK = Math.max(77.0, Math.min(tempK, 2500.0));
    }

    public double getPressurePa() {
        return pressurePa;
    }

    public void setPressurePa(double pressurePa) {
        if (!Double.isFinite(pressurePa)) return;
        this.pressurePa = Math.max(100.0, pressurePa);
    }

    public boolean isInertAtmosphere() {
        return inertAtmosphere;
    }

    public void setInertAtmosphere(boolean inertAtmosphere) {
        this.inertAtmosphere = inertAtmosphere;
    }

    /** 加入指定摩尔数的化学物质（自动混合温度） */
    public void addSpecies(String smiles, double amountMol, double incomingTempK) {
        if (!Double.isFinite(amountMol) || amountMol <= EPSILON_MOLES || smiles == null || smiles.isBlank()) return;
        double safeTemp = Double.isFinite(incomingTempK) ? Math.max(77.0, Math.min(incomingTempK, 2500.0)) : ROOM_TEMP_K;
        double oldTotal = getTotalMoles();
        if (oldTotal > EPSILON_MOLES) {
            this.temperatureK = Math.max(77.0, Math.min(2500.0,
                    (oldTotal * this.temperatureK + amountMol * safeTemp) / (oldTotal + amountMol)));
        } else {
            this.temperatureK = safeTemp;
        }
        moles.merge(smiles, amountMol, Double::sum);
    }

    /** 消耗指定摩尔数，低于精度阈值时自动清除键 */
    public void consumeSpecies(String smiles, double amountMol) {
        if (amountMol <= 0) return;
        double current = getMoles(smiles);
        double remain = current - amountMol;
        if (remain <= EPSILON_MOLES) {
            moles.remove(smiles);
        } else {
            moles.put(smiles, remain);
        }
    }

    public void addCatalyst(String catalystId) {
        if (catalystId != null && !catalystId.isBlank()) {
            catalysts.add(catalystId);
        }
    }

    public void clearCatalysts() {
        catalysts.clear();
    }

    /** 将另一份混合物全部倒入当前容器 */
    public void mergeFrom(Mixture other) {
        if (other == null || other.isEmpty()) return;
        double otherTemp = other.getTemperatureK();
        for (Map.Entry<String, Double> entry : other.moles.entrySet()) {
            addSpecies(entry.getKey(), entry.getValue(), otherTemp);
        }
        this.catalysts.addAll(other.catalysts);
    }

    /** 按比例抽取一部分混合物（用于移液管、滴液漏斗、倾倒） */
    public Mixture extractFraction(double fraction) {
        double clamped = Math.max(0.0, Math.min(1.0, fraction));
        Mixture extracted = new Mixture();
        extracted.setTemperatureK(this.temperatureK);
        extracted.setInertAtmosphere(this.inertAtmosphere);

        if (clamped <= 0.0 || isEmpty()) return extracted;

        List<String> keys = new ArrayList<>(moles.keySet());
        for (String smiles : keys) {
            double take = moles.get(smiles) * clamped;
            if (take > EPSILON_MOLES) {
                extracted.moles.put(smiles, take);
                consumeSpecies(smiles, take);
            }
        }
        if (clamped >= 1.0 - 1e-9) {
            moles.entrySet().removeIf(e -> e.getValue() <= EPSILON_MOLES);
        }
        return extracted;
    }

    /** 深拷贝一份当前混合物（不改变原容器内容） */
    public Mixture copy() {
        Mixture out = new Mixture();
        out.moles.putAll(this.moles);
        out.catalysts.addAll(this.catalysts);
        out.temperatureK = this.temperatureK;
        out.pressurePa = this.pressurePa;
        out.inertAtmosphere = this.inertAtmosphere;
        return out;
    }

    public void clear() {
        moles.clear();
        catalysts.clear();
        temperatureK = ROOM_TEMP_K;
        pressurePa = ATM_PRESSURE_PA;
    }

    /** 计算加权平均显示颜色（客户端渲染烧瓶液面颜色用） */
    public int computeBlendedColor(java.util.function.Function<String, Integer> colorLookup) {
        if (moles.isEmpty()) return 0xFFFFFF;
        double total = 0, r = 0, g = 0, b = 0;
        for (Map.Entry<String, Double> e : moles.entrySet()) {
            int rgb = colorLookup.apply(e.getKey());
            double w = e.getValue();
            r += ((rgb >> 16) & 0xFF) * w;
            g += ((rgb >> 8) & 0xFF) * w;
            b += (rgb & 0xFF) * w;
            total += w;
        }
        if (total <= EPSILON_MOLES) return 0xFFFFFF;
        int ir = Math.min(255, (int) Math.round(r / total));
        int ig = Math.min(255, (int) Math.round(g / total));
        int ib = Math.min(255, (int) Math.round(b / total));
        return (ir << 16) | (ig << 8) | ib;
    }

    public CompoundTag saveToTag() {
        CompoundTag tag = new CompoundTag();
        CompoundTag speciesTag = new CompoundTag();
        for (Map.Entry<String, Double> entry : moles.entrySet()) {
            if (entry.getValue() > 1e-12) {
                speciesTag.putDouble(entry.getKey(), entry.getValue());
            }
        }
        tag.put("Species", speciesTag);

        ListTag catList = new ListTag();
        for (String cat : catalysts) {
            catList.add(StringTag.valueOf(cat));
        }
        tag.put("Catalysts", catList);
        tag.putDouble("TempK", temperatureK);
        tag.putDouble("PressurePa", pressurePa);
        tag.putBoolean("Inert", inertAtmosphere);
        return tag;
    }

    public void loadFromTag(CompoundTag tag) {
        moles.clear();
        catalysts.clear();
        if (tag == null) return;

        if (tag.contains("Species", Tag.TAG_COMPOUND)) {
            CompoundTag speciesTag = tag.getCompound("Species");
            for (String smiles : speciesTag.getAllKeys()) {
                double amt = speciesTag.getDouble(smiles);
                if (Double.isFinite(amt) && amt > 1e-12) {
                    moles.put(smiles, amt);
                }
            }
        }
        if (tag.contains("Catalysts", Tag.TAG_LIST)) {
            ListTag catList = tag.getList("Catalysts", Tag.TAG_STRING);
            for (int i = 0; i < catList.size(); i++) {
                catalysts.add(catList.getString(i));
            }
        }
        double savedTemp = tag.contains("TempK") ? tag.getDouble("TempK") : ROOM_TEMP_K;
        if (Double.isFinite(savedTemp) && savedTemp > 0.0) {
            setTemperatureK(savedTemp);
        } else {
            this.temperatureK = ROOM_TEMP_K;
        }
        double savedP = tag.contains("PressurePa") ? tag.getDouble("PressurePa") : ATM_PRESSURE_PA;
        if (Double.isFinite(savedP) && savedP > 0.0) {
            setPressurePa(savedP);
        } else {
            this.pressurePa = ATM_PRESSURE_PA;
        }
        this.inertAtmosphere = tag.getBoolean("Inert");
    }
}
