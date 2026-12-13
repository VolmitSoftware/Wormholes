package art.arcane.wormholes.clientgametest;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.wormholes.modded.WormholesModRuntime;
import art.arcane.wormholes.modded.client.ClientMeshSections;
import art.arcane.wormholes.modded.client.ClientPortal;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import art.arcane.wormholes.modded.client.render.stencil.PortalView;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class NativeClientViewAssertions {
    private static final Pattern PENDING_BUILDS = Pattern.compile(" pending=(\\d+)");

    private NativeClientViewAssertions() {
    }

    static int portalKey(BlockPos origin) {
        WormholesClient client = WormholesClient.instance();
        if (client == null) {
            return 0;
        }
        for (ClientPortal portal : client.session().portals().values()) {
            if (!portal.nested() && portal.geometry().originX() == origin.getX()
                && portal.geometry().originY() == origin.getY() && portal.geometry().originZ() == origin.getZ()) {
                return portal.portalKey();
            }
        }
        return 0;
    }

    static int sections(int key) {
        ClientMeshSections.View view = WormholesClient.instance().session().meshes().view(key);
        return view == null ? 0 : view.sectionKeys().size();
    }

    static boolean ready(int key) {
        return key != 0 && sections(key) > 0 && ClientPortalRenderer.instance().available(key);
    }

    /** Whether the client has captured every section its views can show and no mesh build is in flight. */
    static boolean idle() {
        Matcher builds = PENDING_BUILDS.matcher(ClientPortalRenderer.instance().debugLine());
        return WormholesClient.instance().localMeshes().pending() == 0 && builds.find() && Integer.parseInt(builds.group(1)) == 0;
    }

    /** Changes whenever a view gains, loses or replaces a section, whether it came from the stream or a local capture. */
    static long content() {
        long content = 0L;
        for (int key : WormholesClient.instance().session().portals().keySet().toIntArray()) {
            ClientMeshSections.View view = WormholesClient.instance().session().meshes().view(key);
            content = content * 31L + (view == null ? 0L : (long) view.generation() << 40 ^ view.contentRevision());
        }
        return content;
    }

    static boolean drawn(PortalView view) {
        ApertureDescriptor geometry = view.surface().geometry();
        if (PortalBackends.decision().stencilViews()) {
            return PortalStencilRenderer.instance().claims(geometry);
        }
        return ready(portalKey(new BlockPos(geometry.originX(), geometry.originY(), geometry.originZ())))
            && ClientPortalRenderer.instance().drawnViews() > 0;
    }

    static BlockPos display(int key, BlockPos destination) {
        int[] display = new int[3];
        WormholesClient.instance().session().environment(key).transform().cellAligned()
            .cellInto(destination.getX(), destination.getY(), destination.getZ(), display);
        return new BlockPos(display[0], display[1], display[2]);
    }

    static ClientMeshSections.Section section(int key, BlockPos destination) {
        ClientMeshSections.View view = WormholesClient.instance().session().meshes().view(key);
        if (view == null || WormholesClient.instance().session().environment(key) == null) {
            return null;
        }
        return view.section(SectionPos.asLong(display(key, destination)));
    }

    static int cell(int key, BlockPos destination) {
        BlockPos position = display(key, destination);
        return ViewStreamLimits.brickCellIndex(position.getX(), position.getY(), position.getZ());
    }

    static BlockState state(int key, BlockPos destination) {
        ClientMeshSections.Section section = section(key, destination);
        return section == null ? null : section.state(cell(key, destination));
    }

    static int light(int key, BlockPos destination, boolean sky) {
        ClientMeshSections.Section section = section(key, destination);
        return section == null || !section.hasLight() ? -1 : section.light(sky, cell(key, destination));
    }

    static String describe(BlockPos origin, List<BlockPos> samples) {
        WormholesClient client = WormholesClient.instance();
        StringBuilder result = new StringBuilder();
        result.append("native=").append(client.session().nativeSelected()).append(" active=").append(client.session().active());
        result.append(" selected=").append(portalKey(origin)).append(" renderer=").append(ClientPortalRenderer.instance().debugLine());
        for (ClientPortal portal : client.session().portals().values()) {
            int key = portal.portalKey();
            result.append(" portal=").append(key).append(" geometry=").append(portal.geometry());
            result.append(" environment=").append(client.session().environment(key)).append(" sections=").append(sections(key));
            result.append(" available=").append(ClientPortalRenderer.instance().available(key));
            if (client.session().environment(key) == null) {
                continue;
            }
            for (BlockPos position : samples) {
                result.append(" sample=").append(position).append(" display=").append(display(key, position));
                ClientMeshSections.Section section = section(key, position);
                result.append(" state=").append(state(key, position));
                result.append(" tag=").append(section == null ? null : section.blockEntity(cell(key, position)));
            }
        }
        return result.toString();
    }

    static void assertIsolated() {
        if (!WormholesClient.instance().session().nativeSelected() || WormholesClient.instance().tickState().overlay().size() != 0) {
            throw new AssertionError("Native portal rendering mutated the physical-world overlay");
        }
    }

    static List<BlockPos> cells(BlockPos min) {
        List<BlockPos> cells = new ArrayList<>(9);
        for (int x = 0; x < 3; x++) {
            for (int y = 0; y < 3; y++) {
                cells.add(min.offset(x, y, 0));
            }
        }
        return cells;
    }

    static WormholesModRuntime runtime(MinecraftServer server) {
        return Objects.requireNonNull(WormholesModRuntime.forServer(server), "Wormholes runtime is not running on this server");
    }
}
