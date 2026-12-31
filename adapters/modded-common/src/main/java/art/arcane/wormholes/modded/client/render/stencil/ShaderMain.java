package art.arcane.wormholes.modded.client.render.stencil;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Runs code after the {@code main} of a shader, also when that returns early. */
final class ShaderMain {
    private static final Pattern MAIN = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void\\s*)?\\)");

    private ShaderMain() {
    }

    /** Where the only {@code main} starts, or -1 when there is none or more than one. */
    static int position(String source) {
        Matcher main = MAIN.matcher(source);
        if (!main.find()) {
            return -1;
        }
        int start = main.start();
        return main.find() ? -1 : start;
    }

    static Optional<String> wrap(String source, String epilogue) {
        if (position(source) < 0) {
            return Optional.empty();
        }
        return Optional.of(MAIN.matcher(source).replaceFirst("void wormholes_main()")
            + "\nvoid main() {\n    wormholes_main();\n" + epilogue + "}\n");
    }
}
