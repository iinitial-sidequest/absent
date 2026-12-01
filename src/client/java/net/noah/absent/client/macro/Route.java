package net.noah.absent.client.macro;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;

/**
 * A player-built farming route for one crop.
 *
 * Layout
 * ------
 *   start  → middle[0] → middle[1] → … → end        (Warping farm)
 *   start  → middle[0] → middle[1] → … → (back to start)   (Looping farm, end unused)
 *
 * Every waypoint except the end carries a set of {@link Input}s.  Those inputs
 * are held from the moment the player reaches that waypoint until they reach the
 * NEXT waypoint in the route.  (In a looping farm the last waypoint's inputs
 * carry the player back to start.)
 */
public final class Route {

    /** Inputs the player can hold between two waypoints. */
    public enum Input {
        FORWARD("W"), LEFT("A"), BACKWARD("S"), RIGHT("D"),
        ATTACK("ATK"), SPRINT("SPR"), JUMP("JMP");

        public final String label;
        Input(String label) { this.label = label; }
    }

    public static final class Waypoint {
        public BlockPos pos;
        public final EnumSet<Input> inputs = EnumSet.noneOf(Input.class);

        public Waypoint(BlockPos pos, Collection<Input> inputs) {
            this.pos = pos;
            this.inputs.addAll(inputs);
        }

        JsonObject toJson() {
            JsonObject o = new JsonObject();
            o.addProperty("x", pos.getX());
            o.addProperty("y", pos.getY());
            o.addProperty("z", pos.getZ());
            JsonArray arr = new JsonArray();
            for (Input in : inputs) arr.add(in.name());
            o.add("inputs", arr);
            return o;
        }

        static Waypoint fromJson(JsonObject o) {
            BlockPos pos = new BlockPos(o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt());
            EnumSet<Input> in = EnumSet.noneOf(Input.class);
            if (o.has("inputs") && o.get("inputs").isJsonArray()) {
                for (JsonElement e : o.getAsJsonArray("inputs")) {
                    try { in.add(Input.valueOf(e.getAsString())); }
                    catch (IllegalArgumentException ignored) {}
                }
            }
            return new Waypoint(pos, in);
        }
    }

    public Waypoint start;
    public Waypoint end;
    public final List<Waypoint> middle = new ArrayList<>();

    // ── Editing ───────────────────────────────────────────────────────────────

    public void setStart(BlockPos pos) {
        if (start == null) start = new Waypoint(pos, EnumSet.of(Input.ATTACK));
        else               start.pos = pos;
    }

    public void setEnd(BlockPos pos) {
        if (end == null) end = new Waypoint(pos, EnumSet.noneOf(Input.class));
        else             end.pos = pos;
    }

    /** Appends a waypoint, pre-loaded with the inputs of the previous one for convenience. */
    public void addWaypoint(BlockPos pos) {
        middle.add(new Waypoint(pos, defaultInputs()));
    }

    private Collection<Input> defaultInputs() {
        if (!middle.isEmpty()) return middle.get(middle.size() - 1).inputs;
        if (start != null)     return start.inputs;
        return EnumSet.of(Input.ATTACK);
    }

    // ── Execution view ────────────────────────────────────────────────────────

    /** Returns the ordered waypoints the macro walks.  Empty if there is no start. */
    public List<Waypoint> path(boolean looping) {
        List<Waypoint> out = new ArrayList<>();
        if (start == null) return out;
        out.add(start);
        out.addAll(middle);
        if (!looping && end != null) out.add(end);
        return out;
    }

    /** Returns a human-readable reason the route can't run, or null if it's fine. */
    public String validate(boolean looping) {
        if (start == null) return "no Start waypoint set.";
        if (looping) {
            if (middle.isEmpty()) return "a looping route needs at least one waypoint after Start.";
        } else if (end == null) {
            return "a warping route needs an End waypoint.";
        }
        return null;
    }

    // ── Persistence ───────────────────────────────────────────────────────────

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        if (start != null) o.add("start", start.toJson());
        JsonArray arr = new JsonArray();
        for (Waypoint w : middle) arr.add(w.toJson());
        o.add("waypoints", arr);
        if (end != null) o.add("end", end.toJson());
        return o;
    }

    public static Route fromJson(JsonObject o) {
        Route r = new Route();
        r.start = readWaypoint(o, "start");
        r.end   = readWaypoint(o, "end");
        if (o.has("waypoints") && o.get("waypoints").isJsonArray()) {
            for (JsonElement e : o.getAsJsonArray("waypoints")) {
                try { r.middle.add(Waypoint.fromJson(e.getAsJsonObject())); }
                catch (RuntimeException ignored) {}
            }
        }
        return r;
    }

    private static Waypoint readWaypoint(JsonObject o, String key) {
        if (!o.has(key) || !o.get(key).isJsonObject()) return null;
        try { return Waypoint.fromJson(o.getAsJsonObject(key)); }
        catch (RuntimeException e) { return null; }
    }
}