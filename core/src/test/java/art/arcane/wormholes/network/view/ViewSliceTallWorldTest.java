package art.arcane.wormholes.network.view;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

final class ViewSliceTallWorldTest {
    private static final int TALLEST_WORLD_HEIGHT = 4064;
    private static final int TALLEST_WORLD_MIN_Y = -2032;

    @Test
    void aFullColumnOfTheTallestWorldRoundTrips() throws IOException {
        ViewSlice slice = column(TALLEST_WORLD_HEIGHT);
        assertEquals(ViewSlice.MAX_CELLS, slice.cellCount());

        ViewSlice decoded = ViewSlice.read(new DataInputStream(new ByteArrayInputStream(encode(slice))));

        assertEquals(slice.cellCount(), decoded.cellCount());
        assertEquals(slice.contentHash(), decoded.contentHash());
    }

    @Test
    void aColumnTallerThanAnyWorldIsRefused() throws IOException {
        byte[] encoded = encode(column(TALLEST_WORLD_HEIGHT + 1));

        assertThrows(IOException.class, () -> ViewSlice.read(new DataInputStream(new ByteArrayInputStream(encoded))));
    }

    private static ViewSlice column(int sizeY) {
        int cells = 16 * sizeY * 16;
        int gridLength = ViewSlice.biomeGridSpan(0, 16) * ViewSlice.biomeGridSpan(TALLEST_WORLD_MIN_Y, sizeY) * ViewSlice.biomeGridSpan(0, 16);
        short[] indices = new short[cells];
        for (int i = 0; i < cells; i++) {
            indices[i] = (short) (i % 2);
        }
        return new ViewSlice(0, TALLEST_WORLD_MIN_Y, 0, 16, sizeY, 16, List.of("minecraft:air", "minecraft:stone"),
            indices, new byte[cells], List.of("minecraft:plains"), new short[gridLength]);
    }

    private static byte[] encode(ViewSlice slice) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        slice.write(new DataOutputStream(buffer));
        return buffer.toByteArray();
    }
}
