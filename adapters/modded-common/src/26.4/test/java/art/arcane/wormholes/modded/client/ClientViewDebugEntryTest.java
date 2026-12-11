package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.modded.MinecraftTestBase;
import net.minecraft.client.gui.components.debug.DebugScreenDisplayer;
import net.minecraft.client.gui.components.debug.DebugScreenEntry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.WritableRegistry;
import net.minecraft.resources.ResourceKey;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

public class ClientViewDebugEntryTest extends MinecraftTestBase {
    @Test
    @SuppressWarnings("unchecked")
    public void bootstrappedEntriesShowTheLinesBoundAfterRegistration() {
        WritableRegistry<DebugScreenEntry> registry = mock(WritableRegistry.class);
        ClientViewDebugEntry.bootstrap(registry);
        ArgumentCaptor<DebugScreenEntry> status = ArgumentCaptor.forClass(DebugScreenEntry.class);
        ArgumentCaptor<DebugScreenEntry> detail = ArgumentCaptor.forClass(DebugScreenEntry.class);
        verify(registry).register(eq(ClientViewDebugEntry.STATUS_ID), status.capture(), any(RegistrationInfo.class));
        verify(registry).register(eq(ClientViewDebugEntry.DETAIL_ID), detail.capture(), any(RegistrationInfo.class));
        List<String> summaryLines = List.of("summary");
        List<String> detailLines = List.of("detail", "more");
        ClientViewDebugEntry.bind(() -> summaryLines, () -> detailLines);
        DebugScreenDisplayer statusDisplayer = mock(DebugScreenDisplayer.class);
        DebugScreenDisplayer detailDisplayer = mock(DebugScreenDisplayer.class);
        status.getValue().display(statusDisplayer, null, null, null);
        detail.getValue().display(detailDisplayer, null, null, null);
        verify(statusDisplayer).addToGroup(ClientViewDebugEntry.GROUP, summaryLines);
        verify(detailDisplayer).addToGroup(ClientViewDebugEntry.GROUP, detailLines);
    }

    @Test
    public void entryKeysLiveInTheWormholesNamespace() {
        ResourceKey<DebugScreenEntry> status = ClientViewDebugEntry.STATUS_ID;
        assertEquals("wormholes:status", status.identifier().toString());
        assertEquals("wormholes:status_detail", ClientViewDebugEntry.DETAIL_ID.identifier().toString());
    }
}
