import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayDeque;
import java.util.*;

public class ContourLoader {

    /** Brightness 0-255 for every pixel. */
    public static double[][] gray(String path) throws Exception {
        BufferedImage img = ImageIO.read(new File(path));
        int h = img.getHeight(), w = img.getWidth();
        double[][] g = new double[h][w];
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                int rgb = img.getRGB(c, r);
                int R = (rgb >> 16) & 255, G = (rgb >> 8) & 255, B = rgb & 255;
                g[r][c] = 0.299*R + 0.587*G + 0.114*B;
            }
        return g;
    }

    /** 1 = line pixel: darker than its neighborhood average by more than `drop`. */
    public static double[][] lines(double[][] g, int radius, double drop) {
        int h = g.length, w = g[0].length;
        double[][] out = new double[h][w];
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                double sum = 0; int n = 0;
                for (int dr = -radius; dr <= radius; dr++)
                    for (int dc = -radius; dc <= radius; dc++) {
                        int rr = r + dr, cc = c + dc;
                        if (rr >= 0 && rr < h && cc >= 0 && cc < w) { sum += g[rr][cc]; n++; }
                    }
                out[r][c] = (g[r][c] < sum / n - drop) ? 1 : 0;
            }
        return out;
    }

    /** Grow every line pixel into its neighbors, `times` times. Closes small gaps. */
    public static double[][] dilate(double[][] m, int times) {
        int h = m.length, w = m[0].length;
        for (int t = 0; t < times; t++) {
            double[][] out = new double[h][w];
            for (int r = 0; r < h; r++)
                for (int c = 0; c < w; c++) {
                    if (m[r][c] == 0) continue;
                    for (int dr = -1; dr <= 1; dr++)
                        for (int dc = -1; dc <= 1; dc++) {
                            int rr = r + dr, cc = c + dc;
                            if (rr >= 0 && rr < h && cc >= 0 && cc < w) out[rr][cc] = 1;
                        }
                }
            m = out;
        }
        return m;
    }

    /** Remove line blobs smaller than minSize pixels (the stray dots). */
    public static double[][] removeSpecks(double[][] m, int minSize) {
        int h = m.length, w = m[0].length;
        double[][] out = new double[h][];
        for (int r = 0; r < h; r++) out[r] = m[r].clone();
        boolean[][] seen = new boolean[h][w];
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                if (out[r][c] == 0 || seen[r][c]) continue;
                java.util.List<int[]> blob = new java.util.ArrayList<>();
                ArrayDeque<int[]> q = new ArrayDeque<>();
                q.add(new int[]{r, c}); seen[r][c] = true;
                while (!q.isEmpty()) {
                    int[] p = q.poll(); blob.add(p);
                    for (int dr = -1; dr <= 1; dr++)
                        for (int dc = -1; dc <= 1; dc++) {
                            int rr = p[0] + dr, cc = p[1] + dc;
                            if (rr >= 0 && rr < h && cc >= 0 && cc < w
                                    && out[rr][cc] == 1 && !seen[rr][cc]) {
                                seen[rr][cc] = true; q.add(new int[]{rr, cc});
                            }
                        }
                }
                if (blob.size() < minSize) for (int[] p : blob) out[p[0]][p[1]] = 0;
            }
        return out;
    }

    /** Flood fill: each non-line pixel gets a region id (1, 2, 3...). Lines stay 0. */
    public static int[][] labelRegions(double[][] lines) {
        int h = lines.length, w = lines[0].length;
        int[][] label = new int[h][w];
        int next = 1;
        int[] DR = {-1, 1, 0, 0}, DC = {0, 0, -1, 1};   // 4-connected so fills can't slip diagonally through lines
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                if (lines[r][c] == 1 || label[r][c] != 0) continue;
                ArrayDeque<int[]> q = new ArrayDeque<>();
                q.add(new int[]{r, c}); label[r][c] = next;
                while (!q.isEmpty()) {
                    int[] p = q.poll();
                    for (int k = 0; k < 4; k++) {
                        int rr = p[0] + DR[k], cc = p[1] + DC[k];
                        if (rr >= 0 && rr < h && cc >= 0 && cc < w
                                && lines[rr][cc] == 0 && label[rr][cc] == 0) {
                            label[rr][cc] = next; q.add(new int[]{rr, cc});
                        }
                    }
                }
                next++;
            }
        System.out.println("Regions found: " + (next - 1));
        return label;
    }

    /** neighbors.get(a) = set of regions one line away from region a. */
    public static Map<Integer, Set<Integer>> regionGraph(int[][] label, int reach) {
        int h = label.length, w = label[0].length;
        Map<Integer, Set<Integer>> g = new HashMap<>();
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                if (label[r][c] != 0) continue;              // only look from line pixels
                Set<Integer> near = new HashSet<>();
                for (int dr = -reach; dr <= reach; dr++)
                    for (int dc = -reach; dc <= reach; dc++) {
                        int rr = r + dr, cc = c + dc;
                        if (rr >= 0 && rr < h && cc >= 0 && cc < w && label[rr][cc] != 0)
                            near.add(label[rr][cc]);
                    }
                for (int a : near) for (int b : near)
                    if (a != b) g.computeIfAbsent(a, k -> new HashSet<>()).add(b);
            }
        return g;
    }

    /** BFS from a start region: how many lines away is every other region. */
    public static Map<Integer, Integer> linesAway(Map<Integer, Set<Integer>> g, int start) {
        Map<Integer, Integer> d = new HashMap<>();
        ArrayDeque<Integer> q = new ArrayDeque<>();
        d.put(start, 0); q.add(start);
        while (!q.isEmpty()) {
            int a = q.poll();
            for (int b : g.getOrDefault(a, Set.of()))
                if (!d.containsKey(b)) { d.put(b, d.get(a) + 1); q.add(b); }
        }
        return d;
    }

    /** Line pixels get the midpoint of the band heights around them. */
    public static double[][] fixLines(double[][] terraced, int[][] label, int reach) {
        int h = label.length, w = label[0].length;
        double[][] z = new double[h][];
        for (int r = 0; r < h; r++) z[r] = terraced[r].clone();
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                if (label[r][c] != 0) continue;
                double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
                for (int dr = -reach; dr <= reach; dr++)
                    for (int dc = -reach; dc <= reach; dc++) {
                        int rr = r + dr, cc = c + dc;
                        if (rr >= 0 && rr < h && cc >= 0 && cc < w && label[rr][cc] != 0) {
                            lo = Math.min(lo, terraced[rr][cc]);
                            hi = Math.max(hi, terraced[rr][cc]);
                        }
                    }
                z[r][c] = (lo + hi) / 2;
            }
        return z;
    }

    /** Average non-line pixels with neighbors, `iters` times. Line pixels never change. */
    public static void smooth(double[][] z, int[][] label, int iters) {
        int h = z.length, w = z[0].length;
        for (int it = 0; it < iters; it++)
            for (int r = 0; r < h; r++)
                for (int c = 0; c < w; c++) {
                    if (label[r][c] == 0) continue;           // fixed
                    double sum = 0; int n = 0;
                    if (r > 0)     { sum += z[r-1][c]; n++; }
                    if (r < h - 1) { sum += z[r+1][c]; n++; }
                    if (c > 0)     { sum += z[r][c-1]; n++; }
                    if (c < w - 1) { sum += z[r][c+1]; n++; }
                    z[r][c] = sum / n;                        // updating in place converges faster
                }
    }

    /** Raise the hilltop region into a dome up to `bump` above its edge. */
    public static void dome(double[][] z, int[][] label, int topId, double bump) {
        int h = z.length, w = z[0].length;
        int[][] dist = new int[h][w];
        ArrayDeque<int[]> q = new ArrayDeque<>();
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                dist[r][c] = (label[r][c] == topId) ? -1 : 0;
                if (label[r][c] == topId) {
                    boolean edge = false;
                    for (int[] k : new int[][]{{-1,0},{1,0},{0,-1},{0,1}}) {
                        int rr = r + k[0], cc = c + k[1];
                        if (rr < 0 || rr >= h || cc < 0 || cc >= w || label[rr][cc] != topId) edge = true;
                    }
                    if (edge) { dist[r][c] = 1; q.add(new int[]{r, c}); }
                }
            }
        int max = 1;
        while (!q.isEmpty()) {
            int[] p = q.poll();
            for (int[] k : new int[][]{{-1,0},{1,0},{0,-1},{0,1}}) {
                int rr = p[0] + k[0], cc = p[1] + k[1];
                if (rr >= 0 && rr < h && cc >= 0 && cc < w && dist[rr][cc] == -1) {
                    dist[rr][cc] = dist[p[0]][p[1]] + 1;
                    max = Math.max(max, dist[rr][cc]);
                    q.add(new int[]{rr, cc});
                }
            }
        }
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++)
                if (label[r][c] == topId) {
                    double t = (double) dist[r][c] / max;     // 0 at edge, 1 at center
                    z[r][c] += bump * Math.sqrt(t);           // rounded top
                }
    }

    public static void main(String[] args) throws Exception {
        // Step 1: load + find lines
        double[][] g = gray("/Users/jason/Documents/contours.png");
        double[][] L = removeSpecks(dilate(lines(g, 4, 7), 1), 30);

        // Step 2: label regions
        int[][] regions = labelRegions(L);

        // Step 3: graph + lines away from hilltop
        Map<Integer, Set<Integer>> graph = regionGraph(regions, 4);
        int top = regions[153][227];
        Map<Integer, Integer> d = linesAway(graph, top);

        // Step 4: terraced heights   <-- paste here
        double topHeight = 3640;   // was 3600;   // made-up anchor for testing (ft)
        double interval  = 80;     // ft between lines

        double[][] terraced = new double[regions.length][regions[0].length];
        for (int r = 0; r < regions.length; r++)
            for (int c = 0; c < regions[0].length; c++) {
                int id = regions[r][c];
                terraced[r][c] = (id == 0)
                        ? Double.POSITIVE_INFINITY                                 // line pixels: fill in next step
                        : topHeight - d.getOrDefault(id, 0) * interval;
            }
        GridViewer.show(terraced, 2, 0, "Terraced heights");
        double[][] z = fixLines(terraced, regions, 4);
        smooth(z, regions, 2000);
        dome(z, regions, top, interval / 2);
        GridViewer.show(z, 2, interval, "Smooth elevation");
    }
}