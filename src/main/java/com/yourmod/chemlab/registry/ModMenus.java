package com.yourmod.chemlab.registry;

import com.yourmod.chemlab.ChemLabMod;
import com.yourmod.chemlab.menu.GasCylinderMenu;
import com.yourmod.chemlab.menu.GloveboxMenu;
import com.yourmod.chemlab.menu.HeatingMantleMenu;
import com.yourmod.chemlab.menu.LabInstrumentMenu;
import com.yourmod.chemlab.menu.LabStorageMenu;
import com.yourmod.chemlab.menu.PigReceiverMenu;
import com.yourmod.chemlab.menu.ReactionFlaskMenu;
import com.yourmod.chemlab.menu.RotaryEvaporatorMenu;
import com.yourmod.chemlab.menu.SeparatoryFunnelMenu;
import com.yourmod.chemlab.menu.ThreeNeckFlaskMenu;
import com.yourmod.chemlab.menu.VacuumFiltrationMenu;
import com.yourmod.chemlab.menu.VacuumPumpMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public final class ModMenus {
    private ModMenus() {}

    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(ForgeRegistries.MENU_TYPES, ChemLabMod.MOD_ID);

    public static final RegistryObject<MenuType<HeatingMantleMenu>> HEATING_MANTLE =
            MENUS.register("heating_mantle", () -> IForgeMenuType.create(HeatingMantleMenu::new));

    public static final RegistryObject<MenuType<ReactionFlaskMenu>> REACTION_FLASK =
            MENUS.register("reaction_flask", () -> IForgeMenuType.create(ReactionFlaskMenu::new));

    public static final RegistryObject<MenuType<ThreeNeckFlaskMenu>> THREE_NECK_FLASK =
            MENUS.register("three_neck_flask", () -> IForgeMenuType.create(ThreeNeckFlaskMenu::new));

    public static final RegistryObject<MenuType<SeparatoryFunnelMenu>> SEPARATORY_FUNNEL =
            MENUS.register("separatory_funnel", () -> IForgeMenuType.create(SeparatoryFunnelMenu::new));

    public static final RegistryObject<MenuType<VacuumPumpMenu>> VACUUM_PUMP =
            MENUS.register("vacuum_pump", () -> IForgeMenuType.create(VacuumPumpMenu::new));

    public static final RegistryObject<MenuType<LabStorageMenu>> LAB_STORAGE =
            MENUS.register("lab_storage", () -> IForgeMenuType.create(LabStorageMenu::fromNetwork));

    public static final RegistryObject<MenuType<VacuumFiltrationMenu>> VACUUM_FILTRATION =
            MENUS.register("vacuum_filtration", () -> IForgeMenuType.create(VacuumFiltrationMenu::new));

    public static final RegistryObject<MenuType<RotaryEvaporatorMenu>> ROTARY_EVAPORATOR =
            MENUS.register("rotary_evaporator", () -> IForgeMenuType.create(RotaryEvaporatorMenu::new));

    public static final RegistryObject<MenuType<PigReceiverMenu>> PIG_RECEIVER =
            MENUS.register("pig_receiver", () -> IForgeMenuType.create(PigReceiverMenu::new));

    public static final RegistryObject<MenuType<GasCylinderMenu>> GAS_CYLINDER =
            MENUS.register("gas_cylinder", () -> IForgeMenuType.create(GasCylinderMenu::new));

    public static final RegistryObject<MenuType<GloveboxMenu>> GLOVEBOX =
            MENUS.register("glovebox", () -> IForgeMenuType.create(GloveboxMenu::new));

    public static final RegistryObject<MenuType<LabInstrumentMenu>> LAB_INSTRUMENT =
            MENUS.register("lab_instrument", () -> IForgeMenuType.create(LabInstrumentMenu::new));
}
