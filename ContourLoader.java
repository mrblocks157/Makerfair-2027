import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.*;

/**
 * Turns a contour-map image into an elevation grid.
 *
 * Pipeline:
 *   image -> brightness -> line pixels -> regions between lines -> region graph
 *         -> band heights (from two labeled anchors, or from hilltops)
 *         -> pin line pixels -> Laplace smoothing -> elevation grid
 */
public class ContourLoader {

    private static final int[][] DIRS4 = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};

    /** Label for line pixels in a region grid. */
    static final int LINE = 0;
    /** Label for pixels that smoothing may change freely (e.g. inside label text). */
    static final int FREE = -1;

    // =====================================================================
    // Step 1: image -> line pixels
    // =====================================================================

    /** Brightness 0-255 for every pixel. */
    public static double[][] gray(String path) throws Exception {
        BufferedImage img = ImageIO.read(new File(path));
        int h = img.getHeight(), w = img.getWidth();
        double[][] g = new double[h][w];
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                int rgb = img.getRGB(c, r);
                int R = (rgb >> 16) & 255, G = (rgb >> 8) & 255, B = rgb & 255;
                g[r][c] = 0.299 * R + 0.587 * G + 0.114 * B;
            }
        return g;
    }

    /** 1 = line pixel: darker than its neighborhood average by more than `drop`. */
    public static double[][] lines(double[][] g, int radius, double drop) {
        int h = g.length, w = g[0].length;
        double[][] out = new double[h][w];
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                double sum = 0;
                int n = 0;
                for (int dr = -radius; dr <= radius; dr++)
                    for (int dc = -radius; dc <= radius; dc++) {
                        int rr = r + dr, cc = c + dc;
                        if (inside(rr, cc, h, w)) { sum += g[rr][cc]; n++; }
                    }
                out[r][c] = (g[r][c] < sum / n - drop) ? 1 : 0;
            }
        return out;
    }

    /** Grow every line pixel into its 8 neighbors, `times` times. Closes small gaps. */
    public static double[][] dilate(double[][] m, int times) {
        int h = m.length, w = m[0].length;
        for (int t = 0; t < times; t++) {
            double[][] out = new double[h][w];
            for (int r = 0; r < h; r++)
                for (int c = 0; c < w; c++) {
                    if (m[r][c] == 0) continue;
                    for (int dr = -1; dr <= 1; dr++)
                        for (int dc = -1; dc <= 1; dc++)
                            if (inside(r + dr, c + dc, h, w)) out[r + dr][c + dc] = 1;
                }
            m = out;
        }
        return m;
    }

    /** Remove line blobs smaller than minSize pixels (stray dots). */
    public static double[][] removeSpecks(double[][] m, int minSize) {
        int h = m.length, w = m[0].length;
        double[][] out = copy(m);
        boolean[][] seen = new boolean[h][w];
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                if (out[r][c] == 0 || seen[r][c]) continue;
                List<int[]> blob = new ArrayList<>();
                ArrayDeque<int[]> q = new ArrayDeque<>();
                q.add(new int[]{r, c});
                seen[r][c] = true;
                while (!q.isEmpty()) {
                    int[] p = q.poll();
                    blob.add(p);
                    for (int dr = -1; dr <= 1; dr++)
                        for (int dc = -1; dc <= 1; dc++) {
                            int rr = p[0] + dr, cc = p[1] + dc;
                            if (inside(rr, cc, h, w) && out[rr][cc] == 1 && !seen[rr][cc]) {
                                seen[rr][cc] = true;
                                q.add(new int[]{rr, cc});
                            }
                        }
                }
                if (blob.size() < minSize)
                    for (int[] p : blob) out[p[0]][p[1]] = 0;
            }
        return out;
    }

    /** Replace pixels much brighter than their neighborhood (roads) with the neighborhood average. */
    public static double[][] flattenBright(double[][] g, int radius, double rise) {
        int h = g.length, w = g[0].length;
        double[][] out = copy(g);
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                double sum = 0; int n = 0;
                for (int dr = -radius; dr <= radius; dr++)
                    for (int dc = -radius; dc <= radius; dc++)
                        if (inside(r + dr, c + dc, h, w)) { sum += g[r + dr][c + dc]; n++; }
                double avg = sum / n;
                if (g[r][c] > avg + rise) out[r][c] = avg;
            }
        return out;
    }

    // =====================================================================
    // Step 2: regions between lines
    // =====================================================================

    /** Flood fill: each non-line pixel gets a region id (1, 2, 3...). Lines stay LINE (0). */
    public static int[][] labelRegions(double[][] lines) {
        int h = lines.length, w = lines[0].length;
        int[][] label = new int[h][w];
        int next = 1;
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                if (lines[r][c] == 1 || label[r][c] != 0) continue;
                ArrayDeque<int[]> q = new ArrayDeque<>();
                q.add(new int[]{r, c});
                label[r][c] = next;
                while (!q.isEmpty()) {
                    int[] p = q.poll();
                    for (int[] d : DIRS4) {           // 4-connected: can't slip diagonally through a line
                        int rr = p[0] + d[0], cc = p[1] + d[1];
                        if (inside(rr, cc, h, w) && lines[rr][cc] == 0 && label[rr][cc] == 0) {
                            label[rr][cc] = next;
                            q.add(new int[]{rr, cc});
                        }
                    }
                }
                next++;
            }
        System.out.println("Regions found: " + (next - 1));
        return label;
    }

    // =====================================================================
    // Step 3: region graph
    // =====================================================================

    /** graph.get(a) = set of regions one line away from region a. */
    public static Map<Integer, Set<Integer>> regionGraph(int[][] label, int reach) {
        int h = label.length, w = label[0].length;
        Map<Integer, Set<Integer>> g = new HashMap<>();
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                if (label[r][c] != LINE) continue;   // only look outward from line pixels
                Set<Integer> near = regionsNear(label, r, c, reach);
                for (int a : near)
                    for (int b : near)
                        if (a != b) g.computeIfAbsent(a, k -> new HashSet<>()).add(b);
            }
        return g;
    }

    /** BFS: how many lines away every region is from any of the start regions. */
    public static Map<Integer, Integer> linesAway(Map<Integer, Set<Integer>> g, Collection<Integer> starts) {
        Map<Integer, Integer> d = new HashMap<>();
        ArrayDeque<Integer> q = new ArrayDeque<>();
        for (int s : starts) { d.put(s, 0); q.add(s); }
        while (!q.isEmpty()) {
            int a = q.poll();
            for (int b : g.getOrDefault(a, Set.of()))
                if (!d.containsKey(b)) { d.put(b, d.get(a) + 1); q.add(b); }
        }
        return d;
    }

    public static Map<Integer, Integer> linesAway(Map<Integer, Set<Integer>> g, int start) {
        return linesAway(g, List.of(start));
    }

    /** Shortest chain of regions from a to b (debugging: shows where bands merge). */
    public static List<Integer> regionPath(Map<Integer, Set<Integer>> g, int a, int b) {
        Map<Integer, Integer> prev = new HashMap<>();
        ArrayDeque<Integer> q = new ArrayDeque<>();
        prev.put(a, a);
        q.add(a);
        while (!q.isEmpty()) {
            int x = q.poll();
            if (x == b) break;
            for (int y : g.getOrDefault(x, Set.of()))
                if (!prev.containsKey(y)) { prev.put(y, x); q.add(y); }
        }
        if (!prev.containsKey(b)) return List.of();   // not connected
        List<Integer> path = new ArrayList<>();
        for (int x = b; x != a; x = prev.get(x)) path.add(0, x);
        path.add(0, a);
        return path;
    }

    // =====================================================================
    // Step 4: band heights
    // =====================================================================

    /**
     * Heights from two known regions. A sets the level, B sets which way is uphill.
     * Regions behind A (farther from B than A is) go the other way.
     */
    public static Map<Integer, Double> heightsFromAnchors(Map<Integer, Set<Integer>> g,
                                                          int idA, double hA, int idB, double hB, double interval) {
        Map<Integer, Integer> dA = linesAway(g, idA);
        Map<Integer, Integer> dB = linesAway(g, idB);
        int ab = dA.getOrDefault(idB, 0);
        int sign = (ab == 0) ? 1 : (int) Math.signum(hB - hA);   // +1 = toward B is uphill
        System.out.println("A->B lines: " + ab + ", expected " + (Math.abs(hB - hA) / interval));

        Map<Integer, Double> height = new HashMap<>();
        for (int id : dA.keySet()) {
            int a = dA.get(id);
            int b = dB.getOrDefault(id, a + ab);
            int pos = (b >= a + ab && a > 0) ? -a : a;
            height.put(id, hA + sign * pos * interval);
        }
        return height;
    }

    /** Hilltops: regions fully enclosed by a line, with nothing inside them. */
    public static List<Integer> findHilltops(int[][] label, Map<Integer, Set<Integer>> graph) {
        int h = label.length, w = label[0].length;
        Set<Integer> touchesEdge = new HashSet<>();
        for (int r = 0; r < h; r++) { touchesEdge.add(label[r][0]); touchesEdge.add(label[r][w - 1]); }
        for (int c = 0; c < w; c++) { touchesEdge.add(label[0][c]); touchesEdge.add(label[h - 1][c]); }

        List<Integer> tops = new ArrayList<>();
        for (int id : graph.keySet())
            if (!touchesEdge.contains(id) && graph.get(id).size() == 1) tops.add(id);
        System.out.println("Hilltops found: " + tops);
        return tops;
    }

    /** Heights going down one interval per line away from the hilltops. */
    public static Map<Integer, Double> heightsFromHilltops(Map<Integer, Set<Integer>> g,
                                                           List<Integer> tops, double topHeight, double interval) {
        Map<Integer, Double> height = new HashMap<>();
        for (var e : linesAway(g, tops).entrySet())
            height.put(e.getKey(), topHeight - e.getValue() * interval);
        return height;
    }

    /** Fill each region with its band height. Lines and regions with no height become NaN. */
    public static double[][] terrace(int[][] label, Map<Integer, Double> height) {
        int h = label.length, w = label[0].length;
        double[][] t = new double[h][w];
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                int id = label[r][c];
                if (id != LINE && !height.containsKey(id)) label[r][c] = LINE;   // holes in label text
                t[r][c] = (label[r][c] == LINE) ? Double.NaN : height.get(id);
            }
        return t;
    }

    // =====================================================================
    // Step 5: smooth surface
    // =====================================================================

    /**
     * Line pixels get the midpoint of the band heights around them and stay fixed.
     * Line pixels with no band nearby (inside label text) are marked FREE so smoothing fills them.
     */
    public static double[][] pinLines(double[][] terraced, int[][] label, int reach, double guess) {
        int h = label.length, w = label[0].length;
        double[][] z = copy(terraced);
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                if (label[r][c] != LINE) continue;
                double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
                for (int dr = -reach; dr <= reach; dr++)
                    for (int dc = -reach; dc <= reach; dc++) {
                        int rr = r + dr, cc = c + dc;
                        if (inside(rr, cc, h, w) && label[rr][cc] > 0) {
                            lo = Math.min(lo, terraced[rr][cc]);
                            hi = Math.max(hi, terraced[rr][cc]);
                        }
                    }
                if (lo == Double.MAX_VALUE) {
                    label[r][c] = FREE;
                    z[r][c] = guess;
                } else {
                    z[r][c] = (lo + hi) / 2;
                }
            }
        return z;
    }

    /** Laplace smoothing: average every non-line pixel with its 4 neighbors. Line pixels stay fixed. */
    public static void smooth(double[][] z, int[][] label, int iters) {
        int h = z.length, w = z[0].length;
        for (int it = 0; it < iters; it++)
            for (int r = 0; r < h; r++)
                for (int c = 0; c < w; c++) {
                    if (label[r][c] == LINE) continue;
                    double sum = 0;
                    int n = 0;
                    for (int[] d : DIRS4) {
                        int rr = r + d[0], cc = c + d[1];
                        if (inside(rr, cc, h, w)) { sum += z[rr][cc]; n++; }
                    }
                    z[r][c] = sum / n;   // in place (Gauss-Seidel) converges faster
                }
    }

    /** Raise a hilltop region into a rounded dome up to `bump` above its edge. */
    public static void dome(double[][] z, int[][] label, int topId, double bump) {
        int h = z.length, w = z[0].length;
        int[][] dist = new int[h][w];
        ArrayDeque<int[]> q = new ArrayDeque<>();
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                if (label[r][c] != topId) continue;
                dist[r][c] = -1;
                for (int[] d : DIRS4) {
                    int rr = r + d[0], cc = c + d[1];
                    if (!inside(rr, cc, h, w) || label[rr][cc] != topId) {
                        dist[r][c] = 1;
                        q.add(new int[]{r, c});
                        break;
                    }
                }
            }
        int max = 1;
        while (!q.isEmpty()) {
            int[] p = q.poll();
            for (int[] d : DIRS4) {
                int rr = p[0] + d[0], cc = p[1] + d[1];
                if (inside(rr, cc, h, w) && dist[rr][cc] == -1) {
                    dist[rr][cc] = dist[p[0]][p[1]] + 1;
                    max = Math.max(max, dist[rr][cc]);
                    q.add(new int[]{rr, cc});
                }
            }
        }
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++)
                if (label[r][c] == topId)
                    z[r][c] += bump * Math.sqrt((double) dist[r][c] / max);
    }

    // =====================================================================
    // Debug views
    // =====================================================================

    /** Region ids scrambled so neighboring bands get different colors. Lines = -1. */
    public static double[][] regionView(int[][] label) {
        double[][] v = new double[label.length][label[0].length];
        for (int r = 0; r < label.length; r++)
            for (int c = 0; c < label[0].length; c++)
                v[r][c] = label[r][c] <= 0 ? -1 : (label[r][c] * 37) % 100;
        return v;
    }

    /** Regions on the path numbered 1..n, everything else 0. */
    public static double[][] pathView(int[][] label, List<Integer> path) {
        double[][] v = new double[label.length][label[0].length];
        for (int r = 0; r < label.length; r++)
            for (int c = 0; c < label[0].length; c++)
                v[r][c] = path.indexOf(label[r][c]) + 1;   // -1 + 1 = 0 when not on path
        return v;
    }

    // =====================================================================
    // Helpers
    // =====================================================================

    private static boolean inside(int r, int c, int h, int w) {
        return r >= 0 && r < h && c >= 0 && c < w;
    }

    private static double[][] copy(double[][] m) {
        double[][] out = new double[m.length][];
        for (int r = 0; r < m.length; r++) out[r] = m[r].clone();
        return out;
    }

    private static Set<Integer> regionsNear(int[][] label, int r, int c, int reach) {
        int h = label.length, w = label[0].length;
        Set<Integer> near = new HashSet<>();
        for (int dr = -reach; dr <= reach; dr++)
            for (int dc = -reach; dc <= reach; dc++) {
                int rr = r + dr, cc = c + dc;
                if (inside(rr, cc, h, w) && label[rr][cc] > 0) near.add(label[rr][cc]);
            }
        return near;
    }

    // =====================================================================
    // Main
    // =====================================================================

    public static void main(String[] args) throws Exception {
        // --- settings ---
        String file = "/Users/jason/Documents/contours2.png";
        double interval = 80;               // ft between contour lines
        int radius = 6, drop = 5;           // line detection
        int dilatePasses = 2, minSpeck = 30;
        int reach = 4;                      // how far across a line to look for neighbors
        int smoothIters = 2000;
        boolean debug = false;              // true = show brightness, regions and A->B path

        int RA = 226, CA = 249;             // spot just uphill of the 2800 line
        int RB = 575, CB = 375;             // spot just uphill of a 3200 line
        double hA = 2800, hB = 3200;

        // Step 1
        double[][] g = gray(file);
        double[][] L = removeSpecks(dilate(lines(g, 6, 5), 2), 150);
        boolean[][] road = RoadFix.roadMask(file, 1, 100);

// Step 2
        int[][] regions = labelRegions(RoadFix.wallsWithRoads(L, road));
        RoadFix.glueAcrossRoads(regions, road, 6, 40);

        // Step 3: graph
        Map<Integer, Set<Integer>> graph = regionGraph(regions, reach);

        // Step 4: band heights from hill shading
        double lightDeg = 140;   // this map site lights from the lower left
        double[][] shade = ShadeHeights.shading(g, regions);
        Map<Long, Double> ev = ShadeHeights.votes(regions, shade, reach,
                Math.cos(Math.toRadians(lightDeg)), Math.sin(Math.toRadians(lightDeg)));
        Map<Integer, Double> hgt = ShadeHeights.heights(graph, ev, regions, interval, 0);
        double[][] terraced = terrace(regions, hgt);          // <-- add this line back

// Step 5: smooth
        double typical = hgt.values().stream().mapToDouble(d -> d).average().orElse(0);
        double[][] z = pinLines(terraced, regions, reach, typical);
        RoadFix.freeRoads(regions, road);      // <-- new line here
        smooth(z, regions, smoothIters);

        GridViewer.show(z, 2, interval, "Smooth elevation");

    }
}
