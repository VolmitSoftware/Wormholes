package art.arcane.wormholes.modded.client.render;

/**
 * Geometry of a cut cap: where a view's clip plane slices a block box, and that slice clipped to the rectangle of one
 * of the block's face quads seen along the face direction. Polygons are flat arrays of x, y, z triples.
 */
final class PortalCutGeometry {
    /** Twelve box edges as pairs of corner indices, corner bit 0 = x, bit 1 = y, bit 2 = z. */
    private static final int[] EDGES = {0, 1, 2, 3, 4, 5, 6, 7, 0, 2, 1, 3, 4, 6, 5, 7, 0, 4, 1, 5, 2, 6, 3, 7};
    private static final double EPSILON = 1.0E-9D;

    private PortalCutGeometry() {
    }

    /**
     * The polygon where the plane {@code n . p + w = 0} crosses the box, ordered counter-clockwise seen from the side
     * the normal points away from, so its front faces {@code -n}. Writes at most six vertices to {@code out} and returns
     * how many; fewer than three means the plane misses the box or only touches an edge.
     */
    static int slice(double nx, double ny, double nz, double w, double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
                     double[] out) {
        double[] corners = new double[24];
        double[] distances = new double[8];
        for (int corner = 0; corner < 8; corner++) {
            double x = (corner & 1) == 0 ? minX : maxX;
            double y = (corner & 2) == 0 ? minY : maxY;
            double z = (corner & 4) == 0 ? minZ : maxZ;
            corners[corner * 3] = x;
            corners[corner * 3 + 1] = y;
            corners[corner * 3 + 2] = z;
            distances[corner] = nx * x + ny * y + nz * z + w;
        }
        int count = 0;
        for (int edge = 0; edge < EDGES.length; edge += 2) {
            int a = EDGES[edge];
            int b = EDGES[edge + 1];
            double da = distances[a];
            double db = distances[b];
            if (da > 0.0D == db > 0.0D || da == db) {
                continue;
            }
            double t = da / (da - db);
            count = addUnique(out, count, corners[a * 3] + (corners[b * 3] - corners[a * 3]) * t,
                corners[a * 3 + 1] + (corners[b * 3 + 1] - corners[a * 3 + 1]) * t,
                corners[a * 3 + 2] + (corners[b * 3 + 2] - corners[a * 3 + 2]) * t);
        }
        if (count < 3) {
            return 0;
        }
        return order(out, count, -nx, -ny, -nz);
    }

    /**
     * Clips the polygon to {@code low <= coordinate(axis) <= high}, axis 0, 1 or 2, keeping its winding. Writes the
     * result to {@code out} and returns its vertex count.
     */
    static int clip(double[] polygon, int count, int axis, double low, double high, double[] out) {
        double[] scratch = new double[(count + 2) * 3];
        int clipped = clipSide(polygon, count, axis, low, 1.0D, scratch);
        return clipSide(scratch, clipped, axis, high, -1.0D, out);
    }

    /**
     * Bilinear weights of the point {@code (s, t)} inside the quad whose four corners are {@code (qs[i], qt[i])} in
     * order around it, so that each attribute is the weighted sum of the corners' values.
     */
    static void weights(double[] qs, double[] qt, double s, double t, double[] out) {
        double[] parameters = new double[2];
        inverseBilinear(qs, qt, s, t, parameters);
        double a = parameters[0];
        double b = parameters[1];
        out[0] = (1.0D - a) * (1.0D - b);
        out[1] = a * (1.0D - b);
        out[2] = a * b;
        out[3] = (1.0D - a) * b;
    }

    private static void inverseBilinear(double[] qs, double[] qt, double s, double t, double[] out) {
        double a = 0.5D;
        double b = 0.5D;
        for (int iteration = 0; iteration < 8; iteration++) {
            double ps = (1 - a) * (1 - b) * qs[0] + a * (1 - b) * qs[1] + a * b * qs[2] + (1 - a) * b * qs[3];
            double pt = (1 - a) * (1 - b) * qt[0] + a * (1 - b) * qt[1] + a * b * qt[2] + (1 - a) * b * qt[3];
            double dsa = (1 - b) * (qs[1] - qs[0]) + b * (qs[2] - qs[3]);
            double dta = (1 - b) * (qt[1] - qt[0]) + b * (qt[2] - qt[3]);
            double dsb = (1 - a) * (qs[3] - qs[0]) + a * (qs[2] - qs[1]);
            double dtb = (1 - a) * (qt[3] - qt[0]) + a * (qt[2] - qt[1]);
            double determinant = dsa * dtb - dsb * dta;
            if (Math.abs(determinant) < EPSILON) {
                break;
            }
            double es = s - ps;
            double et = t - pt;
            a += (es * dtb - et * dsb) / determinant;
            b += (dsa * et - dta * es) / determinant;
        }
        out[0] = Math.clamp(a, 0.0D, 1.0D);
        out[1] = Math.clamp(b, 0.0D, 1.0D);
    }

    private static int clipSide(double[] polygon, int count, int axis, double bound, double sign, double[] out) {
        int written = 0;
        for (int index = 0; index < count; index++) {
            int next = (index + 1) % count;
            double current = (polygon[index * 3 + axis] - bound) * sign;
            double following = (polygon[next * 3 + axis] - bound) * sign;
            if (current >= 0.0D) {
                written = put(out, written, polygon[index * 3], polygon[index * 3 + 1], polygon[index * 3 + 2]);
            }
            if (current >= 0.0D != following >= 0.0D && current != following) {
                double t = current / (current - following);
                written = put(out, written, polygon[index * 3] + (polygon[next * 3] - polygon[index * 3]) * t,
                    polygon[index * 3 + 1] + (polygon[next * 3 + 1] - polygon[index * 3 + 1]) * t,
                    polygon[index * 3 + 2] + (polygon[next * 3 + 2] - polygon[index * 3 + 2]) * t);
            }
        }
        return written;
    }

    private static int put(double[] out, int count, double x, double y, double z) {
        out[count * 3] = x;
        out[count * 3 + 1] = y;
        out[count * 3 + 2] = z;
        return count + 1;
    }

    private static int addUnique(double[] out, int count, double x, double y, double z) {
        for (int index = 0; index < count; index++) {
            if (Math.abs(out[index * 3] - x) < 1.0E-7D && Math.abs(out[index * 3 + 1] - y) < 1.0E-7D && Math.abs(out[index * 3 + 2] - z) < 1.0E-7D) {
                return count;
            }
        }
        return put(out, count, x, y, z);
    }

    /** Sorts a convex polygon's vertices by angle around its centre, counter-clockwise about {@code (fx, fy, fz)}. */
    private static int order(double[] polygon, int count, double fx, double fy, double fz) {
        double cx = 0.0D;
        double cy = 0.0D;
        double cz = 0.0D;
        for (int index = 0; index < count; index++) {
            cx += polygon[index * 3];
            cy += polygon[index * 3 + 1];
            cz += polygon[index * 3 + 2];
        }
        cx /= count;
        cy /= count;
        cz /= count;
        double ax;
        double ay;
        double az;
        if (Math.abs(fx) < 0.9D) {
            ax = 0.0D;
            ay = -fz;
            az = fy;
        } else {
            ax = fz;
            ay = 0.0D;
            az = -fx;
        }
        double length = Math.sqrt(ax * ax + ay * ay + az * az);
        ax /= length;
        ay /= length;
        az /= length;
        double bx = fy * az - fz * ay;
        double by = fz * ax - fx * az;
        double bz = fx * ay - fy * ax;
        double[] angles = new double[count];
        for (int index = 0; index < count; index++) {
            double dx = polygon[index * 3] - cx;
            double dy = polygon[index * 3 + 1] - cy;
            double dz = polygon[index * 3 + 2] - cz;
            angles[index] = Math.atan2(dx * bx + dy * by + dz * bz, dx * ax + dy * ay + dz * az);
        }
        for (int index = 1; index < count; index++) {
            double angle = angles[index];
            double x = polygon[index * 3];
            double y = polygon[index * 3 + 1];
            double z = polygon[index * 3 + 2];
            int slot = index - 1;
            while (slot >= 0 && angles[slot] > angle) {
                angles[slot + 1] = angles[slot];
                polygon[(slot + 1) * 3] = polygon[slot * 3];
                polygon[(slot + 1) * 3 + 1] = polygon[slot * 3 + 1];
                polygon[(slot + 1) * 3 + 2] = polygon[slot * 3 + 2];
                slot--;
            }
            angles[slot + 1] = angle;
            polygon[(slot + 1) * 3] = x;
            polygon[(slot + 1) * 3 + 1] = y;
            polygon[(slot + 1) * 3 + 2] = z;
        }
        return count;
    }
}
