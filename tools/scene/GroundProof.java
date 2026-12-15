import com.strickland.jeepdash.core.Contours;
import com.strickland.jeepdash.core.GroundPatch;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;

import javax.imageio.ImageIO;

/**
 * Desktop proof of the Map ground sums on real data (see README.md here). Builds the square the tablet would build
 * for a place (default: downtown West Palm Beach), from the real AWS Terrarium terrain tiles, with the same core
 * code (GroundPatch): the heights and mesh from the zoom the tablet stores (12), and a picture stitched tile by
 * tile exactly as the satellite tiles are (the USGS imagery cannot be fetched from a build machine, so the tiles
 * stitched here are the zoom 15 terrain tiles painted by height: sea blue, land shaded). A sample line and dots
 * are baked on top the way the route and breadcrumb are. Writes ground.png and prints a height summary.
 *
 *   javac -d /tmp/core $(find core/src/main -name '*.java')
 *   javac -cp /tmp/core -d /tmp/proof tools/scene/GroundProof.java
 *   java -Djava.awt.headless=true -cp /tmp/core:/tmp/proof GroundProof out [lat lon]
 */
public final class GroundProof {
    private static final String URL = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/%d/%d/%d.png";

    private static int[] tile(File cache, int z, int x, int y) throws Exception {
        File f = new File(cache, "terrarium_" + z + "_" + x + "_" + y + ".png");
        if (!f.isFile()) {
            try (InputStream in = new URL(String.format(Locale.US, URL, z, x, y)).openStream()) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                in.transferTo(o);
                Files.write(f.toPath(), o.toByteArray());
            }
        }
        BufferedImage img = ImageIO.read(f);
        return img.getRGB(0, 0, 256, 256, null, 0, 256);
    }

    private static Contours.Grid grid(File cache, GroundPatch p, int zoom) throws Exception {
        int[] r = p.tileRange(zoom, 2 * p.metresPerTilePixel(zoom));
        Contours.Grid g = new Contours.Grid(zoom, r[0], r[1], r[2] - r[0] + 1, r[3] - r[1] + 1);
        for (int y = r[1]; y <= r[3]; y++) for (int x = r[0]; x <= r[2]; x++) g.put(x, y, tile(cache, zoom, x, y));
        return g;
    }

    /** A terrain tile as a picture: water blue, land from dark green up to pale sand, lit from the north-west. */
    private static BufferedImage painted(int[] argb) {
        float[] h = new float[256 * 256];
        for (int i = 0; i < h.length; i++) h[i] = Contours.elevation((argb[i] >> 16) & 255, (argb[i] >> 8) & 255, argb[i] & 255);
        BufferedImage img = new BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 256; y++) {
            for (int x = 0; x < 256; x++) {
                float v = h[y * 256 + x];
                float dx = h[y * 256 + Math.min(255, x + 1)] - h[y * 256 + Math.max(0, x - 1)];
                float dy = h[Math.min(255, y + 1) * 256 + x] - h[Math.max(0, y - 1) * 256 + x];
                float shade = Math.max(0.55f, Math.min(1.3f, 1 - 0.18f * (dx + dy)));
                int rgb;
                if (v <= 0) {
                    float d = Math.min(1, -v / 6);
                    rgb = new Color(0.16f - 0.08f * d, 0.38f - 0.14f * d, 0.52f - 0.12f * d).getRGB();
                } else {
                    float t = Math.min(1, v / 8);
                    rgb = new Color(Math.min(1, (0.30f + 0.50f * t) * shade), Math.min(1, (0.42f + 0.38f * t) * shade),
                            Math.min(1, (0.24f + 0.36f * t) * shade)).getRGB();
                }
                img.setRGB(x, y, rgb);
            }
        }
        return img;
    }

    public static void main(String[] args) throws Exception {
        File out = new File(args.length > 0 ? args[0] : "out");
        out.mkdirs();
        double lat = args.length > 2 ? Double.parseDouble(args[1]) : 26.7145, lon = args.length > 2 ? Double.parseDouble(args[2]) : -80.0535;
        GroundPatch p = GroundPatch.around(lat, lon, Double.NaN, 0);
        System.out.printf(Locale.US, "Map ground proof at %.4f, %.4f%n", lat, lon);
        System.out.printf(Locale.US, "square %.0f m, picture %d px (%.2f px a metre), mesh %d triangles, %d corners%n",
                p.sizeM, p.tex, p.pxPerM(), GroundPatch.TRIANGLES, GroundPatch.VERTS);
        System.out.printf(Locale.US, "imagery zoom 18 here: %.3f m a pixel, %d tiles cover the square%n", p.metresPerTilePixel(18), p.tiles(18).size());

        // ---- heights: what the tablet does, from the zoom it stores ----
        Contours.Grid dem = grid(out, p, 12);
        long t0 = System.nanoTime();
        GroundPatch.Surface s = p.surface(dem);
        float[] verts = s.vertices();
        short[] idx = GroundPatch.indices();
        double meshMs = (System.nanoTime() - t0) / 1e6;
        System.out.printf(Locale.US, "terrain zoom 12: %d tile(s), %.1f m a pixel; heights and mesh built in %.1f ms (%d floats, %d indices)%n",
                dem.tilesX * dem.tilesY, p.metresPerTilePixel(12), meshMs, verts.length, idx.length);
        System.out.printf(Locale.US, "height at the middle %.2f m; lowest %.2f m, highest %.2f m in the square%n", s.ref, s.min, s.max);
        String[] names = {"N", "E", "S", "W"};
        for (int i = 0; i < 4; i++) {
            double b = Math.toRadians(i * 90), e = Math.sin(b) * 250, n = Math.cos(b) * 250;
            System.out.printf(Locale.US, "  250 m %s: %.2f m%n", names[i], s.heightAt(e, n));
        }
        for (int b = 0; b < 360; b += 90) {
            double[] tilt = s.slope(0, 0, b, 2.69, 1.47);
            System.out.printf(Locale.US, "  truck facing %3d: pitch %+.2f deg, roll %+.2f deg%n", b, tilt[0], tilt[1]);
        }
        // the same place in the sharpest terrain there is (zoom 15, about 4 m a pixel): the smooth zoom 12 read should agree within a few metres
        Contours.Grid fine = grid(out, p, 15);
        double worst = 0, sum = 0;
        int count = 0;
        double n15 = 1 << 15;
        for (int j = -2; j <= 2; j++) {
            for (int i = -2; i <= 2; i++) {
                double e = i * 120, n = j * 120;
                double[] ll = p.toLatLon(e, n);
                int px = (int) Math.floor((GroundPatch.mapX(ll[1]) * n15 - fine.x0) * 256), py = (int) Math.floor((GroundPatch.mapY(ll[0]) * n15 - fine.y0) * 256);
                double real = Math.max(0, fine.z[py * fine.w + px]), d = Math.abs(real - s.heightAt(e, n));
                worst = Math.max(worst, d);
                sum += d;
                count++;
            }
        }
        System.out.printf(Locale.US, "against zoom 15 terrain at 25 points: mean difference %.2f m, worst %.2f m%n", sum / count, worst);

        // ---- the picture: tiles stitched where GroundPatch.tiles says, then the lines baked on ----
        t0 = System.nanoTime();
        BufferedImage img = new BufferedImage(p.tex, p.tex, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        List<GroundPatch.Tile> tiles = p.tiles(15);
        for (GroundPatch.Tile t : tiles) {
            BufferedImage ti = painted(tile(out, t.z, t.x, t.y));
            java.awt.geom.AffineTransform at = new java.awt.geom.AffineTransform();
            at.translate(t.left, t.top);
            at.scale(t.size / 256, t.size / 256);
            g.drawImage(ti, at, null);
        }
        double stitchMs = (System.nanoTime() - t0) / 1e6;
        // a sample route (a dog-leg through the square, 5 km long so it is cut at the edges) and a breadcrumb
        t0 = System.nanoTime();
        double[][] route = {p.toLatLon(-2500, -180), p.toLatLon(-120, -180), p.toLatLon(-120, 90), p.toLatLon(2500, 90)};
        double[] rl = new double[route.length], ro = new double[route.length];
        for (int i = 0; i < route.length; i++) { rl[i] = route[i][0]; ro[i] = route[i][1]; }
        float w = (float) (GroundPatch.ROUTE_WIDTH_M * p.pxPerM());
        for (int pass = 0; pass < 2; pass++) {
            g.setColor(new Color(pass == 0 ? GroundPatch.ROUTE_EDGE : GroundPatch.ROUTE));
            g.setStroke(new BasicStroke(pass == 0 ? w * 1.5f : w, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            for (float[] l : p.lines(rl, ro, rl.length, w * 2)) {
                Path2D.Float path = new Path2D.Float();
                path.moveTo(l[0], l[1]);
                for (int i = 2; i < l.length; i += 2) path.lineTo(l[i], l[i + 1]);
                g.draw(path);
            }
        }
        double[][] crumb = {p.toLatLon(-260, 240), p.toLatLon(-40, 200), p.toLatLon(0, 0)};
        double[] cl = new double[crumb.length], co = new double[crumb.length];
        for (int i = 0; i < crumb.length; i++) { cl[i] = crumb[i][0]; co[i] = crumb[i][1]; }
        float r = (float) (GroundPatch.DOT_RADIUS_M * p.pxPerM());
        float[] dots = p.dots(cl, co, cl.length, GroundPatch.DOT_EVERY_M, r * 2);
        for (int i = 0; i < dots.length; i += 2) {
            g.setColor(new Color(GroundPatch.DOT_EDGE));
            g.fill(new Ellipse2D.Float(dots[i] - r * 1.4f, dots[i + 1] - r * 1.4f, r * 2.8f, r * 2.8f));
            g.setColor(new Color(GroundPatch.DOT));
            g.fill(new Ellipse2D.Float(dots[i] - r, dots[i + 1] - r, r * 2, r * 2));
        }
        double bakeMs = (System.nanoTime() - t0) / 1e6;
        // where the Jeep stands (the middle), a truck-sized mark: 4.5 m by 1.8 m, facing north
        double[] mid = p.toPixel(lat, lon);
        g.setColor(Color.RED);
        g.setStroke(new BasicStroke(2));
        g.draw(new Rectangle2D.Double(mid[0] - 0.9 * p.pxPerM(), mid[1] - 2.25 * p.pxPerM(), 1.8 * p.pxPerM(), 4.5 * p.pxPerM()));
        g.dispose();
        ImageIO.write(img, "png", new File(out, "ground.png"));
        System.out.printf(Locale.US, "picture: %d zoom 15 tiles stitched in %.0f ms, route and %d dots baked in %.0f ms -> %s%n",
                tiles.size(), stitchMs, dots.length / 2, bakeMs, new File(out, "ground.png"));
        // ---- the tablet's own job, timed here as a rough guide: cut this picture into the zoom 18 tiles that cover the square,
        // pack each as a JPEG (as the satellite tiles are stored), then decode and stitch them back and bake again ----
        List<GroundPatch.Tile> sat = p.tiles(18);
        java.util.List<byte[]> jpegs = new java.util.ArrayList<>();
        for (GroundPatch.Tile t : sat) {
            BufferedImage ti = new BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB);
            Graphics2D tg = ti.createGraphics();
            tg.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            java.awt.geom.AffineTransform at = new java.awt.geom.AffineTransform();
            at.scale(256 / t.size, 256 / t.size);
            at.translate(-t.left, -t.top);
            tg.drawImage(img, at, null);
            tg.dispose();
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            ImageIO.write(ti, "jpg", o);
            jpegs.add(o.toByteArray());
        }
        t0 = System.nanoTime();
        BufferedImage again = new BufferedImage(p.tex, p.tex, BufferedImage.TYPE_INT_RGB);
        Graphics2D ag = again.createGraphics();
        ag.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        for (int i = 0; i < sat.size(); i++) {
            GroundPatch.Tile t = sat.get(i);
            BufferedImage ti = ImageIO.read(new java.io.ByteArrayInputStream(jpegs.get(i)));
            java.awt.geom.AffineTransform at = new java.awt.geom.AffineTransform();
            at.translate(t.left, t.top);
            at.scale(t.size / 256, t.size / 256);
            ag.drawImage(ti, at, null);
        }
        ag.dispose();
        double againMs = (System.nanoTime() - t0) / 1e6;
        // the round trip puts every part of the picture back where it was: compare the two away from the painted lines' edges
        long diff = 0;
        int samples = 0;
        for (int y = 8; y < p.tex; y += 16) {
            for (int x = 8; x < p.tex; x += 16) {
                int a = img.getRGB(x, y), b = again.getRGB(x, y);
                diff += Math.abs(((a >> 8) & 255) - ((b >> 8) & 255));
                samples++;
            }
        }
        System.out.printf(Locale.US, "zoom 18 round trip: %d JPEG tiles decoded and stitched to %d px in %.0f ms; mean difference %.1f of 255 (a shifted tile would show as tens)%n",
                sat.size(), p.tex, againMs, diff / (double) samples);
        System.out.printf(Locale.US, "whole square on this machine: about %.0f ms (mesh %.1f + picture %.0f + lines %.0f)%n", meshMs + againMs + bakeMs, meshMs, againMs, bakeMs);
        // the corners of the picture, to lay it over any map and check the stitch
        double[] nw = p.pixelToLatLon(0, 0), se = p.pixelToLatLon(p.tex, p.tex);
        System.out.printf(Locale.US, "picture corners: north-west %.6f, %.6f; south-east %.6f, %.6f%n", nw[0], nw[1], se[0], se[1]);
    }
}
