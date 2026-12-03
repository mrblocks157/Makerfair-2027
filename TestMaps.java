public class TestMaps {

    static double gauss(double x, double y, double cx, double cy, double h, double s) {
        double dx = x - cx, dy = y - cy;
        return h * Math.exp(-(dx*dx + dy*dy) / (2 * s * s));
    }

    /** Elevation in meters, 200 x 200 cells. */
    public static double[][] hillsLakeCliff() {
        int n = 200;
        double[][] z = new double[n][n];
        for (int r = 0; r < n; r++)
            for (int c = 0; c < n; c++) {
                double x = c, y = r;
                double h = 20;                                  // base ground level
                h += gauss(x, y, 55, 70, 80, 18);
                h += gauss(x, y, 115, 75, 65, 15);            // second hill, overlaps -> saddle
                h += gauss(x, y, 160, 150, 35, 15);             // small far hill
                h -= gauss(x, y, 70, 155, 25, 20);              // lake basin (dips below 0)
                // cliff: sharp 30 m step along the line x = 140 for rows < 110
                if (r < 110) h += 30 / (1 + Math.exp(-(x - 140) * 1.5));
                z[r][c] = h;
            }
        return z;
    }

    /** true = water. Anything below waterLevel counts as lake. */
    public static boolean[][] waterMask(double[][] z, double waterLevel) {
        boolean[][] m = new boolean[z.length][z[0].length];
        for (int r = 0; r < z.length; r++)
            for (int c = 0; c < z[0].length; c++)
                m[r][c] = z[r][c] < waterLevel;
        return m;
    }

    /** Copy of z with water set to infinity, so the viewer draws it blue. */
    public static double[][] withWater(double[][] z, boolean[][] water) {
        double[][] out = new double[z.length][];
        for (int r = 0; r < z.length; r++) {
            out[r] = z[r].clone();
            for (int c = 0; c < z[0].length; c++)
                if (water[r][c]) out[r][c] = Double.POSITIVE_INFINITY;
        }
        return out;
    }

    public static void main(String[] args) {
        double[][] z = hillsLakeCliff();
        boolean[][] water = waterMask(z, 5);
        GridViewer.show(withWater(z, water), 3, 10, "Hills, saddle, cliff, lake");
    }
}