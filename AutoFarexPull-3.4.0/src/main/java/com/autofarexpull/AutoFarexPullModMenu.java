package com.autofarexpull;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

/**
 * Optional Mod Menu integration. This class is only loaded when Mod Menu is installed.
 */
@Environment(EnvType.CLIENT)
public final class AutoFarexPullModMenu implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return AutoFarexPull::createModMenuScreen;
    }
}
