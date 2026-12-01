package art.arcane.wormholes.modded;

import art.arcane.wormholes.modded.mixin.ConnectionChannelAccess;
import io.netty.channel.Channel;
import net.minecraft.network.Connection;

public final class MinecraftConnections {
    private static final String COMPRESS = "compress";
    private static final String DECOMPRESS = "decompress";

    private MinecraftConnections() {
    }

    /** True when the connection crosses a network without vanilla packet compression; in-process connections never qualify. */
    public static boolean uncompressed(Connection connection) {
        if (connection == null || connection.isMemoryConnection()) {
            return false;
        }
        Channel channel = connection instanceof ConnectionChannelAccess access ? access.wormholesChannel() : null;
        return channel != null && channel.pipeline().get(COMPRESS) == null && channel.pipeline().get(DECOMPRESS) == null;
    }
}
