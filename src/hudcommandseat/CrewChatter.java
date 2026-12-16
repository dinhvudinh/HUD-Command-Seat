package hudcommandseat;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.FighterWingAPI;
import com.fs.starfarer.api.combat.MissileAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import java.awt.Color;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.lazywizard.lazylib.ui.LazyFont;
import org.lwjgl.opengl.GL11;

/**
 * Crew chatter for cockpit / bridge pictures with more than one seat: each seat of the picture has a role
 * (data/config/hud_command_seat_seats.csv: file, seat, role, x, y = the head in picture px from the top-left), and each
 * role has lines per situation (data/config/hud_command_seat_crew_lines.csv: id, role, event, line; {system} and
 * {weapon} / {side} / {ship} / {count} are filled in). When a situation comes up, a crew member whose role has a line for it says one: a small
 * speech plate above that person's head, tagged with the role. One line at a time; a more urgent one cuts in, a lesser
 * one is dropped; each situation has its own cooldown. Text only (no voice files).
 *
 * Situations: BATTLE_START, ENEMY_CLOSE, MISSILES, FIGHTERS, SYSTEM_ON, BIG_SHOT, KILL, FLUX_HIGH, OVERLOAD, VENTING,
 * UNDER_FIRE, ARMOR, HULL, CRIT, MODULE_LOST, ALLY_LOST, WING_LOST, IDLE, VICTORY.
 */
class CrewChatter {

    private static final org.apache.log4j.Logger LOG = Global.getLogger(CrewChatter.class);
    private static final String MOD = "hud_command_seat";

    static class Seat { String role; float x, y; }

    // picture file -> seats; role -> event -> lines
    private final Map<String, List<Seat>> seatsByFile = new HashMap<String, List<Seat>>();
    private final Map<String, Map<String, List<String>>> lines = new HashMap<String, Map<String, List<String>>>();
    private boolean loaded = false;

    private static final Map<String, Integer> PRIO = new HashMap<String, Integer>();
    private static final Map<String, Float> COOLDOWN = new HashMap<String, Float>();
    static {
        Object[][] t = {
                // event, priority, cooldown (s)
                {"CRIT", 6, 30f}, {"LANCE_DANGER", 5, 6f}, {"OVERLOAD", 5, 10f},
                {"LANCE_CHARGE", 4, 10f}, {"LANCE_FIRE", 4, 10f}, {"LANCE_BLOCKED", 3, 8f}, {"VICTORY", 4, 999f}, {"HULL", 4, 20f},
                {"MISSILES", 3, 15f}, {"ALLY_LOST", 3, 12f}, {"MODULE_LOST", 3, 6f}, {"ARMOR", 3, 20f},
                {"UNDER_FIRE", 2, 8f}, {"FLUX_HIGH", 2, 15f}, {"KILL", 2, 4f}, {"ENEMY_CLOSE", 2, 25f}, {"FIGHTERS", 2, 20f},
                {"VENTING", 2, 10f}, {"WING_LOST", 1, 12f}, {"SYSTEM_ON", 1, 8f}, {"BIG_SHOT", 1, 6f},
                {"BATTLE_START", 1, 999f}, {"IDLE", 0, 45f},
        };
        for (Object[] r : t) { PRIO.put((String) r[0], (Integer) r[1]); COOLDOWN.put((String) r[0], (Float) r[2]); }
    }

    private static final Map<String, Color> ROLE_COLOR = new HashMap<String, Color>();
    private static final Map<String, String> ROLE_TAG = new HashMap<String, String>();
    static {
        ROLE_COLOR.put("PILOT", new Color(80, 210, 255));     ROLE_TAG.put("PILOT", "PILOT");
        ROLE_COLOR.put("COPILOT", new Color(120, 255, 170));  ROLE_TAG.put("COPILOT", "CO-PILOT");
        ROLE_COLOR.put("HELM", new Color(80, 210, 255));      ROLE_TAG.put("HELM", "HELM");
        ROLE_COLOR.put("WEAPONS", new Color(255, 120, 80));   ROLE_TAG.put("WEAPONS", "WEAPONS");
        ROLE_COLOR.put("ENGINEER", new Color(255, 200, 70));  ROLE_TAG.put("ENGINEER", "ENGINEERING");
        ROLE_COLOR.put("SENSORS", new Color(120, 255, 170));  ROLE_TAG.put("SENSORS", "SENSORS");
        ROLE_COLOR.put("XO", new Color(255, 215, 120));       ROLE_TAG.put("XO", "XO");
    }

    // current picture and line
    private List<Seat> seats = null;
    private Seat speaker = null;
    private Seat lastSpeaker = null;
    private String said = null;
    private String saidTag = null;
    private int saidPrio = -1;
    private float saidAge = 0f, saidLife = 0f;
    private final Map<String, Float> cool = new HashMap<String, Float>();
    private final Random rnd = new Random();

    // situation watch
    private float t = 0f, sinceLine = 0f, scanTimer = 0f;
    private boolean started = false, overloaded = false, venting = false, fluxArmed = true, enemyNear = false;
    private boolean sawEnemy = false, won = false;
    private int lastWingMembers = -1;
    private final Map<ShipAPI, Boolean> aliveOf = new HashMap<ShipAPI, Boolean>();
    private final Map<ShipAPI, Integer> sideOf = new HashMap<ShipAPI, Integer>();

    private LazyFont font;
    private LazyFont.DrawableString str;
    private boolean fontFailed = false;

    void reset(String pictureFile) {
        if (!loaded) load();
        seats = pictureFile == null ? null : seatsByFile.get(pictureFile);
        speaker = null; lastSpeaker = null; said = null; saidPrio = -1;
        cool.clear();
        t = 0f; sinceLine = 0f; scanTimer = 0f;
        started = false; overloaded = false; venting = false; fluxArmed = true; enemyNear = false;
        sawEnemy = false; won = false; lastWingMembers = -1;
        aliveOf.clear(); sideOf.clear();
    }

    void clear() { seats = null; said = null; }

    boolean hasCrew() { return seats != null && !seats.isEmpty(); }

    /** A situation: one of the crew whose role has a line for it says one, if it beats what is being said now. */
    void event(String ev, String token) {
        if (!hasCrew()) return;
        Integer prio = PRIO.get(ev);
        if (prio == null) return;
        Float c = cool.get(ev);
        if (c != null && c > 0f) return;
        if (said != null && prio <= saidPrio) return;
        List<Seat> can = new ArrayList<Seat>();
        for (Seat s : seats) {
            Map<String, List<String>> byEv = lines.get(s.role);
            if (byEv != null && byEv.get(ev) != null && !byEv.get(ev).isEmpty()) can.add(s);
        }
        if (can.isEmpty()) return;
        if (can.size() > 1 && lastSpeaker != null) can.remove(lastSpeaker);   // let someone else talk
        Seat who = can.get(rnd.nextInt(can.size()));
        List<String> pool = lines.get(who.role).get(ev);
        String line = pool.get(rnd.nextInt(pool.size()));
        String tok = token == null || token.isEmpty() ? "" : token;
        line = line.replace("{system}", tok).replace("{weapon}", tok).replace("{side}", tok).replace("{ship}", tok).replace("{count}", tok);
        speaker = who; lastSpeaker = who;
        said = line;
        saidTag = ROLE_TAG.containsKey(who.role) ? ROLE_TAG.get(who.role) : who.role;
        saidPrio = prio;
        saidAge = 0f;
        saidLife = Math.min(5f, 2.2f + 0.045f * line.length());
        sinceLine = 0f;
        cool.put(ev, COOLDOWN.get(ev));
    }

    /** Watches the battle for the situations the main plugin does not report itself. */
    void advance(float amount, ShipAPI ship, CombatEngineAPI engine) {
        if (!hasCrew()) return;
        t += amount; sinceLine += amount;
        for (Map.Entry<String, Float> e : cool.entrySet()) e.setValue(e.getValue() - amount);
        if (said != null) {
            saidAge += amount;
            if (saidAge >= saidLife) { said = null; saidPrio = -1; }
        }
        if (!started && t > 1.5f) { started = true; event("BATTLE_START", null); }

        boolean ov = ship.getFluxTracker().isOverloaded();
        if (ov && !overloaded) event("OVERLOAD", null);
        overloaded = ov;
        boolean vent = ship.getFluxTracker().isVenting();
        if (vent && !venting && !ov) event("VENTING", null);
        venting = vent;
        float flux = ship.getFluxLevel();
        if (fluxArmed && flux >= 0.85f && !ov) { fluxArmed = false; event("FLUX_HIGH", null); }
        else if (!fluxArmed && flux < 0.6f) fluxArmed = true;

        scanTimer -= amount;
        if (scanTimer > 0f) return;
        scanTimer = 0.25f;

        int side = ship.getOwner();
        int enemiesAlive = 0, fightersNear = 0;
        float nearest = Float.MAX_VALUE;
        for (ShipAPI o : engine.getShips()) {
            if (o == ship) continue;
            boolean alive = o.isAlive() && !o.isHulk();
            if (o.isFighter()) {
                if (alive && o.getOwner() != side && o.getOwner() != 100 && dist(ship, o) < 1200f) fightersNear++;
                continue;
            }
            if (o.getParentStation() != null) continue;   // a module of a bigger ship
            if (alive && !sideOf.containsKey(o)) sideOf.put(o, o.getOwner());
            Integer oside = sideOf.get(o);
            Boolean was = aliveOf.get(o);
            if (was != null && was && !alive && oside != null) {
                if (oside != side) { if (dist(ship, o) < 4000f) event("KILL", null); }
                else event("ALLY_LOST", null);
            }
            aliveOf.put(o, alive);
            if (alive && o.getOwner() != side && o.getOwner() != 100) {
                enemiesAlive++;
                sawEnemy = true;
                nearest = Math.min(nearest, dist(ship, o) - o.getCollisionRadius() - ship.getCollisionRadius());
            }
        }
        if (!enemyNear && nearest < 1600f) { enemyNear = true; event("ENEMY_CLOSE", null); }
        else if (enemyNear && nearest > 2200f) enemyNear = false;
        if (fightersNear >= 4) event("FIGHTERS", null);
        if (sawEnemy && enemiesAlive == 0 && !won) { won = true; event("VICTORY", null); }

        int missiles = 0;
        for (MissileAPI m : engine.getMissiles()) {
            if (m.getOwner() == side || m.isFading() || m.didDamage()) continue;
            float dx = m.getLocation().x - ship.getLocation().x, dy = m.getLocation().y - ship.getLocation().y;
            if (dx * dx + dy * dy < 900f * 900f) missiles++;
        }
        if (missiles >= 3) event("MISSILES", null);

        if (ship.getNumFighterBays() > 0) {
            int members = 0;
            for (FighterWingAPI w : ship.getAllWings()) members += w.getWingMembers().size();
            if (lastWingMembers >= 0 && members < lastWingMembers) event("WING_LOST", null);
            lastWingMembers = members;
        }

        if (nearest > 3000f && sinceLine > 40f) event("IDLE", null);
    }

    private static float dist(ShipAPI a, ShipAPI b) {
        float dx = a.getLocation().x - b.getLocation().x, dy = a.getLocation().y - b.getLocation().y;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    /**
     * The speech plate above the speaker's head, in the picture's own transform (it shakes with the cockpit).
     * left/bottom: the picture's screen corner; picH: the picture's height in its own px; s: UI scale.
     */
    void render(float left, float bottom, float picH, float s, float alpha, int screenW) {
        if (said == null || speaker == null) return;
        if (font == null && !fontFailed) {
            try {
                font = LazyFont.loadFont("graphics/fonts/insignia17LTaa.fnt");
                str = font.createText("", Color.WHITE, 17f);
            } catch (Throwable e) {
                fontFailed = true;
                LOG.warn("[HUD-CMD-SEAT] crew chatter font failed: " + e);
            }
        }
        if (font == null) return;
        float fade = Math.min(1f, Math.min(saidAge / 0.15f, (saidLife - saidAge) / 0.3f)) * alpha;
        if (fade <= 0f) return;
        Color rc = ROLE_COLOR.containsKey(speaker.role) ? ROLE_COLOR.get(speaker.role) : Color.WHITE;

        float hx = left + speaker.x * s, hy = bottom + (picH - speaker.y) * s;
        str.setFontSize(17f * s);
        str.setText(saidTag + ":  ");
        float tagW = str.getWidth();
        str.setText(said);
        float lineW = str.getWidth(), th = str.getHeight();
        float padX = 9f * s, padY = 5f * s;
        float pw = tagW + lineW + padX * 2f, ph = th + padY * 2f;
        float x = hx - pw * 0.35f;
        x = Math.max(8f * s, Math.min(screenW - 8f * s - pw, x));
        float y = hy + 34f * s;

        GL11.glDisable(GL11.GL_TEXTURE_2D);
        // tail from the plate down to the head
        color(rc, 0.85f * fade);
        GL11.glLineWidth(Math.max(1f, 1.5f * s));
        GL11.glBegin(GL11.GL_LINES);
        GL11.glVertex2f(hx, hy + 12f * s);
        GL11.glVertex2f(Math.max(x + 6f * s, Math.min(x + pw - 6f * s, hx)), y);
        GL11.glEnd();
        color(Color.BLACK, 0.7f * fade);
        quad(x, y, pw, ph);
        color(rc, fade);
        GL11.glBegin(GL11.GL_LINE_LOOP);
        GL11.glVertex2f(x, y); GL11.glVertex2f(x + pw, y); GL11.glVertex2f(x + pw, y + ph); GL11.glVertex2f(x, y + ph);
        GL11.glEnd();
        quad(x, y, 3f * s, ph);
        GL11.glLineWidth(1f);

        GL11.glEnable(GL11.GL_TEXTURE_2D);
        str.setText(saidTag + ":  ");
        str.setBaseColor(new Color(rc.getRed(), rc.getGreen(), rc.getBlue(), Math.round(255 * fade)));
        str.draw(x + padX, y + ph - padY);
        str.setText(said);
        str.setBaseColor(new Color(235, 245, 255, Math.round(255 * fade)));
        str.draw(x + padX + tagW, y + ph - padY);
    }

    private void load() {
        loaded = true;
        try {
            org.json.JSONArray rows = Global.getSettings().getMergedSpreadsheetDataForMod("seat", "data/config/hud_command_seat_seats.csv", MOD);
            for (int i = 0; i < rows.length(); i++) {
                org.json.JSONObject r = rows.getJSONObject(i);
                String file = r.optString("file", "").trim();
                if (file.isEmpty()) continue;
                Seat s = new Seat();
                s.role = r.optString("role", "").trim().toUpperCase();
                s.x = (float) r.optDouble("x", 0);
                s.y = (float) r.optDouble("y", 0);
                List<Seat> l = seatsByFile.get(file);
                if (l == null) { l = new ArrayList<Seat>(); seatsByFile.put(file, l); }
                l.add(s);
            }
        } catch (Throwable e) {
            LOG.warn("[HUD-CMD-SEAT] could not read hud_command_seat_seats.csv: " + e);
        }
        try {
            org.json.JSONArray rows = Global.getSettings().getMergedSpreadsheetDataForMod("id", "data/config/hud_command_seat_crew_lines.csv", MOD);
            for (int i = 0; i < rows.length(); i++) {
                org.json.JSONObject r = rows.getJSONObject(i);
                String role = r.optString("role", "").trim().toUpperCase();
                String ev = r.optString("event", "").trim().toUpperCase();
                String line = r.optString("line", "").trim();
                if (role.isEmpty() || ev.isEmpty() || line.isEmpty()) continue;
                Map<String, List<String>> byEv = lines.get(role);
                if (byEv == null) { byEv = new HashMap<String, List<String>>(); lines.put(role, byEv); }
                List<String> l = byEv.get(ev);
                if (l == null) { l = new ArrayList<String>(); byEv.put(ev, l); }
                l.add(line);
            }
        } catch (Throwable e) {
            LOG.warn("[HUD-CMD-SEAT] could not read hud_command_seat_crew_lines.csv: " + e);
        }
        LOG.info("[HUD-CMD-SEAT] crew seats for " + seatsByFile.keySet() + ", lines for roles " + lines.keySet());
    }

    private static void quad(float x, float y, float w, float h) {
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2f(x, y); GL11.glVertex2f(x + w, y); GL11.glVertex2f(x + w, y + h); GL11.glVertex2f(x, y + h);
        GL11.glEnd();
    }

    private static void color(Color c, float a) {
        GL11.glColor4f(c.getRed() / 255f, c.getGreen() / 255f, c.getBlue() / 255f, Math.max(0f, Math.min(1f, a)));
    }
}
