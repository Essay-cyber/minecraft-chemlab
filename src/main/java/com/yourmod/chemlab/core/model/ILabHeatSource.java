package com.yourmod.chemlab.core.model;

/**
 * 实验室通用加热/控温热源接口：
 * 电热套、加热磁力搅拌器、恒温水浴锅、油浴/沙浴、酒精灯均实现此接口，
 * 让圆底烧瓶、三口烧瓶、茄形瓶、锥形瓶、烧杯、索氏提取器、升华装置都能无缝联动控温与磁力搅拌。
 */
public interface ILabHeatSource {
    /** 当前是否正在加热运行 */
    boolean isHeatingActive();

    /** 有效目标温度（K）；关闭时为室温 */
    double getEffectiveTargetTempK();

    /** 是否具备磁力搅拌驱动且当前处于开启状态 */
    default boolean isMagneticStirringActive() {
        return false;
    }

    /** 磁力搅拌转速（RPM） */
    default int getMagneticStirRpm() {
        return 0;
    }

    /** 热源最高安全温度（°C） */
    default double getMaxTempC() {
        return 350.0;
    }

    /** 热源简短中文名称（供温度计与 UI 提示使用） */
    default String getHeaterLabel() {
        return "加热装置";
    }
}
