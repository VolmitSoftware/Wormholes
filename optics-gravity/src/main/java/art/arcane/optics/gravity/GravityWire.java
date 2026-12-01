package art.arcane.optics.gravity;

import art.arcane.optics.crossing.GravityEase;
import art.arcane.optics.crossing.GravityRotations;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

/**
 * The {@code optics:gravity} payload: protocol, entity id, folded frame, the frame it eases from, the ease start tick,
 * the ease length and the turn flags.
 */
public final class GravityWire {
    public static final String CHANNEL = "optics:gravity";
    public static final int PROTOCOL = 1;

    private GravityWire() {
    }

    public static byte[] encode(int entityId, GravityEase ease, int flags) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(24);
        try (DataOutputStream output = new DataOutputStream(bytes)) {
            output.writeByte(PROTOCOL);
            output.writeInt(entityId);
            output.writeByte(GravityRotations.index(ease.to()));
            output.writeByte(GravityRotations.index(ease.from()));
            output.writeLong(ease.startTick());
            output.writeShort(ease.ticks());
            output.writeByte(flags);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return bytes.toByteArray();
    }

    /**
     * Returns null for a payload from a newer protocol than this copy speaks.
     */
    public static Message decode(byte[] data) {
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(data))) {
            int protocol = input.readUnsignedByte();
            if (protocol < 1 || protocol > PROTOCOL) {
                return null;
            }
            int entityId = input.readInt();
            int to = input.readUnsignedByte();
            int from = input.readUnsignedByte();
            long start = input.readLong();
            int ticks = input.readUnsignedShort();
            int flags = input.readUnsignedByte();
            return new Message(entityId, new GravityEase(GravityRotations.frame(from), GravityRotations.frame(to), start, ticks), flags);
        } catch (IOException failure) {
            throw new IllegalArgumentException("Malformed gravity payload", failure);
        }
    }

    public record Message(int entityId, GravityEase ease, int flags) {
    }
}
