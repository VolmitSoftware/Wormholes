package art.arcane.wormholes.modded.client.render.metal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A foreign view already has its own atmosphere. Metal needs the distance to the aperture for
 * local fog, but the distance to the visible surface for reprojection and history rejection.
 * Use the centre HDR sample Metal already reads. Alpha below -1 is outside the leaf and DH ranges.
 */
public final class MetalPortalTaa {
    private static final Logger LOGGER = LoggerFactory.getLogger(MetalPortalTaa.class);
    private static final String START = "uint leafCount = 0u;";
    private static final String TAP = "leafCount += uint(s.a > 1.5h);";
    private static final String MOTION = "float4 v4 = float4(ndc, zmax, 1.0);";
    private static final String OUTPUT = "else debug = o.color.rgb;";
    private static volatile boolean available;

    private MetalPortalTaa() {}

    public static boolean available() {
        return available;
    }

    public static String adapt(String source) {
        String result = rewrite(source);
        available = result != source;
        if (available) {
            LOGGER.info("Metal TAA uses destination depth for portal motion");
        } else {
            LOGGER.warn("Unknown Metal TAA layout, keeping aperture depth for foreign views");
        }
        return result;
    }

    static String rewrite(String source) {
        // Leave other versions entirely untouched unless all stages of this layout are present.
        int start = source.indexOf(START);
        int tap = source.indexOf(TAP);
        int motion = source.indexOf(MOTION);
        int output = source.indexOf(OUTPUT);
        if (start < 0 || tap <= start || motion <= tap || output <= motion || source.contains("whPortalAlpha")
            || !source.contains("half4 s = cur.sample(texel, centre, int2(dx - 1, dy - 1));")
            || !source.contains("float4 invWRow =") || !source.contains("o.depth = half4(half(vdNear)")
            || !source.contains("half rescale = exposure.x") || !source.contains("float zmax = max(max(z4.x")) {
            return source;
        }
        return new StringBuilder(source)
            .insert(output + OUTPUT.length(), """

                if (whPortal) {
                    // Keep .r for the next frame's disocclusion test. Final fog reads .gba.
                    float apertureW = dot(invWRow, float4(ndc, whAperture, 1.0));
                    half plane = half(clamp(1.0 / max(apertureW, 1e-6), 0.01, 60000.0));
                    o.depth.gba = half3(1.0h, plane, plane);
                }
                """)
            .insert(motion, """
                bool whPortal = whPortalAlpha <= -2.0h;
                float whAperture = zmax;
                // Same-sky views use the visible surface for both motion and postprocessing.
                if (whPortalAlpha >= -1.75h && whPortalAlpha <= -0.25h) {
                    float rootDepth = (-float(whPortalAlpha) - 0.25) / 1.5;
                    float sqrtDepth = rootDepth * rootDepth;
                    zmax = sqrtDepth * sqrtDepth;
                    z4 = float4(zmax);
                    leafCount = 0u;
                }
                if (whPortal) {
                    zmax = saturate((-float(whPortalAlpha) - 2.0) / 32768.0);
                    z4 = float4(zmax);
                    rescale = 1.0h;
                    leafCount = 0u;
                }
                """)
            .insert(tap, "if (dx == 1 && dy == 1) whPortalAlpha = s.a;\n")
            .insert(start, "half whPortalAlpha = 1.0h;\n")
            .toString();
    }
}
