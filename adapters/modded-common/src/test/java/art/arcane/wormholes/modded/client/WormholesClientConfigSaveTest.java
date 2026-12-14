package art.arcane.wormholes.modded.client;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Path;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public class WormholesClientConfigSaveTest {
    @Rule
    public TemporaryFolder directory = new TemporaryFolder();

    @Test
    public void everyRevealModePersistsIndependentlyOfTheCloseEffect() throws Exception {
        Path configDirectory = directory.newFolder().toPath();
        WormholesClientConfig config = WormholesClientConfig.load(configDirectory);
        for (var mode : WormholesClientConfig.OpenAnimation.values()) {
            for (boolean dissolve : new boolean[] {true, false}) {
                config.portalOpenAnimation = mode.key();
                config.portalDissolveOnClose = dissolve;
                config.save(configDirectory);
                var loaded = WormholesClientConfig.load(configDirectory);
                assertEquals(mode, loaded.openAnimation());
                assertEquals(dissolve, loaded.portalDissolveOnClose);
            }
        }
        config.portalOpenAnimation = "unknown";
        assertThrows(IllegalArgumentException.class, config::normalize);
    }

    @Test
    public void savedSettingsLoadBackUnchanged() throws Exception {
        Path configDirectory = directory.newFolder().toPath();
        WormholesClientConfig edited = WormholesClientConfig.load(configDirectory);
        assertEquals(WormholesClientConfig.OpenAnimation.TEAR, edited.openAnimation());
        assertEquals(true, edited.portalDissolveOnClose);
        edited.portalOpenAnimation = "iris";
        edited.portalDissolveOnClose = false;
        edited.shadedViewScale = 0.75D;
        edited.nestedViewScale = 0.25D;
        edited.clientMirror = false;
        edited.portalShapeSubdivisions = 12;
        edited.portalEdgeFeather = 1.5D;
        edited.save(configDirectory);

        WormholesClientConfig loaded = WormholesClientConfig.load(configDirectory);
        assertEquals(WormholesClientConfig.OpenAnimation.IRIS, loaded.openAnimation());
        assertEquals(false, loaded.portalDissolveOnClose);
        assertEquals(0.75D, loaded.shadedViewScale, 0.0D);
        assertEquals(0.25D, loaded.nestedViewScale, 0.0D);
        assertEquals(false, loaded.clientMirror);
        assertEquals(12, loaded.portalShapeSubdivisions);
        assertEquals(1.5D, loaded.portalEdgeFeather, 0.0D);
    }
}
