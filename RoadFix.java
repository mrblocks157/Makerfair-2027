import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.*;

/**
 * Handles roads drawn on top of contour lines.
 *
 * Problem: a road covers every contour it crosses, leaving a gap, so flood fill leaks
 * along the road and many bands merge into one region.
 *
 * Fix:
 *  1. Find road pixels by color (light pink, more blue than the tan background).
 *  2. Treat roads as walls while flood filling, so nothing leaks along them.
 *  3. Glue back together the pieces of the SAME band that the road cut apart.
 *     Two regions facing each other across a road are the same band if they touch along a
 *     long stretch of road. Where a contour crosses the road, the two bands only touch for a
 *     few pixels, so they are not glued. Gluing uses union-find.
 */
public class RoadFix {

    /**
     * true = road pixel. Light and pinkish: blue close to green, red bright.
     * The white halos around labels have the same color, so only pieces that stretch at
     * least minLength pixels (width or height) count as road.
     */
    public static boolean[][] roadMask(String path, int grow, int minLength) throws Exception {
        BufferedImage img = ImageIO.read(new File(path));
        int h = img.getHeight(), w = img.getWidth();
        boolean[][] m = new boolean[h][w];
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                int rgb = img.getRGB(c, r);
                int R = (rgb >> 16) & 255, G = (rgb >> 8) & 255, B = rgb & 255;
                m[r][c] = (B - G > -12) && R > 205;
            }
        m = keepLong(m, minLength);                    // drop label halos: roads are long, labels are short
        for (int t = 0; t < grow; t++) {               // widen a little to cover anti-aliased edges
            boolean[][] out = new boolean[h][w];
            for (int r = 0; r < h; r++)
                for (int c = 0; c < w; c++) {
                    if (!m[r][c]) continue;
                    for (int dr = -1; dr <= 1; dr++)
                        for (int dc = -1; dc <= 1; dc++) {
                            int rr = r + dr, cc = c + dc;
                            if (rr >= 0 && rr < h && cc >= 0 && cc < w) out[rr][cc] = true;
                        }
                }
            m = out;
        }
        return m;
    }

    /** Keep only 8-connected pieces whose bounding box is at least minLength wide or tall. */
    private static boolean[][] keepLong(boolean[][] m, int minLength) {
        int h = m.length, w = m[0].length;
        boolean[][] out = new boolean[h][w];
        boolean[][] seen = new boolean[h][w];
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                if (!m[r][c] || seen[r][c]) continue;
                List<int[]> piece = new ArrayList<>();
                ArrayDeque<int[]> q = new ArrayDeque<>();
                q.add(new int[]{r, c});
                seen[r][c] = true;
                int r0 = r, r1 = r, c0 = c, c1 = c;
                while (!q.isEmpty()) {
                    int[] p = q.poll();
                    piece.add(p);
                    r0 = Math.min(r0, p[0]); r1 = Math.max(r1, p[0]);
                    c0 = Math.min(c0, p[1]); c1 = Math.max(c1, p[1]);
                    for (int dr = -1; dr <= 1; dr++)
                        for (int dc = -1; dc <= 1; dc++) {
                            int rr = p[0] + dr, cc = p[1] + dc;
                            if (rr >= 0 && rr < h && cc >= 0 && cc < w && m[rr][cc] && !seen[rr][cc]) {
                                seen[rr][cc] = true;
                                q.add(new int[]{rr, cc});
                            }
                        }
                }
                if (Math.max(r1 - r0, c1 - c0) >= minLength)
                    for (int[] p : piece) out[p[0]][p[1]] = true;
            }
        return out;
    }

    /** Lines plus roads, as one wall mask for flood fill. Road pixels are not contour ink. */
    public static double[][] wallsWithRoads(double[][] lines, boolean[][] road) {
        int h = lines.length, w = lines[0].length;
        double[][] out = new double[h][w];
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) out[r][c] = (lines[r][c] == 1 || road[r][c]) ? 1 : 0;
        return out;
    }

    /**
     * Glue regions that face each other across a road along at least `minContact` road pixels.
     * Rewrites label in place and returns how many pairs were glued.
     */
    public static int glueAcrossRoads(int[][] label, boolean[][] road, int reach, int minContact) {
        int h = label.length, w = label[0].length;
        Map<Long, Integer> contact = new HashMap<>();
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                if (!road[r][c]) continue;
                Set<Integer> near = new HashSet<>();
                for (int dr = -reach; dr <= reach; dr++)
                    for (int dc = -reach; dc <= reach; dc++) {
                        int rr = r + dr, cc = c + dc;
                        if (rr >= 0 && rr < h && cc >= 0 && cc < w && label[rr][cc] > 0) near.add(label[rr][cc]);
                    }
                if (near.size() != 2) continue;          // only clean spots with one region on each side
                Iterator<Integer> it = near.iterator();
                int a = it.next(), b = it.next();
                contact.merge(key(a, b), 1, Integer::sum);
            }

        // union-find over region ids
        int max = 0;
        for (int[] row : label) for (int id : row) max = Math.max(max, id);
        int[] parent = new int[max + 1];
        for (int i = 0; i <= max; i++) parent[i] = i;
        int glued = 0;
        for (var e : contact.entrySet()) {
            if (e.getValue() < minContact) continue;
            int a = (int) (e.getKey() >> 32), b = (int) (e.getKey() & 0xffffffffL);
            int ra = find(parent, a), rb = find(parent, b);
            if (ra != rb) { parent[ra] = rb; glued++; }
        }
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++)
                if (label[r][c] > 0) label[r][c] = find(parent, label[r][c]);
        System.out.println("Road contacts: " + contact.size() + ", glued: " + glued);
        return glued;
    }

    /** Road pixels: let smoothing fill them in from both sides. */
    public static void freeRoads(int[][] label, boolean[][] road) {
        for (int r = 0; r < label.length; r++)
            for (int c = 0; c < label[0].length; c++)
                if (road[r][c]) label[r][c] = ContourLoader.FREE;
    }

    private static int find(int[] p, int x) {
        while (p[x] != x) { p[x] = p[p[x]]; x = p[x]; }
        return x;
    }

    private static long key(int a, int b) {
        int lo = Math.min(a, b), hi = Math.max(a, b);
        return ((long) lo << 32) | hi;
    }
}
 