package art.arcane.wormholes.render;

import art.arcane.optics.view.WorldChangeTracker;
import org.bukkit.Location;

import java.util.UUID;

/** Direct vanilla commands can bypass Bukkit block events. Only invalidate their destination. */
record ProjectionEdit(int x, int y, int z, int endX, int endY, int endZ) {
    // Bound listener fan-out and space in the change history for a single command.
    private static final int EXACT_EDIT_CELLS = 64;

    static boolean matches(String command) {
        int start = command.startsWith("/") ? 1 : 0;
        if (command.startsWith("minecraft:", start)) start += "minecraft:".length();
        return command.startsWith("fill ", start) || command.startsWith("setblock ", start);
    }

    static ProjectionEdit parse(String command, Location origin) {
        String text = command.startsWith("/") ? command.substring(1) : command;
        if (text.startsWith("minecraft:")) {
            text = text.substring("minecraft:".length());
        }
        boolean fill = text.startsWith("fill ");
        if (!fill && !text.startsWith("setblock ")) {
            return null;
        }
        // Do not tokenize the block state, component data or optional filter.
        String[] args = text.split(" +", fill ? 8 : 5);
        if (args.length != (fill ? 8 : 5) || args[args.length - 1].isEmpty()) {
            return null;
        }
        try {
            int x = coordinate(args[1], origin.getBlockX());
            int y = coordinate(args[2], origin.getBlockY());
            int z = coordinate(args[3], origin.getBlockZ());
            return fill ? new ProjectionEdit(x, y, z, coordinate(args[4], origin.getBlockX()),
                coordinate(args[5], origin.getBlockY()), coordinate(args[6], origin.getBlockZ()))
                : new ProjectionEdit(x, y, z, x, y, z);
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            return null;
        }
    }

    private static int coordinate(String token, int origin) {
        if (!token.startsWith("~")) return Integer.parseInt(token);
        return token.length() == 1 ? origin : Math.addExact(origin, Integer.parseInt(token.substring(1)));
    }

    void invalidate(WorldChangeTracker tracker, UUID world) {
        int lowX = Math.min(x, endX);
        int lowY = Math.min(y, endY);
        int lowZ = Math.min(z, endZ);
        int highX = Math.max(x, endX);
        int highY = Math.max(y, endY);
        int highZ = Math.max(z, endZ);
        if (lowX < -30_000_000 || highX >= 30_000_000 || lowZ < -30_000_000 || highZ >= 30_000_000
            || lowY < -2048 || highY > 2047) return;
        // Command events precede validation. Bound the work even for a rejected fill.
        long area = (highX - lowX + 1L) * (highZ - lowZ + 1L);
        if (area > 32768L / (highY - lowY + 1L)) return;
        if (area * (highY - lowY + 1L) <= EXACT_EDIT_CELLS) {
            for (int bx = lowX; bx <= highX; bx++) {
                for (int bz = lowZ; bz <= highZ; bz++) {
                    for (int by = lowY; by <= highY; by++) {
                        tracker.markChanged(world, bx, by, bz);
                    }
                }
            }
            return;
        }
        for (int cx = lowX >> 4; cx <= highX >> 4; cx++) {
            for (int cz = lowZ >> 4; cz <= highZ >> 4; cz++) {
                tracker.markChanged(world, cx << 4, cz << 4);
            }
        }
    }
}
