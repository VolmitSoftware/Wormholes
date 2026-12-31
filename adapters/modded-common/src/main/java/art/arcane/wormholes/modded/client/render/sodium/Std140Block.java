package art.arcane.wormholes.modded.client.render.sodium;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Where the members of a std140 uniform block end. */
final class Std140Block {
    private static final Pattern COMMENT = Pattern.compile("//[^\\n]*");
    private static final Pattern MEMBER = Pattern.compile("(?:(?:highp|mediump|lowp)\\s+)?([A-Za-z0-9_]+)\\s+[A-Za-z_][A-Za-z0-9_]*");
    private static final Map<String, Layout> LAYOUTS = Map.ofEntries(
        Map.entry("float", new Layout(4, 4)), Map.entry("int", new Layout(4, 4)), Map.entry("uint", new Layout(4, 4)),
        Map.entry("bool", new Layout(4, 4)), Map.entry("vec2", new Layout(8, 8)), Map.entry("ivec2", new Layout(8, 8)),
        Map.entry("uvec2", new Layout(8, 8)), Map.entry("vec3", new Layout(16, 12)), Map.entry("ivec3", new Layout(16, 12)),
        Map.entry("uvec3", new Layout(16, 12)), Map.entry("vec4", new Layout(16, 16)), Map.entry("ivec4", new Layout(16, 16)),
        Map.entry("uvec4", new Layout(16, 16)), Map.entry("mat3", new Layout(16, 48)), Map.entry("mat4", new Layout(16, 64)));

    private Std140Block() {
    }

    /** The first byte after the last member of {@code body}, or -1 when a member's layout is not known. */
    static int end(String body) {
        int offset = 0;
        for (String declaration : COMMENT.matcher(body).replaceAll("").split(";")) {
            String member = declaration.strip();
            if (member.isEmpty()) {
                continue;
            }
            Matcher matcher = MEMBER.matcher(member);
            Layout layout = matcher.matches() ? LAYOUTS.get(matcher.group(1)) : null;
            if (layout == null) {
                return -1;
            }
            offset = align(offset, layout.alignment()) + layout.size();
        }
        return offset;
    }

    static int align(int offset, int alignment) {
        return (offset + alignment - 1) / alignment * alignment;
    }

    private record Layout(int alignment, int size) {
    }
}
