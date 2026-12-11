package art.arcane.wormholes.modded.client;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class WormholesClientConfigStreamedViewPathTest {
    @Rule
    public TemporaryFolder directory = new TemporaryFolder();

    @Test
    public void streamedViewPathDefaultsToPerProjectionAndIsWritten() throws Exception {
        Path configDirectory = directory.newFolder().toPath();
        WormholesClientConfig defaults = WormholesClientConfig.load(configDirectory);
        assertEquals(WormholesClientConfig.StreamedViewPath.PER_PROJECTION, defaults.streamedViewPathMode());
        String written = Files.readString(configDirectory.resolve(WormholesClientConfig.FILE_NAME));
        assertTrue(written, written.contains("streamed-view-path = \"per-projection\""));
    }

    @Test
    public void writtenStreamedViewPathIsReadBack() throws Exception {
        Path configDirectory = directory.newFolder().toPath();
        Files.writeString(configDirectory.resolve(WormholesClientConfig.FILE_NAME), "streamed-view-path = \"per-projection\"\n");
        WormholesClientConfig loaded = WormholesClientConfig.load(configDirectory);
        assertEquals(WormholesClientConfig.StreamedViewPath.PER_PROJECTION, loaded.streamedViewPathMode());
        assertEquals("per-projection", loaded.streamedViewPath);
    }

    @Test
    public void unknownStreamedViewPathIsRefused() throws Exception {
        Path configDirectory = directory.newFolder().toPath();
        Files.writeString(configDirectory.resolve(WormholesClientConfig.FILE_NAME), "streamed-view-path = \"single-pass\"\n");
        assertThrows(IllegalArgumentException.class, () -> WormholesClientConfig.load(configDirectory));
    }

    @Test
    public void everyPathParsesFromItsKey() {
        for (WormholesClientConfig.StreamedViewPath path : WormholesClientConfig.StreamedViewPath.values()) {
            assertEquals(path, WormholesClientConfig.StreamedViewPath.parse(path.key()));
        }
    }

    @Test
    public void aPathChangedInPlaceIsReadWithoutReloading() {
        WormholesClientConfig config = new WormholesClientConfig();
        config.streamedViewPath = WormholesClientConfig.StreamedViewPath.PER_PROJECTION.key();
        assertEquals(WormholesClientConfig.StreamedViewPath.PER_PROJECTION, config.streamedViewPathMode());
        config.streamedViewPath = WormholesClientConfig.StreamedViewPath.PROJECTION_TABLE.key();
        assertEquals(WormholesClientConfig.StreamedViewPath.PROJECTION_TABLE, config.streamedViewPathMode());
        config.streamedViewPath = WormholesClientConfig.StreamedViewPath.MERGED.key();
        assertEquals(WormholesClientConfig.StreamedViewPath.MERGED, config.streamedViewPathMode());
    }

    @Test
    public void writtenMergedPathIsReadBack() throws Exception {
        Path configDirectory = directory.newFolder().toPath();
        Files.writeString(configDirectory.resolve(WormholesClientConfig.FILE_NAME), "streamed-view-path = \"merged\"\n");
        WormholesClientConfig loaded = WormholesClientConfig.load(configDirectory);
        assertEquals(WormholesClientConfig.StreamedViewPath.MERGED, loaded.streamedViewPathMode());
    }
}
