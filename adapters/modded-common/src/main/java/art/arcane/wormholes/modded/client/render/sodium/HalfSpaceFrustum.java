package art.arcane.wormholes.modded.client.render.sodium;

import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.caffeinemc.mods.sodium.client.render.viewport.frustum.Frustum;
import org.joml.FrustumIntersection;
import org.joml.Vector4dc;

/** Another frustum cut by one plane, which keeps {@code ax + by + cz + d >= 0} in camera-relative space. */
public final class HalfSpaceFrustum implements Frustum {
    /** Accepts everything. */
    public static final Frustum OPEN = new Open();

    private final Frustum base;
    private final float a;
    private final float b;
    private final float c;
    private final float d;
    private final float spread;

    private HalfSpaceFrustum(Frustum base, float a, float b, float c, float d) {
        this.base = base;
        this.a = a;
        this.b = b;
        this.c = c;
        this.d = d;
        spread = Math.abs(a) + Math.abs(b) + Math.abs(c);
    }

    /** {@code plane} is in world space. In float it would be blocks off far from the origin, so it moves to the camera first. */
    public static HalfSpaceFrustum of(Frustum base, Vector4dc plane, double cameraX, double cameraY, double cameraZ) {
        double relative = plane.w() + plane.x() * cameraX + plane.y() * cameraY + plane.z() * cameraZ;
        return new HalfSpaceFrustum(base, (float) plane.x(), (float) plane.y(), (float) plane.z(), (float) relative);
    }

    @Override
    public boolean testAab(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        return furthest(minX, minY, minZ, maxX, maxY, maxZ) >= 0.0F && base.testAab(minX, minY, minZ, maxX, maxY, maxZ);
    }

    @Override
    public int intersectAab(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        if (furthest(minX, minY, minZ, maxX, maxY, maxZ) < 0.0F) {
            return FrustumIntersection.OUTSIDE;
        }
        int result = base.intersectAab(minX, minY, minZ, maxX, maxY, maxZ);
        // Sodium skips the tests of every child of an INSIDE node, so a node the plane cuts must not report it.
        return result == FrustumIntersection.INSIDE && nearest(minX, minY, minZ, maxX, maxY, maxZ) < 0.0F
            ? FrustumIntersection.INTERSECT
            : result;
    }

    @Override
    public boolean testSection(float x, float y, float z) {
        return reaches(x, y, z, Viewport.CHUNK_SECTION_PADDED_RADIUS) && base.testSection(x, y, z);
    }

    @Override
    public boolean testSectionExpanded(float x, float y, float z, float extend) {
        return reaches(x, y, z, Viewport.CHUNK_SECTION_PADDED_RADIUS + extend) && base.testSectionExpanded(x, y, z, extend);
    }

    private boolean reaches(float x, float y, float z, float halfSize) {
        return distance(x, y, z) + halfSize * spread >= 0.0F;
    }

    private float furthest(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        return distance(a < 0.0F ? minX : maxX, b < 0.0F ? minY : maxY, c < 0.0F ? minZ : maxZ);
    }

    private float nearest(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        return distance(a < 0.0F ? maxX : minX, b < 0.0F ? maxY : minY, c < 0.0F ? maxZ : minZ);
    }

    private float distance(float x, float y, float z) {
        return a * x + b * y + c * z + d;
    }

    private static final class Open implements Frustum {
        @Override
        public boolean testAab(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
            return true;
        }

        @Override
        public int intersectAab(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
            return FrustumIntersection.INSIDE;
        }

        @Override
        public boolean testSection(float x, float y, float z) {
            return true;
        }

        @Override
        public boolean testSectionExpanded(float x, float y, float z, float extend) {
            return true;
        }
    }
}
