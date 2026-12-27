package com.sweepingsorrow.client;

import com.sweepingsorrow.Sorrow;
import com.sweepingsorrow.SweepingSorrowMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * The Grief Meter, drawn above the hotbar and status bars.
 * The server publishes the meter level and the Sorrow Returned timer as invisible zero-value
 * attribute markers on max health (see Sorrow), which the client reads here.
 */
public final class GriefHud {
    private static int lastLevel = 0;
    private static long flashAt = 0;
    private static int lastSecs = 0;
    private static long secsChangedAt = 0;

    private GriefHud() {}

    // ------------------------------------------------------------------ tiny drawing helpers
    private static int argb(int a, int r, int g, int b) {
        return (clamp(a) << 24) | (clamp(r) << 16) | (clamp(g) << 8) | clamp(b);
    }
    private static int clamp(int v) { return Math.max(0, Math.min(255, v)); }

    private static void diamond(GuiGraphicsExtractor g, int cx, int cy, int r, int color) {
        for (int dy = -r; dy <= r; dy++) {
            int half = r - Math.abs(dy);
            g.fill(cx - half, cy + dy, cx + half + 1, cy + dy + 1, color);
        }
    }

    private static void outline(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int color) {
        g.fill(x0, y0, x1, y0 + 1, color);
        g.fill(x0, y1 - 1, x1, y1, color);
        g.fill(x0, y0, x0 + 1, y1, color);
        g.fill(x1 - 1, y0, x1, y1, color);
    }

    // ------------------------------------------------------------------ main render
    public static void render(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null) return;
        AttributeInstance hp = p.getAttribute(Attributes.MAX_HEALTH);
        if (hp == null) return;

        int level = 0;
        for (int n = 1; n <= Sorrow.GRIEF_MAX; n++) if (hp.getModifier(Sorrow.griefMarker(n)) != null) level = n;
        int secs = 0;
        for (int n = 1; n <= 10; n++) if (hp.getModifier(Sorrow.reflectMarker(n)) != null) secs = n;
        boolean holds = p.getMainHandItem().is(SweepingSorrowMod.SWEEPING_SORROW);

        long now = System.currentTimeMillis();
        if (level > lastLevel) flashAt = now;
        lastLevel = level;
        if (secs != lastSecs) { lastSecs = secs; secsChangedAt = now; }
        if (!holds && secs == 0) return;

        Font font = mc.font;
        int W = mc.getWindow().getGuiScaledWidth(), H = mc.getWindow().getGuiScaledHeight();
        int cx = W / 2, cy = H - 88;
        double t = (now % 600000L) / 1000.0;
        int pitch = 18, r = 6;
        boolean max = level >= Sorrow.GRIEF_MAX, reflecting = secs > 0;
        double pulse = 0.5 + 0.5 * Math.sin(t * 3.0);

        // ---- backing plate + frame ----
        int x0 = cx - 54, x1 = cx + 54, y0 = cy - 14, y1 = cy + 22;
        g.fillGradient(x0, y0, x1, y1, 0xB0141418, 0xB0050508);
        int frame = (max || reflecting) ? argb((int) (150 + 90 * pulse), 235, 240, 255) : argb(110, 170, 176, 196);
        g.fill(x0 + 4, y0, x1 - 4, y0 + 1, frame);
        g.fill(x0 + 4, y1 - 1, x1 - 4, y1, frame);
        g.fill(x0, y0 + 4, x0 + 1, y1 - 4, frame);
        g.fill(x1 - 1, y0 + 4, x1, y1 - 4, frame);
        // ornamental diamonds on both ends
        for (int side = -1; side <= 1; side += 2) {
            int ox = cx + side * 54, oy = (y0 + y1) / 2;
            diamond(g, ox, oy, 6, 0xFF06060A);
            diamond(g, ox, oy, 5, frame);
            diamond(g, ox, oy, 3, 0xFF0C0C12);
            diamond(g, ox, oy, 1, (max || reflecting) ? 0xFFFFFFFF : 0xFF5A5E74);
        }

        // ---- chain links between the gems ----
        for (int i = 0; i < Sorrow.GRIEF_MAX - 1; i++) {
            int lx0 = cx + (i - 2) * pitch + r + 3, lx1 = cx + (i - 1) * pitch - r - 2;
            boolean lit = i + 2 <= level;
            g.fill(lx0, cy - 1, lx1, cy + 1, lit ? argb(255, 232, 238, 255) : 0xFF23242F);
            if (lit) g.fill(lx0, cy - 2, lx1, cy + 2, argb((int) (30 + 40 * pulse), 255, 255, 255));
        }

        // ---- the five gems ----
        for (int i = 0; i < Sorrow.GRIEF_MAX; i++) {
            int gx = cx + (i - 2) * pitch;
            double a = 0.5 + 0.5 * Math.sin(t * 3.0 + i * 0.8);
            if (i < level) {
                diamond(g, gx, cy, r + 5, argb((int) (14 + 20 * a), 255, 255, 255));   // outer glow
                diamond(g, gx, cy, r + 3, argb((int) (30 + 34 * a), 255, 255, 255));
                diamond(g, gx, cy, r + 1, 0xFF07070C);                                  // dark rim
                for (int dy = -r; dy <= r; dy++) {                                       // gradient body
                    int half = r - Math.abs(dy);
                    double k = (dy + r) / (2.0 * r);
                    double shimmer = max ? 0.86 + 0.14 * Math.sin(t * 6.0 - dy * 0.6 - i) : 1.0;
                    int rr = (int) ((255 - 52 * k) * shimmer), gg = (int) ((255 - 44 * k) * shimmer), bb = (int) ((255 - 18 * k) * shimmer);
                    g.fill(gx - half, cy + dy, gx + half + 1, cy + dy + 1, argb(255, rr, gg, bb));
                }
                g.fill(gx - 3, cy - 3, gx - 1, cy - 2, 0xFFFFFFFF);                    // glint
                g.fill(gx - 4, cy - 2, gx - 3, cy - 1, 0xFFFFFFFF);
            } else {
                diamond(g, gx, cy, r + 1, 0xFF2E3042);
                for (int dy = -r; dy <= r; dy++) {
                    int half = r - Math.abs(dy);
                    double k = (dy + r) / (2.0 * r);
                    g.fill(gx - half, cy + dy, gx + half + 1, cy + dy + 1, argb(255, (int) (28 - 12 * k), (int) (29 - 12 * k), (int) (38 - 14 * k)));
                }
                g.fill(gx, cy, gx + 1, cy + 1, 0xFF3A3D52);
            }
        }

        // ---- flash on the gem that just filled ----
        long since = now - flashAt;
        if (level > 0 && since < 420) {
            double f = 1.0 - since / 420.0;
            int gx = cx + (level - 1 - 2) * pitch;
            diamond(g, gx, cy, r + 7, argb((int) (90 * f), 255, 255, 255));
            diamond(g, gx, cy, r + 3, argb((int) (170 * f), 255, 255, 255));
        }

        // ---- max level: flame crown and orbiting sparkles ----
        if (max) {
            for (int j = 0; j < 9; j++) {
                int fx = cx - 8 + j * 2;
                int h = 4 + (int) (5 * (0.5 + 0.5 * Math.sin(t * 9.0 + j * 1.7)));
                g.fillGradient(fx, cy - r - 4 - h, fx + 1, cy - r - 4, 0x00FFFFFF, argb(220, 255, 255, 255));
            }
            for (int k = 0; k < 8; k++) {
                double ang = t * 1.3 + k * (Math.PI * 2 / 8);
                int sx = cx + (int) (Math.cos(ang) * 64), sy = (y0 + y1) / 2 + (int) (Math.sin(ang) * 20);
                int al = (int) (120 + 135 * (0.5 + 0.5 * Math.sin(t * 7.0 + k)));
                g.fill(sx, sy, sx + 2, sy + 2, argb(al, 255, 255, 255));
                g.fill(sx - 1, sy, sx + 3, sy + 1, argb(al / 3, 255, 255, 255));
                g.fill(sx, sy - 1, sx + 1, sy + 3, argb(al / 3, 255, 255, 255));
            }
        }

        // ---- label ----
        String label = level > 0 ? "GRIEF  +" + (level * 5) + "%" + (max ? "  MAX" : "") : "GRIEF";
        int tc = level == 0 ? 0xFF8A8DA0 : (max ? argb(255, 255, 255, 255) : 0xFFE6EAFF);
        g.text(font, label, cx - font.width(label) / 2, cy + 11, tc, true);

        // ---- Sorrow Returned: title + countdown bar ----
        if (reflecting) {
            String title = "SORROW RETURNED";
            int col = argb(255, (int) (190 + 65 * pulse), (int) (198 + 57 * pulse), 255);
            g.text(font, title, cx - font.width(title) / 2, y0 - 12, col, true);

            double elapsed = Math.min(1.0, (now - secsChangedAt) / 1000.0);
            double frac = Math.max(0.0, Math.min(1.0, ((secs - 1) + (1.0 - elapsed)) / 10.0));
            int by = y1 + 3, bw = x1 - x0, fw = (int) (bw * frac);
            g.fill(x0, by, x1, by + 4, 0xC0101018);
            outline(g, x0 - 1, by - 1, x1 + 1, by + 5, argb(200, 200, 208, 230));
            if (fw > 0) {
                g.fillGradient(x0, by, x0 + fw, by + 4, 0xFFFFFFFF, 0xFFA9B6DC);
                g.fill(x0 + fw - 1, by - 1, x0 + fw + 1, by + 5, 0xFFFFFFFF);
            }
        }
    }
}
