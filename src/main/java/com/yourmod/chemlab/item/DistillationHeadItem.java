package com.yourmod.chemlab.item;

import com.yourmod.chemlab.core.model.CondenserType;

/**
 * 75° 磨口蒸馏头（带温度计插管）：
 * 装到圆底烧瓶或三颈烧瓶中口，实现高选择性精密分馏；
 * 配合循环水真空泵可实现低温减压蒸馏提纯高沸点有机物。
 */
public class DistillationHeadItem extends CondenserItem {
    public DistillationHeadItem(Properties properties) {
        super(CondenserType.DISTILLATION_HEAD, properties);
    }
}
