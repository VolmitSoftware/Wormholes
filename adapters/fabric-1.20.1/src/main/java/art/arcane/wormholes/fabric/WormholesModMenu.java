package art.arcane.wormholes.fabric;

import art.arcane.wormholes.modded.client.menu.WormholesSettingsScreen;
import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/** Opens the Wormholes settings from Mod Menu's mod list. */
public final class WormholesModMenu implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return WormholesSettingsScreen::new;
    }
}
