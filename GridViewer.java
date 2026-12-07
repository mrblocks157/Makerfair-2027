import javax.swing.*;
import java.awt.*;
import java.awt.event.*;

public class GridViewer extends JPanel {
    private final double[][] grid;
    private final int cell;          // pixels per cell
    private double min, max;
    static boolean showLines = true;
    private double interval = 0;   // 0 = contours off
    double zoom = 1.0;
    public void setContourInterval(double interval) { this.interval = interval; repaint(); }

    public GridViewer(double[][] grid, int cell) {
        this.grid = grid;
        this.cell = cell;
        min = Double.MAX_VALUE; max = -Double.MAX_VALUE;
        for (double[] row : grid)
            for (double v : row) {
                if (Double.isInfinite(v)) continue;
                min = Math.min(min, v); max = Math.max(max, v);
            }
        setPreferredSize(new Dimension(grid[0].length * cell, grid.length * cell));

        // hover to read values
        addMouseMotionListener(new MouseMotionAdapter() {
            public void mouseMoved(MouseEvent e) {
                int c = (int)(e.getX() / (cell * zoom)), r = (int)(e.getY() / (cell * zoom));
                if (r < grid.length && c < grid[0].length)
                    setToolTipText("(" + r + "," + c + ") = " + grid[r][c]);
            }
        });
    }

    @Override

    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        ((Graphics2D) g).scale(zoom, zoom);
        for (int r = 0; r < grid.length; r++)
            for (int c = 0; c < grid[0].length; c++) {
                double v = grid[r][c];
                if (Double.isInfinite(v)) g.setColor(Color.BLUE);   // impassable
                else {
                    float t = (float) ((v - min) / (max - min + 1e-12));
                    g.setColor(Color.getHSBColor(0.66f * (1 - t), 1f, 1f)); // blue→red
                }
                g.fillRect(c * cell, r * cell, cell, cell);
            }
        if (showLines && interval > 0) {
            Graphics2D g2 = (Graphics2D) g;
            g2.setColor(Color.BLACK);
            int rows = grid.length, cols = grid[0].length;
            for (int r = 0; r < rows; r++)
                for (int c = 0; c < cols; c++) {
                    double v = grid[r][c];
                    if (!Double.isFinite(v)) continue;
                    long band = (long) Math.floor(v / interval + 1e-9);
                    if (c + 1 < cols && Double.isFinite(grid[r][c+1])
                            && (long) Math.floor(grid[r][c+1] / interval + 1e-9) != band)
                        g2.drawLine((c+1)*cell, r*cell, (c+1)*cell, (r+1)*cell);
                    if (r + 1 < rows && Double.isFinite(grid[r+1][c])
                            && (long) Math.floor(grid[r+1][c] / interval + 1e-9) != band)
                        g2.drawLine(c*cell, (r+1)*cell, (c+1)*cell, (r+1)*cell);
                }
        }
    }

    public static void show(double[][] grid, int cell, double interval, String title) {
        SwingUtilities.invokeLater(() -> {
            Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
            int fit = Math.min((int) (screen.width  * 0.9) / grid[0].length,
                    (int) (screen.height * 0.85) / grid.length);
            int useCell = Math.max(1, Math.min(cell, fit));

            GridViewer v = new GridViewer(grid, useCell);
            double zoom = Math.min(1.0, Math.min(screen.width * 0.9 / (grid[0].length * useCell),
                    screen.height * 0.85 / (grid.length * useCell)));
            v.zoom = zoom;
            v.setPreferredSize(new Dimension((int)(grid[0].length * useCell * zoom),
                    (int)(grid.length * useCell * zoom)));  // put this right after `new GridViewer(...)`

            v.setContourInterval(interval);
            JFrame f = new JFrame(title);
            f.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
            f.add(v);
            f.pack();

            f.setVisible(true);
            v.setFocusable(true);
            v.addKeyListener(new java.awt.event.KeyAdapter() {
                public void keyPressed(java.awt.event.KeyEvent e) {
                    if (e.getKeyCode() == java.awt.event.KeyEvent.VK_L) {
                        showLines = !showLines;
                        v.repaint();
                    }
                }
            });
            v.requestFocusInWindow();
        });

    }

    public static void main(String[] args) {
        int n = 100;
        double[][] z = new double[n][n];
        for (int r = 0; r < n; r++)
            for (int c = 0; c < n; c++) {
                double dx = c - 50, dy = r - 50;
                z[r][c] = 100 * Math.exp(-(dx*dx + dy*dy) / 400.0); // one Gaussian hill
            }
        show(z, 5, 10, "Elevation");
    }
}