package hudcommandseat;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.BaseEveryFrameCombatPlugin;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipSystemAPI;
import com.fs.starfarer.api.combat.ViewportAPI;
import com.fs.starfarer.api.combat.WeaponAPI;
import com.fs.starfarer.api.graphics.SpriteAPI;
import com.fs.starfarer.api.input.InputEventAPI;
import java.awt.Color;
import java.util.List;
import org.lazywizard.lazylib.ui.LazyFont;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.GL11;

/**
 * HUD Command Seat: a cockpit / bridge HUD for whatever ship the player flies (any hull, not fighters), at the bottom center of the
 * screen at the sprite's own size (240 px tall at UI scale 100%): the cockpit or bridge picture of the ship's group.
 * Groups: carrier (built-in fighter bays and few weapons for them, see isCarrier), else frigate / destroyer / cruiser / capital by hull size;
 * male/female pictures follow the captain (the player's new-game choice) ("mecha" is accepted in the catalogue but no hull is sorted into it yet). Pictures come from
 * data/config/hud_command_seat_images.csv (file, group, notes; group may list several, "frigate|mecha"): several in a
 * group are shared out by ship so one ship keeps its picture; a group with none uses the "default" picture.
 *
 * Callouts, in a High Tech-style panel to the right of the pilot's head:
 *   a big charged weapon (one that charges for 0.3s or more) fired from the selected group: its name in capitals while
 *   it charges, then "SHOOOOT!!!!" while it fires (a beam: until the beam is out; a gun: 1.5s)
 *   the ship system: its name in capitals with "!!" for as long as it runs
 * Damage: modules lost (merged: "2 MODULES LOST!", "ALL MODULES LOST!"), main-hull armor under 50%, hull under 50%,
 * hull under 25% ("WARNING: HULL CRITICAL!", blinking, at least 2s); each threshold once when crossed, re-armed above
 * 55% / 25%. Every hit adds trauma too (by its damage for the ship's size) (shake up to 40 px and 3.5 degrees of roll, by trauma^1.5, draining 1/s; a steady
 * tremor under 25% hull), a red flash on the screen edges and a red tint on the cockpit; damage callouts get a red
 * alert plate, scrolling warning stripes, a warning triangle and their own jitter. Callouts wait in a priority queue:
 * same kind within 0.8s merged, a more urgent one cuts in, a lesser one waits (dropped after 2s); a weapon/system
 * callout is only cut by the critical-hull warning.
 *
 * Built from the DarkTerror mod's Aerial Dominator cockpit HUD; that ship keeps its own HUD (with its Mega Cannon and
 * "CHARGEEEE!!!!!" lines) when DarkTerror is enabled, so this one leaves it alone.
 */public class CommandSeatPlugin extends BaseEveryFrameCombatPlugin {

    private static final String DT_AERIAL = "darkterror_aerial_dominator";   // DarkTerror draws its own HUD for this one

    private static final float CHARGE_MAX_TIME = 10f;    // safety cap on the charging callout
    private static final float BIG_CHARGE = 0.3f;        // a weapon charging this long counts as a big charged weapon
    private static final float GUN_SHOOT_TIME = 1.5f;    // "SHOOOOT!!!!" for a non-beam weapon
    private static final float WIPE_IN = 0.15f;
    private static final float FADE_OUT = 0.3f;

    // in the 240 px sprite: the head's center sits about 45 px below the top
    private static final float HEAD_FROM_TOP = 45f;
    private static final float PANEL_GAP_X = 62f;        // panel starts this far right of the sprite's center line

    private static final Color CYAN = new Color(70, 200, 255);
    private static final Color CYAN_TEXT = new Color(210, 245, 255);
    private static final Color RED = new Color(255, 80, 50);
    private static final Color RED_TEXT = new Color(255, 225, 200);

    private static final org.apache.log4j.Logger LOG = Global.getLogger(CommandSeatPlugin.class);

    private final java.util.Map<String, List<SpriteAPI>> pictures = new java.util.HashMap<String, List<SpriteAPI>>();
    private boolean picturesLoaded = false;
    private final java.util.Map<SpriteAPI, String> genderOf = new java.util.HashMap<SpriteAPI, String>();
    private final java.util.Map<SpriteAPI, String> alignOf = new java.util.HashMap<SpriteAPI, String>();
    private final java.util.Map<SpriteAPI, String> fileOf = new java.util.HashMap<SpriteAPI, String>();
    private final CrewChatter crew = new CrewChatter();
    // crewed cockpits / bridges: the whole room is thrown about by each hit (RoomShake), not the single pilot's jolts
    private final RoomShake room = new RoomShake();
    private final List<RoomShake.Hit> hits = new java.util.ArrayList<RoomShake.Hit>();
    private final HitListener hitListener = new HitListener();

    /** Every hit on the player's ship, with where it landed, for the room shake. */
    private class HitListener implements com.fs.starfarer.api.combat.listeners.DamageListener {
        @Override
        public void reportDamageApplied(Object source, com.fs.starfarer.api.combat.CombatEntityAPI target,
                                        com.fs.starfarer.api.combat.listeners.ApplyDamageResultAPI r) {
            float dmg = r.getDamageToHull() + r.getTotalDamageToArmor() + 0.35f * r.getDamageToShields() + 0.2f * r.getEmpDamage();
            if (dmg <= 0f) return;
            org.lwjgl.util.vector.Vector2f at = null;
            if (source instanceof com.fs.starfarer.api.combat.DamagingProjectileAPI) at = ((com.fs.starfarer.api.combat.DamagingProjectileAPI) source).getLocation();
            else if (source instanceof com.fs.starfarer.api.combat.BeamAPI) at = ((com.fs.starfarer.api.combat.BeamAPI) source).getTo();
            else if (source instanceof com.fs.starfarer.api.combat.CombatEntityAPI) at = ((com.fs.starfarer.api.combat.CombatEntityAPI) source).getLocation();
            if (at == null) at = target.getLocation();
            if (hits.size() < 200) hits.add(new RoomShake.Hit(dmg, r.isDps(), at.x, at.y));
        }
    }
    private static final float RIGHT_MARGIN = 100f;      // gap to the screen's right edge for a picture with align "right"
    private LazyFont font;
    private LazyFont.DrawableString str;
    private boolean fontFailed = false;

    // current callout
    private String text = null;
    private Color accent = CYAN, textColor = CYAN_TEXT;
    private float age = 0f, life = 0f;
    private boolean megaCharging = false;

    // edge detection
    private ShipAPI lastShip = null;
    private ShipAPI lastListenerShip = null;
    private float lastMegaCharge = 0f;
    private boolean lastSystemOn = false;

    @Override
    public void advance(float amount, List<InputEventAPI> events) {
        CombatEngineAPI engine = Global.getCombatEngine();
        if (engine == null || engine.isPaused()) return;
        ShipAPI ship = engine.getPlayerShip();
        if (!flownByPlayer(engine, ship)) {
            text = null;
            lastShip = null;
            CURRENT = null;
            crew.clear();
            hits.clear();
            return;
        }
        if (ship != lastShip) {
            resetDamageWatch(ship);
            lastShip = ship;
            LOG.info("[HUD-CMD-SEAT] cockpit HUD on for " + ship.getName() + " (" + group(ship)
                    + " picture, autopilot flag " + engine.isUIAutopilotOn() + ")");
            chargeW = null;
            shootW = null;
            lastCharge.clear();
            lastSystemOn = ship.getSystem() != null && ship.getSystem().isActive();
            text = null;
            crew.reset(fileOf.get(pictureFor(ship)));
            if (lastListenerShip != null) lastListenerShip.removeListener(hitListener);
            ship.addListener(hitListener);
            lastListenerShip = ship;
            hits.clear();
            SpriteAPI pic = pictureFor(ship);
            room.reset(ship, pic == null ? 600f : pic.getWidth(), pic == null ? 400f : pic.getHeight());
        }
        if (text != null) {
            age += amount;
            if (age >= life) { text = null; curPrio = 0; curType = null; flashing = false; }
        }

        // big charged weapons fired from the selected group
        trackChargedWeapons(ship);

        // the ship system: its name for as long as it runs
        ShipSystemAPI sys = ship.getSystem();
        boolean on = sys != null && sys.isActive();
        if (on && !lastSystemOn) {
            if (!critHolding()) { show(systemLabel(sys), RED, RED_TEXT, HOLD); hold = Hold.SYSTEM; }
            crew.event("SYSTEM_ON", sys.getDisplayName());
            megaCharging = false;
        }
        if (hold == Hold.SYSTEM && text != null && !on) release();
        lastSystemOn = on;
        float traumaBefore = trauma;
        watchDamage(ship);
        if (crew.hasCrew()) {
            // every hit throws the room about; the big damage thresholds throw it hardest
            for (RoomShake.Hit h : hits) {
                String side = room.hit(ship, h);
                if (side != null) { crew.event("UNDER_FIRE", side); flash = Math.max(flash, 0.3f); }
            }
            if (trauma > traumaBefore) room.kickRandom(Math.min(2.2f, (trauma - traumaBefore) * 2.5f));
            room.advance(amount, ship.getHullLevel());
        } else {
            // the single pilot's close-up: every hit also jolts the camera, on top of the damage thresholds
            for (RoomShake.Hit h : hits) trauma += hitTrauma(ship, h.dmg, h.dps);
            trauma = Math.min(1f, trauma);
        }
        hits.clear();
        readEvents(engine);
        runQueue(amount);
        crew.advance(amount, ship, engine);
        shakeT += amount;
        // no lasting heavy shake under 25% hull: the hits and thresholds shake as usual, and in between only the light,
        // uneven "machine failing" tremor in shakeOffset runs; lost modules never keep it going
        trauma = Math.max(0f, trauma - TRAUMA_DRAIN * amount);
        hullNow = ship.getHullLevel();
        if (hullNow < CRIT_HULL) {
            hiccupIn -= amount;
            hiccup = Math.max(0f, hiccup - amount / 0.18f);
            if (hiccupIn <= 0f) {
                // a stutter of the failing machinery: a short jolt in a random direction, every 1.2-3.5 s
                hiccupIn = 1.2f + (float) Math.random() * 2.3f;
                hiccup = 1f;
                hiccupDir = (float) (Math.random() * Math.PI * 2);
            }
        } else {
            hiccup = 0f;
        }
        // the red edge flash fades in ~0.5s; under 25% hull it keeps throbbing like an alarm
        float critPulse = ship.getHullLevel() < CRIT_HULL ? 0.35f + 0.25f * (float) Math.sin(shakeT * 6f) : 0f;
        flash = Math.max(critPulse, flash - 1.8f * amount);
        CURRENT = text;
    }

    // ---------------------------------------------------------------- events from other mods

    /** Engine custom data: List<String[]> {event, token} that other mods (DarkTerror's Dark Lance) append to. */
    public static final String EVENTS_KEY = "hud_command_seat_crew_events";
    private int eventsRead = 0;

    /**
     * Crew lines asked for by other mods: LANCE_CHARGE / LANCE_FIRE / LANCE_BLOCKED when the player's own
     * Dark Terror charges, fires or holds its Dark Lance; LANCE_DANGER when the player's ship sits in a friendly
     * Dark Lance's firing line while it charges - that one also takes the callout panel, red and blinking.
     */
    private void readEvents(CombatEngineAPI engine) {
        Object o = engine.getCustomData().get(EVENTS_KEY);
        if (!(o instanceof List)) { eventsRead = 0; return; }
        List<?> list = (List<?>) o;
        if (eventsRead > list.size()) eventsRead = 0;
        for (; eventsRead < list.size(); eventsRead++) {
            Object e = list.get(eventsRead);
            if (!(e instanceof String[]) || ((String[]) e).length == 0) continue;
            String[] ev = (String[]) e;
            String token = ev.length > 1 ? ev[1] : null;
            crew.event(ev[0], token);
            if ("LANCE_DANGER".equals(ev[0]) && !critHolding()) {
                show("CLEAR THE LANCE LINE!", RED, RED_TEXT, 2.5f);
                curPrio = P_HULL;
                curType = "LANCE";
                flashing = true;
                flash = Math.max(flash, 0.4f);
            }
        }
    }

    // ---------------------------------------------------------------- damage: shake and callouts (plan C)

    private static final float CRIT_HULL = 0.25f, HALF = 0.5f;
    private static final float TRAUMA_DRAIN = 1.0f;
    private static final float MAX_SHAKE = 40f;          // px at UI scale 1, at full trauma
    private static final float MAX_ROLL = 3.5f;          // degrees of roll at full trauma
    private float flash = 0f;                            // red flash at the screen edges, 0..1
    private static final float MERGE_TIME = 0.8f, QUEUE_TTL = 2f, DAMAGE_TIME = 2f, CRIT_MIN = 2f;
    private static final int P_BINDER = 1, P_ARMOR = 1, P_HULL = 2, P_SKILL = 3, P_ALL_BINDERS = 3, P_CRIT = 4;
    private static final Color ORANGE = new Color(255, 150, 40);
    private static final Color ORANGE_TEXT = new Color(255, 230, 200);

    private float trauma = 0f, shakeT = 0f;
    // the critical-hull tremor (hull under 25%): its level, and the occasional stutter
    private float hullNow = 1f, hiccup = 0f, hiccupIn = 1f, hiccupDir = 0f;
    private int lastBinders = 0;
    private boolean armorArmed = true, hullArmed = true, critArmed = true;

    // what the panel shows now
    private int curPrio = 0;
    private String curType = null;
    private int curCount = 0;
    private boolean flashing = false;

    private static class Pending {
        String type; int prio; int count; float age;
        Pending(String type, int prio, int count) { this.type = type; this.prio = prio; this.count = count; }
    }
    private final List<Pending> queue = new java.util.ArrayList<Pending>();

    private void resetDamageWatch(ShipAPI ship) {
        trauma = 0f;
        queue.clear();
        lastBinders = livingModules(ship).size();
        float armor = armorLevel(ship), hull = ship.getHullLevel();
        armorArmed = armor >= HALF;
        hullArmed = hull >= HALF;
        critArmed = hull >= CRIT_HULL;
    }

    /** Damage events: each threshold once when crossed (re-armed above it with a margin), each Binder as it dies. */
    private void watchDamage(ShipAPI ship) {
        int binders = livingModules(ship).size();
        if (binders < lastBinders) {
            int lost = lastBinders - binders;
            if (binders == 0 && lastBinders > 1) {
                trauma += 0.7f; flash = Math.max(flash, 0.9f);
                damage("ALL_BINDERS", P_ALL_BINDERS, 1);
                crew.event("MODULE_LOST", null);
            } else {
                trauma += 0.45f * lost; flash = Math.max(flash, 0.6f);
                damage("BINDER", P_BINDER, lost);
                crew.event("MODULE_LOST", null);
            }
        }
        lastBinders = binders;

        float armor = armorLevel(ship), hull = ship.getHullLevel();
        if (armorArmed && armor < HALF) { armorArmed = false; trauma += 0.5f; flash = Math.max(flash, 0.6f); damage("ARMOR", P_ARMOR, 1); crew.event("ARMOR", null); }
        else if (!armorArmed && armor > HALF + 0.05f) armorArmed = true;
        if (hullArmed && hull < HALF) { hullArmed = false; trauma += 0.55f; flash = Math.max(flash, 0.75f); damage("HULL", P_HULL, 1); crew.event("HULL", null); }
        else if (!hullArmed && hull > HALF + 0.05f) hullArmed = true;
        if (critArmed && hull < CRIT_HULL) { critArmed = false; trauma += 1f; flash = 1f; damage("CRIT", P_CRIT, 1); crew.event("CRIT", null); }
        else if (!critArmed && hull > CRIT_HULL + 0.05f) critArmed = true;
        trauma = Math.min(1f, trauma);
    }

    /** A damage callout: merged with the same kind if it is fresh, shown now if it outranks the panel, else queued. */
    private void damage(String type, int prio, int count) {
        if (text != null && type.equals(curType) && age < MERGE_TIME) {
            curCount += count;
            text = label(type, curCount);
            life = Math.max(life, age + DAMAGE_TIME);
            return;
        }
        for (Pending p : queue) {
            if (p.type.equals(type) && p.age < MERGE_TIME) { p.count += count; return; }
        }
        boolean panelFree = text == null;
        boolean outranks = prio > curPrio && (curPrio != P_SKILL || prio >= P_CRIT);
        boolean critHolding = curPrio == P_CRIT && age < CRIT_MIN;
        if (panelFree || (outranks && !critHolding)) {
            showDamage(type, prio, count);
        } else {
            queue.add(new Pending(type, prio, count));
        }
    }

    /** Queued callouts age out after 2s; when the panel is free the most urgent waiting one goes up. */
    private void runQueue(float amount) {
        for (java.util.Iterator<Pending> it = queue.iterator(); it.hasNext(); ) {
            Pending p = it.next();
            p.age += amount;
            if (p.age > QUEUE_TTL) it.remove();
        }
        if (text != null || queue.isEmpty()) return;
        Pending best = null;
        for (Pending p : queue) if (best == null || p.prio > best.prio) best = p;
        queue.remove(best);
        showDamage(best.type, best.prio, best.count);
    }

    private void showDamage(String type, int prio, int count) {
        boolean red = prio >= P_ALL_BINDERS;
        show(label(type, count), red ? RED : ORANGE, red ? RED_TEXT : ORANGE_TEXT, type.equals("CRIT") ? Math.max(DAMAGE_TIME, CRIT_MIN) : DAMAGE_TIME);
        curPrio = prio;
        curType = type;
        curCount = count;
        flashing = type.equals("CRIT");
        megaCharging = false;
    }

    private static String label(String type, int count) {
        if ("BINDER".equals(type)) return count > 1 ? count + " MODULES LOST!" : "MODULE LOST!";
        if ("ALL_BINDERS".equals(type)) return "ALL MODULES LOST!";
        if ("ARMOR".equals(type)) return "ARMOR BREACHED!";
        if ("HULL".equals(type)) return "HULL DAMAGED!";
        return "WARNING: HULL CRITICAL!";
    }

    /** Average armor left across the main hull's armor cells, 0..1. */
    private static float armorLevel(ShipAPI ship) {
        com.fs.starfarer.api.combat.ArmorGridAPI g = ship.getArmorGrid();
        if (g == null || g.getMaxArmorInCell() <= 0f) return 1f;
        float sum = 0f;
        int n = 0;
        for (float[] col : g.getGrid()) for (float v : col) { sum += v; n++; }
        return n == 0 ? 1f : Math.max(0f, Math.min(1f, sum / (n * g.getMaxArmorInCell())));
    }

    /**
     * Trauma from one hit: strength = sqrt(damage / an average hit for the ship's size), at most 2.2;
     * 0.3 trauma per unit (an average hit ~7 px, 0.3 degrees), at most 0.6 from one hit; beam / continuous damage ticks
     * count 15%. Shields 35%, EMP 20% (weighted in the listener).
     */
    static float hitTrauma(ShipAPI ship, float dmg, boolean dps) {
        float ref;
        switch (ship.getHullSize()) {
            case CAPITAL_SHIP: ref = 700f; break;
            case CRUISER: ref = 450f; break;
            case DESTROYER: ref = 250f; break;
            default: ref = 120f; break;
        }
        float units = Math.min(2.2f, (float) Math.sqrt(Math.max(0f, dmg) / ref));
        float add = Math.min(0.6f, 0.3f * units);
        return dps ? add * 0.15f : add;
    }

    /** The cockpit HUD's offset this frame: trauma squared times a few out-of-step waves. */
    // Plus, while the hull is under 25%, a light uneven tremor of failing machinery: a rough judder of 1.5-3.5 px (more
    // the lower the hull) and a short stutter jolt of 5-9 px every 1.2-3.5 s.
    private float[] shakeOffset(float s) {
        float t = shakeT;
        float amp = MAX_SHAKE * s * (float) Math.pow(trauma, 1.5);
        float x = 0f, y = 0f, roll = 0f;
        if (amp >= 0.05f) {
            x = (float) (Math.sin(t * 47f) * 0.6 + Math.sin(t * 83f + 1.3f) * 0.4) * amp;
            y = (float) (Math.sin(t * 53f + 0.7f) * 0.6 + Math.sin(t * 97f + 2.1f) * 0.4) * amp;
            roll = MAX_ROLL * trauma * trauma * (float) Math.sin(t * 31f + 0.4f);
        }
        if (hullNow < CRIT_HULL) {
            float sev = Math.max(0f, Math.min(1f, (CRIT_HULL - hullNow) / CRIT_HULL));
            float judder = (1.5f + 2f * sev) * s;
            // low, rough frequencies with a little noise: a machine running unevenly, not an impact
            x += judder * (float) (Math.sin(t * 13f) * 0.5 + Math.sin(t * 29f + 1f) * 0.3 + (Math.random() - 0.5) * 0.4);
            y += judder * (float) (Math.sin(t * 11f + 0.6f) * 0.5 + Math.sin(t * 23f + 2f) * 0.3 + (Math.random() - 0.5) * 0.4);
            roll += 0.25f * sev * (float) Math.sin(t * 7f);
            if (hiccup > 0f) {
                float j = (5f + 4f * sev) * s * hiccup * hiccup;
                x += j * (float) Math.cos(hiccupDir);
                y += j * (float) Math.sin(hiccupDir);
            }
        }
        return new float[] { x, y, roll };
    }

    /** The callout on screen now (null when none). */
    public static volatile String CURRENT = null;

    private enum Hold { NONE, SHOOT, SYSTEM }
    private Hold hold = Hold.NONE;
    private static final float HOLD = 15f;   // safety cap for a held callout

    /** "WARNING: HULL CRITICAL!" keeps the panel for its first 2s, even against a weapon / system callout. */
    private boolean critHolding() {
        return text != null && curPrio == P_CRIT && age < CRIT_MIN;
    }

    /** Ends a held callout: it fades out from here. */
    private void release() {
        hold = Hold.NONE;
        life = Math.min(life, age + FADE_OUT);
    }

    // ---------------------------------------------------------------- big charged weapons and the ship system

    private WeaponAPI chargeW = null, shootW = null;
    private float chargeStart = 0f;
    private boolean chargeShown = false;
    private final java.util.Map<WeaponAPI, Float> lastCharge = new java.util.HashMap<WeaponAPI, Float>();

    /**
     * A weapon of the selected group that charges for 0.3s or more: its name while charging, then "SHOOOOT!!!!" (held
     * while a beam is out, 1.5s for a gun). Weapons that fire at once (most guns) never call out.
     */
    private void trackChargedWeapons(ShipAPI ship) {
        float now = shakeT;
        List<WeaponAPI> group = ship.getSelectedGroupAPI() == null ? null : ship.getSelectedGroupAPI().getWeaponsCopy();
        if (chargeW == null && group != null) {
            for (WeaponAPI w : group) {
                Float l = lastCharge.get(w);
                float c = w.getChargeLevel();
                if (c > 0f && c < 1f && c > (l == null ? 0f : l) && (l == null || l <= 0f) && w.getCooldownRemaining() <= 0f) {
                    chargeW = w;
                    chargeStart = now;
                    chargeShown = false;
                    break;
                }
            }
        }
        if (chargeW != null) {
            float c = chargeW.getChargeLevel();
            Float l = lastCharge.get(chargeW);
            float last = l == null ? 0f : l;
            boolean big = now - chargeStart >= BIG_CHARGE;
            if (c < 1f && c < last) {
                // called off before it fired
                if (chargeShown && text != null && hold == Hold.NONE && megaCharging) text = null;
                megaCharging = false;
                chargeW = null;
            } else if (c >= 1f) {
                if (chargeShown || big) crew.event("BIG_SHOT", chargeW.getDisplayName());
                if ((chargeShown || big) && !critHolding()) {
                    if (chargeW.isBeam()) { show("SHOOOOT!!!!", CYAN, Color.WHITE, HOLD); hold = Hold.SHOOT; shootW = chargeW; }
                    else show("SHOOOOT!!!!", CYAN, Color.WHITE, GUN_SHOOT_TIME);
                }
                megaCharging = false;
                chargeW = null;
            } else if (!chargeShown && big) {
                chargeShown = true;
                if (!critHolding()) show(weaponLabel(chargeW), CYAN, CYAN_TEXT, CHARGE_MAX_TIME);
                megaCharging = true;
            }
        }
        // "SHOOOOT!!!!" for a beam stays up while the beam is out, then fades
        if (hold == Hold.SHOOT && text != null && (shootW == null || !beamOut(shootW, shootW.getChargeLevel()))) {
            release();
            shootW = null;
        }
        for (WeaponAPI w : ship.getAllWeapons()) lastCharge.put(w, w.getChargeLevel());
    }

    private static String weaponLabel(WeaponAPI w) {
        String n = w.getDisplayName();
        return (n == null || n.isEmpty() ? "MAIN GUN" : n).toUpperCase();
    }

    private static String systemLabel(ShipSystemAPI sys) {
        String n = sys.getDisplayName();
        return (n == null || n.isEmpty() ? "SYSTEM" : n).toUpperCase() + "!!";
    }

    /** The ship's living station modules (a ship without modules has none, and never calls one out). */
    private static List<ShipAPI> livingModules(ShipAPI ship) {
        List<ShipAPI> out = new java.util.ArrayList<ShipAPI>();
        List<ShipAPI> modules = ship.getChildModulesCopy();
        if (modules == null) return out;
        for (ShipAPI m : modules) {
            if (m.getStationSlot() == null) continue;
            if (m.isAlive() && !m.isHulk() && m.getHitpoints() > 0f) out.add(m);
        }
        return out;
    }

    private static boolean beamOut(WeaponAPI mega, float charge) {
        if (charge >= 1f) return true;
        for (com.fs.starfarer.api.combat.BeamAPI b : mega.getBeams()) {
            if (b.getBrightness() > 0.05f) return true;
        }
        return false;
    }

    private void show(String t, Color a, Color tc, float duration) {
        hold = Hold.NONE;
        curPrio = P_SKILL;      // a weapon / system callout; showDamage() overrides these right after
        curType = null;
        curCount = 0;
        flashing = false;
        text = t;
        accent = a;
        textColor = tc;
        age = 0f;
        life = duration;
    }

    private static boolean flownByPlayer(CombatEngineAPI engine, ShipAPI ship) {
        // the player's own ship (the autopilot flag is not used: it can read "on" while the player is at the helm);
        // not a fighter, and not DarkTerror's Aerial Dominator, which has a cockpit HUD of its own
        if (ship == null || !ship.isAlive() || ship.isHulk() || ship.isFighter() || ship.getHullSpec() == null) return false;
        return !(DT_AERIAL.equals(ship.getHullSpec().getBaseHullId())
                && Global.getSettings().getModManager().isModEnabled("DarkTerror"));
    }

    // carrier test: weapon weight (small 1, medium 2, large 4) per built-in fighter bay. Vanilla carriers (Condor 2,
    // Shepherd 2, Heron 2.7, Drover 3, Mora 4, Scintilla 4, Astral 4.3) sit at 4.5 or less; gunships with bays (Tempest 5,
    // Gemini 6, Legion 6.5, Apex 9, Venture 12, Odyssey 15, Anubis 16) above. A carrier hullmod lets a ship up to 8 count.
    private static final float CARRIER_WEIGHT_PER_BAY = 4.5f;
    private static final float CARRIER_WEIGHT_PER_BAY_WITH_MOD = 8f;
    private static final String[] CARRIER_HULLMODS = { "expanded_deck_crew", "recovery_shuttles", "defensive_targeting_array" };

    /**
     * carrier first, else the hull size: frigate, destroyer, cruiser, capital. A carrier needs fighter bays of its own
     * hull (Converted Hangar does not make one) and few weapons for its wings, or a carrier hullmod and not too many.
     */
    static String group(ShipAPI ship) {
        if (isCarrier(ship)) return "carrier";
        switch (ship.getHullSize()) {
            case FRIGATE: return "frigate";
            case DESTROYER: return "destroyer";
            case CRUISER: return "cruiser";
            case CAPITAL_SHIP: return "capital";
            default: return "frigate";
        }
    }

    static boolean isCarrier(ShipAPI ship) {
        try {
            int bays = ship.getHullSpec().getFighterBays();
            if (bays <= 0) return false;
            float weight = 0f;
            for (com.fs.starfarer.api.loading.WeaponSlotAPI slot : ship.getHullSpec().getAllWeaponSlotsCopy()) {
                if (!slot.isWeaponSlot() || slot.isDecorative() || slot.isSystemSlot() || slot.isStationModule() || slot.isHidden()) continue;
                switch (slot.getSlotSize()) {
                    case LARGE: weight += 4f; break;
                    case MEDIUM: weight += 2f; break;
                    default: weight += 1f; break;
                }
            }
            float perBay = weight / bays;
            if (perBay <= CARRIER_WEIGHT_PER_BAY) return true;
            if (perBay <= CARRIER_WEIGHT_PER_BAY_WITH_MOD && ship.getVariant() != null) {
                for (String id : CARRIER_HULLMODS) if (ship.getVariant().hasHullMod(id)) return true;
            }
            return false;
        } catch (Throwable e) {
            return ship.getNumFighterBays() > 0;
        }
    }

    /**
     * The ship's picture: one of its group's (picked by ship, so it keeps it), else the default one. Only pictures whose
     * gender fits the captain are used (the ship's captain, else the player's own character from the new-game choice):
     * "male" / "female" pictures for that gender, "any" for everyone; if none fit, every picture of the group is used.
     */
    private SpriteAPI pictureFor(ShipAPI ship) {
        if (!picturesLoaded) loadPictures();
        List<SpriteAPI> list = pictures.get(group(ship));
        if (list == null || list.isEmpty()) list = pictures.get("default");
        if (list == null || list.isEmpty()) return null;
        String g = captainGender(ship);
        if (g != null) {
            List<SpriteAPI> fit = new java.util.ArrayList<SpriteAPI>();
            for (SpriteAPI sp : list) {
                String pg = genderOf.get(sp);
                if (pg == null || pg.equals("any") || pg.equals(g)) fit.add(sp);
            }
            if (!fit.isEmpty()) list = fit;
        }
        String key = ship.getFleetMemberId() != null ? ship.getFleetMemberId() : ship.getId();
        return list.get(Math.abs(key.hashCode() % list.size()));
    }

    /** "male", "female" or null (unknown, or a gender the pictures do not cover). */
    private static String captainGender(ShipAPI ship) {
        try {
            com.fs.starfarer.api.characters.PersonAPI p = ship.getCaptain();
            if (p == null || p.isDefault()) {
                if (Global.getSector() != null) p = Global.getSector().getPlayerPerson();
            }
            if (p == null || p.getGender() == null) return null;
            switch (p.getGender()) {
                case MALE: return "male";
                case FEMALE: return "female";
                default: return null;
            }
        } catch (Throwable e) {
            return null;
        }
    }

    /** Reads data/config/hud_command_seat_images.csv; a missing or unreadable picture is skipped with a log line. */
    private void loadPictures() {
        picturesLoaded = true;
        try {
            org.json.JSONArray rows = Global.getSettings().getMergedSpreadsheetDataForMod("file", "data/config/hud_command_seat_images.csv", "hud_command_seat");
            for (int i = 0; i < rows.length(); i++) {
                org.json.JSONObject row = rows.getJSONObject(i);
                String file = row.optString("file", "").trim();
                String grp = row.optString("group", "").trim().toLowerCase();
                if (file.isEmpty() || grp.isEmpty()) continue;
                String path = "graphics/hud_command_seat/" + file;
                try {
                    Global.getSettings().loadTexture(path);
                    SpriteAPI sp = Global.getSettings().getSprite(path);
                    if (sp == null || sp.getWidth() <= 0f) continue;
                    String gen = row.optString("gender", "any").trim().toLowerCase();
                    genderOf.put(sp, gen.isEmpty() ? "any" : gen);
                    alignOf.put(sp, row.optString("align", "center").trim().toLowerCase());
                    fileOf.put(sp, file);
                    // "frigate|mecha": one picture can serve several groups
                    for (String one : grp.split("\\|")) {
                        one = one.trim();
                        if (one.isEmpty()) continue;
                        List<SpriteAPI> list = pictures.get(one);
                        if (list == null) { list = new java.util.ArrayList<SpriteAPI>(); pictures.put(one, list); }
                        list.add(sp);
                    }
                } catch (Throwable e) {
                    LOG.warn("[HUD-CMD-SEAT] picture " + path + " could not be loaded: " + e);
                }
            }
        } catch (Throwable e) {
            LOG.warn("[HUD-CMD-SEAT] could not read hud_command_seat_images.csv: " + e);
        }
        LOG.info("[HUD-CMD-SEAT] pictures by group: " + pictures.keySet());
    }

    // ---------------------------------------------------------------- drawing

    @Override
    public void renderInUICoords(ViewportAPI viewport) {
        CombatEngineAPI engine = Global.getCombatEngine();
        if (engine == null || engine.getCombatUI() == null || !engine.isUIShowingHUD()) return;
        ShipAPI ship = engine.getPlayerShip();
        if (!flownByPlayer(engine, ship)) return;
        float alpha = 1f - engine.getCombatUI().getCommandUIOpacity();
        if (alpha <= 0f) return;

        SpriteAPI pilot = pictureFor(ship);
        if (pilot == null || pilot.getWidth() <= 0f) return;

        float s = Global.getSettings().getScreenScaleMult();
        int width = (int) (Display.getWidth() * Display.getPixelScaleFactor());
        int height = (int) (Display.getHeight() * Display.getPixelScaleFactor());
        float w = pilot.getWidth() * s;
        float h = pilot.getHeight() * s;
        // "right": the picture's right edge sits RIGHT_MARGIN px (UI-scaled) from the screen's right edge; else centered
        float cx = "right".equals(alignOf.get(pilot)) ? width - RIGHT_MARGIN * s - w / 2f : width / 2f;

        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glViewport(0, 0, width, height);
        GL11.glMatrixMode(GL11.GL_PROJECTION);
        GL11.glPushMatrix();
        GL11.glLoadIdentity();
        GL11.glOrtho(0, width, 0, height, -1, 1);
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glPushMatrix();
        GL11.glLoadIdentity();
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        if (flash > 0.01f) drawEdgeFlash(width, height, flash * alpha);   // screen space, does not shake
        boolean roomMode = crew.hasCrew();
        float[] shake = roomMode ? room.offset(s) : shakeOffset(s);
        GL11.glTranslatef(shake[0], shake[1], 0f);   // the whole cockpit HUD jolts with the hits...
        GL11.glTranslatef(cx, h * 0.5f, 0f);
        GL11.glRotatef(shake[2], 0f, 0f, 1f);        // ...and rolls about its center
        GL11.glTranslatef(-cx, -h * 0.5f, 0f);

        GL11.glEnable(GL11.GL_TEXTURE_2D);
        pilot.setSize(w, h);
        pilot.setAlphaMult(alpha);
        // the cockpit lights go red with the hits
        float red = Math.min(1f, flash * 0.8f);
        float light = roomMode ? room.brightness() : 1f;   // the cabin lights flicker after heavy hits
        pilot.setColor(new Color(Math.round(255 * light), Math.round(255 * light * (1f - 0.55f * red)), Math.round(255 * light * (1f - 0.6f * red))));
        pilot.setNormalBlend();
        pilot.render(cx - w / 2f, 0f);
        if (roomMode) { room.renderSparks(cx - w / 2f, 0f, s, alpha); GL11.glEnable(GL11.GL_TEXTURE_2D); }

        if (text != null) drawCallout(cx, h - HEAD_FROM_TOP * s, s, alpha);
        crew.render(cx - w / 2f, 0f, pilot.getHeight(), s, alpha, width);

        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glPopMatrix();
        GL11.glMatrixMode(GL11.GL_PROJECTION);
        GL11.glPopMatrix();
        GL11.glPopAttrib();
    }

    /** High Tech-style panel right of the pilot's head: chamfered dark plate, accent frame and bar, bold capitals. */
    private void drawCallout(float cx, float headY, float s, float alpha) {
        if (font == null && !fontFailed) {
            try {
                font = LazyFont.loadFont("graphics/fonts/orbitron24aabold.fnt");
                str = font.createText("", Color.WHITE, 24f);
            } catch (Throwable e) {
                fontFailed = true;
            }
        }
        if (font == null) return;

        float fade = Math.min(1f, (life - age) / FADE_OUT) * alpha;
        float wipe = Math.min(1f, age / WIPE_IN);
        boolean flicker = age < 0.3f && ((int) (age * 40f)) % 3 == 0;   // a brief CRT flicker as it comes on
        if (flicker) fade *= 0.5f;
        if (flashing) fade *= 0.55f + 0.45f * (float) Math.abs(Math.sin(age * 9f));   // the critical warning blinks

        boolean danger = curType != null;   // a damage callout: red alert styling
        str.setFontSize((danger ? 28f : 24f) * s);
        str.setText(text);
        float tw = str.getWidth();
        float th = str.getHeight();
        float icon = danger ? 30f * s : 0f;  // room for the warning triangle
        float padX = 14f * s, padY = 7f * s, cut = 9f * s;
        float pw = (tw + padX * 2f + 6f * s + icon) * wipe;
        float ph = th + padY * 2f;
        float x = cx + PANEL_GAP_X * s;
        float y = headY - ph / 2f;
        if (danger) {
            // the alert panel jitters on its own, harder with the hits
            float j = (2f + 6f * trauma) * s;
            x += (float) (Math.random() - 0.5) * j;
            y += (float) (Math.random() - 0.5) * j;
        }

        GL11.glDisable(GL11.GL_TEXTURE_2D);
        // leader line from the helmet to the panel
        color(accent, 0.8f * fade);
        GL11.glLineWidth(Math.max(1f, 1.5f * s));
        GL11.glBegin(GL11.GL_LINE_STRIP);
        GL11.glVertex2f(cx + 22f * s, headY);
        GL11.glVertex2f(cx + 40f * s, headY + 10f * s);
        GL11.glVertex2f(x, headY + 10f * s);
        GL11.glEnd();

        if (pw > cut * 2f) {
            // plate: top-left and bottom-right corners cut
            float[][] pts = {{x + cut, y + ph}, {x + pw, y + ph}, {x + pw, y + cut}, {x + pw - cut, y}, {x, y}, {x, y + ph - cut}};
            float pulse = 0.5f + 0.5f * (float) Math.abs(Math.sin(age * 10f));
            if (danger) color(new Color(110, 0, 0), (0.55f + 0.25f * pulse) * fade);   // red alert plate
            else color(Color.BLACK, 0.62f * fade);
            GL11.glBegin(GL11.GL_POLYGON);
            for (float[] p : pts) GL11.glVertex2f(p[0], p[1]);
            GL11.glEnd();
            if (danger) GL11.glLineWidth(Math.max(1f, 2.5f * s));
            color(danger ? lerpColor(accent, Color.WHITE, pulse * 0.5f) : accent, fade);
            GL11.glBegin(GL11.GL_LINE_LOOP);
            for (float[] p : pts) GL11.glVertex2f(p[0], p[1]);
            GL11.glEnd();
            GL11.glLineWidth(Math.max(1f, 1.5f * s));
            // accent bar on the left and a short tick under the plate
            color(accent, 0.9f * fade);
            quad(x + 3f * s, y + 4f * s, 3f * s, ph - cut - 6f * s);
            quad(x + pw - cut - 40f * s, y - 4f * s, 40f * s, 2f * s);
            if (danger && wipe >= 1f) {
                hazardStripes(x, y + ph + 3f * s, pw, 6f * s, s, fade);   // scrolling warning stripes above and below
                hazardStripes(x, y - 9f * s, pw - cut - 46f * s, 6f * s, s, fade);
                warningTriangle(x + padX + 6f * s + icon * 0.42f, y + ph * 0.5f, icon * 0.42f, pulse, fade);
            }
        }
        GL11.glLineWidth(1f);

        if (wipe >= 1f) {
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            float tx = x + padX + 6f * s + icon;
            str.setBaseColor(new Color(0, 0, 0, Math.round(200 * fade)));
            str.draw(tx + 2f * s, y + ph - padY - 2f * s);
            Color tc = danger && flashing ? lerpColor(textColor, new Color(255, 240, 80), (float) Math.abs(Math.sin(age * 9f))) : textColor;
            str.setBaseColor(new Color(tc.getRed(), tc.getGreen(), tc.getBlue(), Math.round(255 * fade)));
            str.draw(tx, y + ph - padY);
        }
    }

    /** Diagonal red/black warning stripes, scrolling sideways. */
    private void hazardStripes(float x, float y, float w, float h, float s, float fade) {
        if (w <= 0f) return;
        float step = 12f * s, off = (shakeT * 40f * s) % (step * 2f);
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        for (float sx = x - step * 2f + off; sx < x + w; sx += step * 2f) {
            float a = Math.max(x, sx), b = Math.min(x + w, sx + step);
            if (b <= a) continue;
            color(accent, 0.85f * fade);
            GL11.glBegin(GL11.GL_QUADS);
            GL11.glVertex2f(a, y);
            GL11.glVertex2f(b, y);
            GL11.glVertex2f(Math.min(x + w, b + h), y + h);
            GL11.glVertex2f(Math.min(x + w, a + h), y + h);
            GL11.glEnd();
        }
    }

    /** A red triangle with an exclamation mark. */
    private void warningTriangle(float cx, float cy, float r, float pulse, float fade) {
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        color(lerpColor(new Color(255, 60, 30), new Color(255, 220, 60), pulse), fade);
        GL11.glBegin(GL11.GL_TRIANGLES);
        GL11.glVertex2f(cx, cy + r);
        GL11.glVertex2f(cx - r * 1.1f, cy - r * 0.8f);
        GL11.glVertex2f(cx + r * 1.1f, cy - r * 0.8f);
        GL11.glEnd();
        color(Color.BLACK, fade);
        quad(cx - r * 0.1f, cy - r * 0.15f, r * 0.2f, r * 0.7f);
        quad(cx - r * 0.1f, cy - r * 0.58f, r * 0.2f, r * 0.2f);
    }

    /** Red glow along the screen edges: a flash on each hit, a throbbing alarm under 25% hull. */
    private static void drawEdgeFlash(int width, int height, float a) {
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        float bx = width * 0.12f, by = height * 0.16f;
        float r = 1f, g = 0.08f, b = 0.04f, edge = Math.min(0.55f, 0.55f * a);
        GL11.glBegin(GL11.GL_QUADS);
        // bottom, top, left, right: opaque at the edge, clear inward
        GL11.glColor4f(r, g, b, edge); GL11.glVertex2f(0, 0); GL11.glVertex2f(width, 0);
        GL11.glColor4f(r, g, b, 0f); GL11.glVertex2f(width, by); GL11.glVertex2f(0, by);
        GL11.glColor4f(r, g, b, edge); GL11.glVertex2f(0, height); GL11.glVertex2f(width, height);
        GL11.glColor4f(r, g, b, 0f); GL11.glVertex2f(width, height - by); GL11.glVertex2f(0, height - by);
        GL11.glColor4f(r, g, b, edge); GL11.glVertex2f(0, 0); GL11.glVertex2f(0, height);
        GL11.glColor4f(r, g, b, 0f); GL11.glVertex2f(bx, height); GL11.glVertex2f(bx, 0);
        GL11.glColor4f(r, g, b, edge); GL11.glVertex2f(width, 0); GL11.glVertex2f(width, height);
        GL11.glColor4f(r, g, b, 0f); GL11.glVertex2f(width - bx, height); GL11.glVertex2f(width - bx, 0);
        GL11.glEnd();
    }

    private static Color lerpColor(Color a, Color b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        return new Color(Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
                Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }

    private static void quad(float x, float y, float w, float h) {
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2f(x, y);
        GL11.glVertex2f(x + w, y);
        GL11.glVertex2f(x + w, y + h);
        GL11.glVertex2f(x, y + h);
        GL11.glEnd();
    }

    private static void color(Color c, float a) {
        GL11.glColor4f(c.getRed() / 255f, c.getGreen() / 255f, c.getBlue() / 255f, Math.max(0f, Math.min(1f, a)));
    }
}
