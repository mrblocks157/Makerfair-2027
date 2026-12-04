import java.util.*;

/**
 * Figures out which way is uphill from the map's hill shading, so no anchor points are needed.
 *
 * Idea: web topo maps are lit from the northwest. A slope that faces the light is brighter,
 * a slope facing away is darker. With x to the right and y down, a slope is bright when the
 * ground rises toward the lower right, i.e. when (dz/dx + dz/dy) > 0.
 *
 * For every contour line between two regions a and b:
 *   n       = direction from a's side to b's side
 *   shading = local brightness minus the brightness of flat ground
 *   vote    = shading * (n.x + n.y)         > 0 means "b is higher than a"
 * Votes are summed over every pixel of that line.
 *
 * Heights are then built from the most confident lines first (a maximum spanning tree,
 * grown with a priority queue), so a few noisy lines can't flip the whole map.
 */
public class ShadeHeights {

    /** Mean of non-line pixels in a (2*rad+1)^2 box, using summed-area tables. */
    public static double[][] boxMean(double[][] g, int[][] label, int rad) {
        int h = g.length, w = g[0].length;
        double[][] S = new double[h + 1][w + 1];   // sum of values
        double[][] N = new double[h + 1][w + 1];   // count of valid pixels
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                boolean ok = label[r][c] > 0;      // skip line pixels: they are dark ink, not shading
                S[r + 1][c + 1] = (ok ? g[r][c] : 0) + S[r][c + 1] + S[r + 1][c] - S[r][c];
                N[r + 1][c + 1] = (ok ? 1 : 0) + N[r][c + 1] + N[r + 1][c] - N[r][c];
            }
        double[][] out = new double[h][w];
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                int r0 = Math.max(0, r - rad), r1 = Math.min(h, r + rad + 1);
                int c0 = Math.max(0, c - rad), c1 = Math.min(w, c + rad + 1);
                double s = S[r1][c1] - S[r0][c1] - S[r1][c0] + S[r0][c0];
                double n = N[r1][c1] - N[r0][c1] - N[r1][c0] + N[r0][c0];
                out[r][c] = n > 0 ? s / n : 0;
            }
        return out;
    }

    /**
     * Local shading: fine brightness minus the brightness of flat ground.
     * Flat ground is taken as the median brightness of the whole map (most of a map is
     * gentle slope). Positive = slope facing the light.
     */
    public static double[][] shading(double[][] g, int[][] label) {
        double[][] fine = boxMean(g, label, 5);
        int h = g.length, w = g[0].length;
        List<Double> vals = new ArrayList<>();
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) if (label[r][c] > 0) vals.add(g[r][c]);
        Collections.sort(vals);
        double flat = vals.get(vals.size() / 2);
        double[][] s = new double[h][w];
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) s[r][c] = fine[r][c] - flat;
        return s;
    }

    /**
     * Votes for each pair of neighboring regions.
     * Key = pair (lo id, hi id). Value > 0 means the region with the HIGHER id is uphill.
     * lightX, lightY: direction the light comes FROM, in image coordinates (NW = -1, -1).
     */
    public static Map<Long, Double> votes(int[][] label, double[][] shade, int reach,
                                          double lightX, double lightY) {
        int h = label.length, w = label[0].length;
        Map<Long, Double> ev = new HashMap<>();
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                if (label[r][c] > 0) continue;   // only line pixels
                // centroid of each region's pixels near this line pixel
                Map<Integer, double[]> cen = new HashMap<>();   // id -> {sumRow, sumCol, count}
                for (int dr = -reach; dr <= reach; dr++)
                    for (int dc = -reach; dc <= reach; dc++) {
                        int rr = r + dr, cc = c + dc;
                        if (rr < 0 || rr >= h || cc < 0 || cc >= w || label[rr][cc] <= 0) continue;
                        double[] a = cen.computeIfAbsent(label[rr][cc], k -> new double[3]);
                        a[0] += dr; a[1] += dc; a[2]++;
                    }
                if (cen.size() != 2) continue;   // only clean spots between exactly two bands
                Iterator<Integer> it = cen.keySet().iterator();
                int a = it.next(), b = it.next();
                if (a > b) { int t = a; a = b; b = t; }
                double[] A = cen.get(a), B = cen.get(b);
                double ny = B[0] / B[2] - A[0] / A[2];   // rows: y
                double nx = B[1] / B[2] - A[1] / A[2];   // cols: x
                double len = Math.hypot(nx, ny);
                if (len < 1e-9) continue;
                // uphill toward b would make this spot bright if b lies AWAY from the light
                double facing = -(nx * lightX + ny * lightY) / (len * Math.hypot(lightX, lightY));
                ev.merge(key(a, b), shade[r][c] * facing, Double::sum);
            }
        return ev;
    }

    /**
     * Band heights with no anchors. Grows from the largest region, always taking the most
     * confident remaining line next (maximum spanning tree). Lowest band ends up at `base`.
     */
    public static Map<Integer, Double> heights(Map<Integer, Set<Integer>> graph, Map<Long, Double> ev,
                                               int[][] label, double interval, double base) {
        // start from the biggest region
        Map<Integer, Integer> size = new HashMap<>();
        for (int[] row : label) for (int id : row) if (id > 0) size.merge(id, 1, Integer::sum);
        int start = Collections.max(size.entrySet(), Map.Entry.comparingByValue()).getKey();

        Map<Integer, Double> hgt = new HashMap<>();
        // queue entries: {confidence, from, to}
        PriorityQueue<double[]> pq = new PriorityQueue<>((x, y) -> Double.compare(y[0], x[0]));
        hgt.put(start, 0.0);
        push(pq, graph, ev, start);
        int weak = 0;
        while (!pq.isEmpty()) {
            double[] e = pq.poll();
            int from = (int) e[1], to = (int) e[2];
            if (hgt.containsKey(to)) continue;
            double v = ev.getOrDefault(key(from, to), 0.0);
            boolean toIsHigher = (to > from) ? v > 0 : v < 0;
            if (Math.abs(v) < 1) weak++;
            hgt.put(to, hgt.get(from) + (toIsHigher ? interval : -interval));
            push(pq, graph, ev, to);
        }
        System.out.println("Bands placed: " + hgt.size() + ", weak lines: " + weak);

        double min = Collections.min(hgt.values());
        hgt.replaceAll((id, z) -> z - min + base);
        return hgt;
    }

    private static void push(PriorityQueue<double[]> pq, Map<Integer, Set<Integer>> graph,
                             Map<Long, Double> ev, int from) {
        for (int to : graph.getOrDefault(from, Set.of()))
            pq.add(new double[]{Math.abs(ev.getOrDefault(key(from, to), 0.0)), from, to});
    }

    private static long key(int a, int b) {
        int lo = Math.min(a, b), hi = Math.max(a, b);
        return ((long) lo << 32) | hi;
    }
}
 