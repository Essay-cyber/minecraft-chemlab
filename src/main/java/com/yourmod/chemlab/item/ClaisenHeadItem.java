package com.yourmod.chemlab.item;

import com.yourmod.chemlab.core.model.CondenserType;

/**
 * 双颈克莱森减压蒸馏头（带防暴沸拉丝毛细管与测温口）：
 * 装到圆底烧瓶或三颈烧瓶主口，专用于低温减压蒸馏（防暴沸、防冲料、高馏分效率），
 * 搭配三口猪头真空接收器与减压冷阱即可完成连续减压分馏。
 */
public class ClaisenHeadItem extends CondenserItem {
    public ClaisenHeadItem(Properties properties) {
        super(CondenserType.CLAISEN_HEAD, properties);
    }
}
