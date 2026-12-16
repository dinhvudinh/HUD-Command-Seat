package hudcommandseat;

import com.fs.starfarer.api.combat.ShipAPI;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import org.lwjgl.opengl.GL11;

/**
 * How a crewed cockpit / bridge (2 or more seats, seen as a whole room) moves when the ship is hit.
 * Unlike the single pilot's close-up (random jolts and a hard roll of the camera), here the whole room is a heavy body
 * on springs:
 *  - each hit kicks the room AWAY from the side that was hit (bow hit: the room lurches back = down on screen; port hit:
 *    it lurches to starboard = right), then it sways back and settles like a damped spring; the bigger the ship, the
 *    slower and heavier the sway (destroyer ~2.6 Hz, cruiser ~1.9 Hz, capital ~1.5 Hz) and the less it rolls
 *  - a sharp structural rattle (~20 Hz) right after each hit, dying in about a tenth of a second
 *  - sustained fire (beams, fast guns) keeps a low rumble going, by the damage rate
 *  - below 25% hull the room keeps creaking: a slow, uneasy sway
 *  - heavy hits make the cabin lights flicker (power dips) and shake sparks loose from the ceiling and consoles
 * Strength is medium to high: an average hit (by ship size) moves the room ~4-5 px, a heavy one up to ~10 px.
 */
class RoomShake {

    static class Hit {
        float dmg; boolean dps; float px, py;
        Hit(float dmg, boolean dps, float px, float py) { this.dmg = dmg; this.dps = dps; this.px = px; this.py = py; }
    }

    private static class Spark {
        float x, y, vx, vy, age, life;
    }

    private final Random rnd = new Random();

    // spring state: x, y in px (UI scale 1), roll in degrees
    private float x, y, vx, vy, roll, vroll;
    private float omega = (float) (2 * Math.PI * 2.6), zeta = 0.22f, peakPerUnit = 5f, rollPerUnit = 0.6f, ref = 250f;
    private float rattle = 0f, rumbleRate = 0f, t = 0f;
    private float flicker = 0f, bright = 1f;
    private final List<Spark> sparks = new ArrayList<Spark>();
    private float picW = 600f, picH = 400f;

    /** Pick the body for this ship's size. */
    void reset(ShipAPI ship, float picW, float picH) {
        x = y = vx = vy = roll = vroll = 0f;
        rattle = rumbleRate = flicker = 0f;
        bright = 1f;
        sparks.clear();
        this.picW = picW;
        this.picH = picH;
        switch (ship.getHullSize()) {
            case CAPITAL_SHIP: omega = (float) (2 * Math.PI * 1.5); zeta = 0.18f; peakPerUnit = 4f; rollPerUnit = 0.35f; ref = 700f; break;
            case CRUISER:      omega = (float) (2 * Math.PI * 1.9); zeta = 0.20f; peakPerUnit = 4.5f; rollPerUnit = 0.45f; ref = 450f; break;
            default:           omega = (float) (2 * Math.PI * 2.6); zeta = 0.22f; peakPerUnit = 5f; rollPerUnit = 0.6f; ref = 250f; break;
        }
    }

    /**
     * One hit on the ship. Returns the side that was hit ("bow", "stern", "port", "starboard") if it was a heavy one
     * (the crew shouts about it), else null.
     */
    String hit(ShipAPI ship, Hit h) {
        if (h.dps) {
            rumbleRate += h.dmg;   // turned into a rate below
            return null;
        }
        float units = Math.min(2.2f, (float) Math.sqrt(Math.max(0f, h.dmg) / ref));
        if (units < 0.05f) return null;
        // direction from the impact to the ship's center, in the ship's frame: forward = up on screen, starboard = right
        float ax = ship.getLocation().x - h.px, ay = ship.getLocation().y - h.py;
        double f = Math.toRadians(ship.getFacing());
        float fwdX = (float) Math.cos(f), fwdY = (float) Math.sin(f);
        float stbX = (float) Math.cos(f - Math.PI / 2), stbY = (float) Math.sin(f - Math.PI / 2);
        float right = ax * stbX + ay * stbY, up = ax * fwdX + ay * fwdY;
        float len = (float) Math.sqrt(right * right + up * up);
        if (len < 1f) { double a = rnd.nextDouble() * Math.PI * 2; right = (float) Math.cos(a); up = (float) Math.sin(a); len = 1f; }
        right /= len; up /= len;
        kick(right, up, units);
        if (units < 1f) return null;
        // the impact came from the opposite side of where the room is thrown
        if (Math.abs(up) >= Math.abs(right)) return up < 0 ? "bow" : "stern";
        return right < 0 ? "starboard" : "port";
    }

    /** A blow of the given strength (1 = an average hit for the ship's size) from no particular side. */
    void kickRandom(float units) {
        double a = rnd.nextDouble() * Math.PI * 2;
        kick((float) Math.cos(a), (float) Math.sin(a), units);
    }

    private void kick(float dirX, float dirY, float units) {
        float v = peakPerUnit * units * omega;     // a spring kicked at speed v peaks near v / omega
        vx += dirX * v;
        vy += dirY * v;
        // a hit off the center line rolls the room a little; a lateral blow mostly
        vroll += -dirX * rollPerUnit * units * omega * (0.6f + 0.4f * rnd.nextFloat());
        rattle = Math.min(4.5f, rattle + peakPerUnit * 0.35f * units);
        if (units >= 1.2f) flicker = Math.max(flicker, 0.2f + 0.15f * units);
        if (units >= 0.8f) sparks(Math.round(4 + 6 * units));
    }

    private void sparks(int n) {
        for (int i = 0; i < n && sparks.size() < 80; i++) {
            Spark s = new Spark();
            // from the ceiling and the consoles: the upper middle of the picture
            s.x = picW * (0.15f + 0.7f * rnd.nextFloat());
            s.y = picH * (0.45f + 0.4f * rnd.nextFloat());
            s.vx = (rnd.nextFloat() - 0.5f) * 160f;
            s.vy = rnd.nextFloat() * 90f;
            s.life = 0.45f + 0.45f * rnd.nextFloat();
            sparks.add(s);
        }
    }

    void advance(float amount, float hullLevel) {
        t += amount;
        // sustained fire: damage per second, smoothed over ~0.6s
        float rate = rumbleRate / Math.max(0.001f, amount);
        rumbleRate = 0f;
        rumbleSmooth += (rate - rumbleSmooth) * Math.min(1f, amount / 0.6f);
        int steps = 4;
        float dt = amount / steps;
        for (int i = 0; i < steps; i++) {
            float ax = -omega * omega * x - 2f * zeta * omega * vx;
            float ay = -omega * omega * y - 2f * zeta * omega * vy;
            float ar = -omega * omega * roll - 2f * zeta * omega * vroll;
            vx += ax * dt; vy += ay * dt; vroll += ar * dt;
            x += vx * dt; y += vy * dt; roll += vroll * dt;
        }
        rattle *= (float) Math.exp(-amount / 0.12f);
        if (hullLevel < 0.25f) crit = Math.min(1f, crit + amount); else crit = Math.max(0f, crit - amount);
        if (flicker > 0f) {
            flicker -= amount;
            bright = flicker > 0f && rnd.nextFloat() < 0.5f ? 0.5f + 0.4f * rnd.nextFloat() : 1f;
        } else bright = 1f;
        for (Iterator<Spark> it = sparks.iterator(); it.hasNext(); ) {
            Spark s = it.next();
            s.age += amount;
            if (s.age >= s.life) { it.remove(); continue; }
            s.vy -= 520f * amount;     // they fall
            s.x += s.vx * amount;
            s.y += s.vy * amount;
        }
    }
    private float rumbleSmooth = 0f, crit = 0f;

    /** dx, dy (px, scaled), roll (degrees) for this frame. */
    float[] offset(float s) {
        float rumble = Math.min(3f, 0.8f * (float) Math.sqrt(rumbleSmooth / ref));
        float nx = (float) (Math.sin(t * 2 * Math.PI * 7.3) * 0.6 + Math.sin(t * 2 * Math.PI * 11.1 + 1.3) * 0.4);
        float ny = (float) (Math.sin(t * 2 * Math.PI * 8.7 + 0.7) * 0.6 + Math.sin(t * 2 * Math.PI * 13.7 + 2.1) * 0.4);
        float rx = (float) Math.sin(t * 2 * Math.PI * 23.0), ry = (float) Math.sin(t * 2 * Math.PI * 19.0 + 1.0);
        float creakX = crit * 1.25f * (float) Math.sin(t * 2 * Math.PI * 0.9);
        float creakY = crit * 0.75f * (float) Math.sin(t * 2 * Math.PI * 0.6 + 0.5);
        float creakR = crit * 0.3f * (float) Math.sin(t * 2 * Math.PI * 0.7 + 1.1);
        return new float[]{
                (x + rattle * rx + rumble * nx + creakX) * s,
                (y + rattle * ry + rumble * ny + creakY) * s,
                roll + creakR + rumble * 0.04f * nx};
    }

    /** Cabin light level (1 = normal): dips and flickers after heavy hits. */
    float brightness() { return bright; }

    /** Sparks, in the picture's own transform; left/bottom = the picture's screen corner. */
    void renderSparks(float left, float bottom, float s, float alpha) {
        if (sparks.isEmpty()) return;
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
        GL11.glLineWidth(Math.max(1f, 2f * s));
        GL11.glBegin(GL11.GL_LINES);
        for (Spark sp : sparks) {
            float k = 1f - sp.age / sp.life;
            float px = left + sp.x * s, py = bottom + sp.y * s;
            GL11.glColor4f(1f, 0.85f, 0.4f, k * alpha);
            GL11.glVertex2f(px, py);
            GL11.glColor4f(1f, 0.45f, 0.1f, 0f);
            GL11.glVertex2f(px - sp.vx * 0.04f * s, py - sp.vy * 0.04f * s);
        }
        GL11.glEnd();
        GL11.glLineWidth(1f);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
    }
}
