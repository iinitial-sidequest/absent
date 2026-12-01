package net.noah.absent.client;

import com.google.gson.*;
import net.fabricmc.loader.api.FabricLoader;
import net.noah.absent.client.category.Category;
import net.noah.absent.client.gui.widget.Widget;
import net.noah.absent.client.gui.widget.WidgetManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Persists all widget state (including each farm's route) to absent.json.
 *
 * Schema
 * ------
 * {
 *   "General": { <widget key>: <value>, ... },
 *   "Farming": {
 *     "Farms": [ "My Wheat Farm", "Nether Wart 2", ... ],     // the player's own farms
 *     "General": { <widget key>: <value>, ... },
 *     "Setup": {
 *       "My Wheat Farm": {
 *         "Yaw": "90", "Pitch": "0", "Speed": "100",
 *         "Farm Type": "Warping",
 *         "route": {
 *           "start":     { "x": 0, "y": 0, "z": 0, "inputs": ["ATTACK", "FORWARD"] },
 *           "waypoints": [ { "x": 0, "y": 0, "z": 0, "inputs": [...] }, ... ],
 *           "end":       { "x": 0, "y": 0, "z": 0, "inputs": [] }
 *         }
 *       },
 *       ...
 *     }
 *   },
 *   "Fishing": { ... }
 * }
 *
 * There are NO built-in farms.  "Farming" → "Farms" is the only list of farms; on
 * load each name in it gets its widgets built (WidgetManager.addFarm) before any
 * values are read.  Setup blocks whose name isn't in that list (e.g. left over from
 * older versions) are ignored, never turned into farms.
 *
 * The farm selector and the "New Farm Name" field are session-only and never persisted.
 */
public class ConfigManager {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_FILE = FabricLoader.getInstance()
            .getConfigDir().resolve("absent.json");

    // ── Raw I/O ───────────────────────────────────────────────────────────────

    private static JsonObject loadRaw() {
        if (!Files.exists(CONFIG_FILE)) return new JsonObject();
        try {
            JsonObject json = GSON.fromJson(Files.readString(CONFIG_FILE), JsonObject.class);
            return json != null ? json : new JsonObject();
        } catch (IOException | JsonSyntaxException e) {
            return new JsonObject();
        }
    }

    private static void writeRaw(JsonObject json) {
        try {
            Files.writeString(CONFIG_FILE, GSON.toJson(json));
        } catch (IOException e) {
            System.err.println("[Absent] Failed to write config: " + e.getMessage());
        }
    }

    private static JsonObject getOrCreate(JsonObject parent, String key) {
        if (parent.has(key) && parent.get(key).isJsonObject())
            return parent.getAsJsonObject(key);
        JsonObject child = new JsonObject();
        parent.add(key, child);
        return child;
    }

    // ── Save / load all widgets ───────────────────────────────────────────────

    /**
     * Saves all widget values to disk, plus the list of the player's farms.
     * Per-farm Setup widgets are routed to their own farm block via
     * {@link WidgetManager#WIDGET_CROP} — no currently-selected farm needed.
     */
    public static void save() {
        JsonObject root = loadRaw();

        for (Widget widget : WidgetManager.WIDGETS) {
            JsonObject target = resolveWriteTarget(root, widget);
            widget.saveToConfig(target);
        }

        JsonArray farms = new JsonArray();
        for (String farm : WidgetManager.CROPS) farms.add(farm);
        getOrCreate(root, "Farming").add("Farms", farms);

        writeRaw(root);
    }

    /**
     * Loads the player's farms (building their widgets), then all widget values.
     * Must run after {@link WidgetManager#init()}.
     */
    public static void load() {
        JsonObject root = loadRaw();

        // Farms first, so their widgets exist before values are read into them.
        if (root.has("Farming") && root.get("Farming").isJsonObject()) {
            JsonObject farming = root.getAsJsonObject("Farming");
            if (farming.has("Farms") && farming.get("Farms").isJsonArray()) {
                for (JsonElement e : farming.getAsJsonArray("Farms")) {
                    try {
                        String name = e.getAsString().trim();
                        if (!name.isEmpty()) WidgetManager.addFarm(name);
                    } catch (RuntimeException ignored) {}
                }
            }
        }

        for (Widget widget : WidgetManager.WIDGETS) {
            if (isFarmSelector(widget)) continue;
            JsonObject target = resolveReadTarget(root, widget);
            if (target != null) widget.loadFromConfig(target);
        }
    }

    /** Deletes a farm's saved block and rewrites the farm list. Called when the player deletes a farm. */
    public static void removeFarm(String farm) {
        JsonObject root = loadRaw();
        JsonObject setup = getSetupObjectReadOnly(root);
        if (setup != null) setup.remove(farm);
        writeRaw(root);
        save();
    }

    // ── Routing helpers ───────────────────────────────────────────────────────

    /**
     * Returns the JsonObject into which {@code widget.saveToConfig()} should write.
     *
     * Routing:
     *   - Farm selector                      → throwaway (session-only, never persisted)
     *   - Farming / Setup / per-farm widget  → Farming → Setup → <owning farm>
     *   - Farming / Setup / any other widget → throwaway (e.g. the "New Farm Name" field)
     *   - Any other widget                   → <Category> → [SubCategory]
     */
    private static JsonObject resolveWriteTarget(JsonObject root, Widget widget) {
        if (isFarmSelector(widget)) return new JsonObject();

        if (isFarmingSetup(widget)) {
            String farm = WidgetManager.WIDGET_CROP.get(widget);
            if (farm == null) return new JsonObject(); // not tied to a farm — don't persist
            JsonObject setupObj = getOrCreate(getOrCreate(root, "Farming"), "Setup");
            return getOrCreate(setupObj, farm);
        }

        // Standard routing: Category → [SubCategory]
        JsonObject categoryObj = getOrCreate(root, widget.getCategory().name());
        return widget.getSubCategory() != null
                ? getOrCreate(categoryObj, widget.getSubCategory())
                : categoryObj;
    }

    /**
     * Returns the JsonObject from which {@code widget.loadFromConfig()} should read,
     * or {@code null} if the path doesn't exist (widget keeps its default).
     */
    private static JsonObject resolveReadTarget(JsonObject root, Widget widget) {
        if (isFarmSelector(widget)) return null;

        if (isFarmingSetup(widget)) {
            String farm = WidgetManager.WIDGET_CROP.get(widget);
            if (farm == null) return null;
            JsonObject setupObj = getSetupObjectReadOnly(root);
            if (setupObj == null || !setupObj.has(farm)) return null;
            JsonElement el = setupObj.get(farm);
            return el.isJsonObject() ? el.getAsJsonObject() : null;
        }

        // Standard routing.
        if (!root.has(widget.getCategory().name())) return null;
        JsonObject categoryObj = root.getAsJsonObject(widget.getCategory().name());

        if (widget.getSubCategory() != null) {
            if (!categoryObj.has(widget.getSubCategory())) return null;
            return categoryObj.getAsJsonObject(widget.getSubCategory());
        }
        return categoryObj;
    }

    /** True for any widget in the Farming category's Setup subcategory. */
    private static boolean isFarmingSetup(Widget widget) {
        return widget.getCategory() == Category.Farming
                && "Setup".equals(widget.getSubCategory());
    }

    /** True for the farm-selector dropdown (name == "Farm", in Farming → Setup). */
    private static boolean isFarmSelector(Widget widget) {
        if (WidgetManager.MACRO_SELECTORS.contains(widget)) return true;   // any macro selector (Farm, Gemstone Powder, ...)
        return "Farm".equals(widget.getName()) && isFarmingSetup(widget);
    }

    /** Returns Farming → Setup read-only, or null if it doesn't exist. */
    private static JsonObject getSetupObjectReadOnly(JsonObject root) {
        if (!root.has("Farming") || !root.get("Farming").isJsonObject()) return null;
        JsonObject farmingObj = root.getAsJsonObject("Farming");
        if (!farmingObj.has("Setup")) return null;
        JsonElement el = farmingObj.get("Setup");
        return el.isJsonObject() ? el.getAsJsonObject() : null;
    }

    // ── Misc ──────────────────────────────────────────────────────────────────

    public static JsonElement get(String key) {
        if (!Files.exists(CONFIG_FILE)) return null;
        try {
            JsonObject json = GSON.fromJson(Files.readString(CONFIG_FILE), JsonObject.class);
            if (json == null || !json.has(key)) return null;
            return json.get(key);
        } catch (IOException | JsonSyntaxException e) {
            return null;
        }
    }
}