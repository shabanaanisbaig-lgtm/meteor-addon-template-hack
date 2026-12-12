package com.example.addon;

import com.example.addon.modules.ModuleExample;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.item.Items;

public class AddonTemplate extends MeteorAddon {
    public static final Category VISUALS = new Category("Visuals", Items.AMETHYST_SHARD.getDefaultStack());

    @Override
    public void onInitialize() {
        Modules.get().add(new ModuleExample());
    }

    @Override
    public void onRegisterCategories() {
        Modules.registerCategory(VISUALS);
    }

    @Override
    public String getPackage() {
        return "com.example.addon";
    }
}
