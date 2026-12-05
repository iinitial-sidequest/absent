package net.noah.absent.client.gui.widget;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.noah.absent.client.ConfigManager;
import net.noah.absent.client.category.Category;
import net.noah.absent.client.macro.Farming;
import net.noah.absent.client.macro.MacroManager;
import net.noah.absent.client.macro.MacroRegistry;

import java.util.*;
import java.util.function.Supplier;

public class WidgetManager {

    public static final List<Widget> WIDGETS = new ArrayList<>();

    /**
     * The player's own farms, in creation order.  Starts EMPTY — nothing is built in.
     * (Kept under the old name because commands and tab-completion read it; each
     * entry is a farm name, which is also the key for that farm's widgets and config.)
     * The Choose Macro menu lists these under Farming.
     */
    public static final List<String> CROPS = new ArrayList<>();

    /** Longest farm name the Create button accepts. */
    private static final int MAX_NAME_LEN = 32;

    /**
     * Legacy list of macro-selector dropdowns. Macros are now chosen in the Choose Macro menu
     * (see {@link MacroRegistry}), so this stays empty; it is kept because other classes still read it.
     */
    public static final List<DropdownWidget> MACRO_SELECTORS = new ArrayList<>();

    /** Per-farm player-defined setup fields, keyed by farm name. */
    public static final Map<String, TextFieldWidget> CROP_YAW       = new LinkedHashMap<>();
    public static final Map<String, TextFieldWidget> CROP_PITCH     = new LinkedHashMap<>();
    public static final Map<String, TextFieldWidget> CROP_SPEED     = new LinkedHashMap<>();

    /** Per-farm Farm Type dropdowns ("Warping" / "Looping"), keyed by farm name. */
    public static final Map<String, DropdownWidget> CROP_FARM_TYPE        = new LinkedHashMap<>();

    /** Per-farm route editors, keyed by farm name. Each owns that farm's waypoints. */
    public static final Map<String, RouteWidget>    CROP_ROUTE            = new LinkedHashMap<>();

    /**
     * Maps every per-farm Setup widget back to the farm it belongs to.
     * Used by ConfigManager to route each widget's save to the correct
     * farm block without relying on the currently selected farm.
     */
    public static final Map<Widget, String> WIDGET_CROP = new IdentityHashMap<>();

    private static TextFieldWidget newFarmName;

    /**
     * GUI clicks are delivered while SettingsPanel is looping over {@link #WIDGETS},
     * so creating/deleting a farm (which edits that list) is deferred and run by
     * {@link #processPending()} at the start of the next frame.
     */
    private static final List<Runnable> PENDING = new ArrayList<>();

    private static <T extends Widget> T register(T widget) {
        WIDGETS.add(widget);
        return widget;
    }

    public static void runLater(Runnable r) { PENDING.add(r); }

    /** Runs deferred widget-list edits. Call once per frame, before anything iterates WIDGETS. */
    public static void processPending() {
        if (PENDING.isEmpty()) return;
        List<Runnable> batch = new ArrayList<>(PENDING);
        PENDING.clear();
        for (Runnable r : batch) r.run();
    }

    public static void init() {

        // The skills / macros listed in the Choose Macro menu.
        MacroRegistry.init();

        // ── GENERAL ───────────────────────────────────────────────────────────
        WIDGETS.add(new DropdownWidget("UI Theme", Category.General,
                Arrays.asList("Light Mode", "Dark Mode"), "Dark Mode"));

        // ── MINING ─ General ──────────────────────────────────────────────────
        // (Pick the macro in the Choose Macro menu.)

        WIDGETS.add(new ToggleWidget("Stop When Hurt", Category.Mining, true)
                .subCategory("General")
                .tooltip("Stops the macro the moment you take damage (e.g. a mob attacks)."));
        ToggleWidget stopStuck = register(new ToggleWidget("Stop When Stuck", Category.Mining, true)
                .subCategory("General")
                .tooltip("Stops if you barely move for the timeout below (cave ahead, wall, lane finished)."));
        WIDGETS.add(new SliderWidget("Stuck Timeout (s)", Category.Mining, 8f, 4f, 30f, 1f)
                .subCategory("General")
                .visibleWhen("miningStuck", stopStuck::isEnabled)
                .tooltip("You never stood still for more than a few seconds while digging, so 8 is safe."));
        WIDGETS.add(new SliderWidget("Max Y Change (blocks)", Category.Mining, 4f, 0f, 20f, 1f)
                .subCategory("General")
                .tooltip("Stops if your Y level drifts this far from where you started (a fall, or a slope). 0 turns it off."));
        WIDGETS.add(new SliderWidget("Lane Length (blocks)", Category.Mining, 0f, 0f, 500f, 10f)
                .subCategory("General")
                .tooltip("Stops after digging this far along the lane. 0 = keep going until something stops it."));
        ToggleWidget serpentine = register(new ToggleWidget("Serpentine Lanes", Category.Mining, true)
                .subCategory("General")
                .tooltip("At the end of a lane, digs sideways one lane spacing, turns round and digs back, until the area is finished."));
        WIDGETS.add(new SliderWidget("Lane Spacing (blocks)", Category.Mining, 6.8f, 3f, 12f, 0.1f)
                .subCategory("General")
                .visibleWhen("miningSerpentine", serpentine::isEnabled)
                .tooltip("Distance between lanes. Your recording: 6.2 to 7.8 (median 6.8) with a tunnel about 5.5 wide."));
        WIDGETS.add(new SliderWidget("Zone Size (blocks)", Category.Mining, 600f, 100f, 624f, 10f)
                .subCategory("General")
                .visibleWhen("miningSerpentine", serpentine::isEnabled)
                .tooltip("Size of the square you work in, counted from where you start (a set Lane Length shortens the lanes). Ignored by Whole Hollows."));
        WIDGETS.add(new ToggleWidget("Whole Hollows", Category.Mining, false)
                .subCategory("General")
                .visibleWhen("miningSerpentine", serpentine::isEnabled)
                .tooltip("Work across the whole Crystal Hollows (x and z 202 to 824) instead of one zone."));
        WIDGETS.add(new DropdownWidget("Step Side", Category.Mining, Arrays.asList("Right", "Left"), "Right")
                .subCategory("General")
                .visibleWhen("miningSerpentine", serpentine::isEnabled)
                .tooltip("Which side of your starting heading the next lanes are dug on."));
        ToggleWidget avoidHazards = register(new ToggleWidget("Avoid Hazards", Category.Mining, true)
                .subCategory("General")
                .tooltip("Watches the blocks ahead. At a drop, a gap, lava, fire, cactus or an unbreakable block it stops digging, looks where it is going and path-finds round it (walking, jumping, digging if needed), then goes back to the lane. Stops if there is no way."));
        WIDGETS.add(new SliderWidget("Max Detour (blocks)", Category.Mining, 3f, 1f, 6f, 1f)
                .subCategory("General")
                .visibleWhen("miningAvoid", avoidHazards::isEnabled)
                .tooltip("How far to the side the macro may go to get round trouble (the path-finder searches three times this far, at least 8 blocks)."));
        WIDGETS.add(new ToggleWidget("Jump Gaps", Category.Mining, true)
                .subCategory("General")
                .tooltip("Lets the pathfinder jump up one block and sprint-jump over gaps of one or two blocks when that is quicker than walking round."));
        WIDGETS.add(new ToggleWidget("Clear Obstacles", Category.Mining, true)
                .subCategory("General")
                .tooltip("If you stop making progress, looks at the block in front of you (foot or head level) and breaks it."));
        WIDGETS.add(new ToggleWidget("Snap To Cardinal", Category.Mining, true)
                .subCategory("General")
                .tooltip("Rounds your starting heading to the nearest north/south/east/west so the lane runs straight."));
        WIDGETS.add(new ToggleWidget("Alert Sound", Category.Mining, true)
                .subCategory("General")
                .tooltip("Plays a sound when the macro stops by itself."));

        // ── MINING ─ Tuning (defaults are measured from a recorded session) ───
        // The "v2" config keys keep values saved by older versions from overriding the new defaults.

        WIDGETS.add(new DropdownWidget("Method", Category.Mining, Arrays.asList("Forward", "Strafe"), "Forward")
                .subCategory("Tuning")
                .tooltip("Forward: W held most of the time with short A/D taps (how you dug for most of the recording). Strafe: A and D hand over to each other every loop. Applies on the next start."));
        WIDGETS.add(new SliderWidget("Sweep Yaw (deg)", Category.Mining, 22f, 5f, 45f, 0.5f)
                .subCategory("Tuning").configKey(() -> "Sweep Yaw (deg) v2")
                .tooltip("How far the view swings left and right while digging. Above 25 you also strafe with the view (D while it sweeps right, A while it sweeps left); at 25 or below there is no strafing. Forward method."));
        WIDGETS.add(new SliderWidget("Sweep Pitch (deg)", Category.Mining, 12f, 3f, 25f, 0.5f)
                .subCategory("Tuning").configKey(() -> "Sweep Pitch (deg) v2")
                .tooltip("How far the view swings up and down while digging."));
        WIDGETS.add(new SliderWidget("Sweep Period (ms)", Category.Mining, 550f, 500f, 1500f, 10f)
                .subCategory("Tuning").configKey(() -> "Sweep Period (ms) v2")
                .tooltip("Time for one full camera loop. Your keys follow it."));
        WIDGETS.add(new SliderWidget("Pitch Center (deg)", Category.Mining, -3f, -30f, 20f, 0.5f)
                .subCategory("Tuning").configKey(() -> "Pitch Center (deg) v2")
                .tooltip("The pitch the sweep is centred on (negative = slightly up)."));
        WIDGETS.add(new DoubleSliderWidget("Chest Reaction (ms)", Category.Mining, 400f, 950f, 100f, 2000f, 10f)
                .subCategory("Tuning").configKey(() -> "Chest Reaction (ms) v2")
                .tooltip("Delay between 'You uncovered a treasure chest!' and letting go of attack (and W/A/D). Lower = faster looting."));
        WIDGETS.add(new DoubleSliderWidget("First Click Delay (ms)", Category.Mining, 90f, 330f, 50f, 1000f, 10f)
                .subCategory("Tuning")
                .tooltip("Delay between letting go of attack and the first right-click on a chest."));
        WIDGETS.add(new ToggleWidget("Mouse Step Rotation", Category.Mining, true)
                .subCategory("Tuning")
                .tooltip("Turns the view in whole mouse steps for your sensitivity, like a real mouse does."));

        // ── FARMING ─ General ─────────────────────────────────────────────────

        ToggleWidget showFarmSettings = register(new ToggleWidget("Farm Setup", Category.Farming, true)
                .subCategory("General")
                .tooltip("Shows the pitch/yaw and speed you entered for the selected farm on the HUD."));

        WIDGETS.add(new ToggleWidget("Pitch/Yaw", Category.Farming, true)
                .subCategory("General")
                .visibleWhen("farmSettings", showFarmSettings::isEnabled));
        WIDGETS.add(new ToggleWidget("Speed", Category.Farming, true)
                .subCategory("General")
                .visibleWhen("farmSettings", showFarmSettings::isEnabled));

        ToggleWidget showFarmStats = register(new ToggleWidget("Farming Stats", Category.Farming, true)
                .subCategory("General")
                .tooltip("Shows the time the macro has been active."));

        WIDGETS.add(new ToggleWidget("Timer", Category.Farming, true)
                .subCategory("General")
                .visibleWhen("farmStats", showFarmStats::isEnabled));

        WIDGETS.add(new ToggleWidget("Start/End Waypoints", Category.Farming, true)
                .subCategory("General")
                .tooltip("Highlights every waypoint of your selected macro's route."));

        WIDGETS.add(new DoubleSliderWidget("Reaction Time (ms)", Category.Farming, 50f, 500f, 50f, 2000f, 50f)
                .subCategory("General")
                .tooltip("How long you take to react: at a waypoint your inputs keep going for this long before switching, and it's also the pause after a warp."));

        ToggleWidget automaticMousemat = register(new ToggleWidget("Automatic Mousemat", Category.Farming, false)
                .subCategory("General")
                .tooltip("After warping, if your yaw/pitch aren't already right, equips the Squeaky Mousemat from your hotbar and uses it to set them via the sign menu, then begins farming."));

        WIDGETS.add(new ButtonWidget("Set Garden Spawn", Category.Farming, 21,
                ButtonWidget.FillMode.DYNAMIC, ButtonWidget.Alignment.LEFT,
                Farming::beginSetSpawnSequence)
                .subCategory("General")
                .visibleWhen("automaticMousemat", automaticMousemat::isEnabled)
                .tooltip("Sets yaw/pitch using the mousemat, then sends /setspawn to set your garden spawn."));

        // ── FARMING ─ Setup ───────────────────────────────────────────────────
        // Farms are selected in the Choose Macro menu; the selected farm's settings appear below.

        newFarmName = new TextFieldWidget("New Farm Name", Category.Farming, "")
                .subCategory("Setup")
                .tooltip("Type a name for a new farm, then press Create Farm.");
        register(newFarmName);

        WIDGETS.add(new ButtonWidget("Create Farm", Category.Farming, 21,
                ButtonWidget.FillMode.DYNAMIC, ButtonWidget.Alignment.LEFT,
                () -> runLater(WidgetManager::createFarmFromField))
                .subCategory("Setup")
                .tooltip("Creates an empty farm with the name above. Then pick it in the Choose Macro menu (Farming) and set up its route here."));

        // ── FISHING ───────────────────────────────────────────────────────────
        // Per-farm widgets are added on demand by addFarm(); ConfigManager.load()
        // re-creates the player's saved farms right after this method runs.
    }

    // ── Farm creation / deletion ──────────────────────────────────────────────

    private static void chat(String message) {
        var player = Minecraft.getInstance().player;
        if (player != null) player.sendSystemMessage(Component.literal(message));
    }

    /** Returns why {@code name} can't be used, or null if it's fine. */
    private static String validateName(String name) {
        if (name.isEmpty())                  return "Type a farm name first.";
        if (name.length() > MAX_NAME_LEN)    return "Farm names can be at most " + MAX_NAME_LEN + " characters.";
        if (name.equalsIgnoreCase("None"))   return "\"None\" is reserved — pick another name.";
        for (String existing : CROPS)
            if (existing.equalsIgnoreCase(name)) return "You already have a farm called \"" + existing + "\".";
        return null;
    }

    private static void createFarmFromField() {
        String name = newFarmName.getValue().trim();
        String problem = validateName(name);
        if (problem != null) { chat("§c" + problem); return; }

        addFarm(name);
        newFarmName.resetToDefault();
        ConfigManager.save();
        chat("§aCreated farm \"" + name + "\". Select it in the Choose Macro menu (Farming) to set it up.");
    }

    /**
     * Builds one farm's widgets and registers it.  Does not save — used both by the
     * Create button (which saves afterwards) and by ConfigManager.load().
     *
     * @return false if a farm with that name already exists
     */
    public static boolean addFarm(String farmName) {
        if (CROPS.contains(farmName)) return false;
        CROPS.add(farmName);

        final String farm   = farmName;
        final String condId = "farm_" + farm;
        // A farm's settings show while that farm is the selected macro (chosen in the Choose Macro menu).
        final Supplier<Boolean> isSelected = () -> farm.equals(MacroManager.getSelectedMacro());

        TextFieldWidget yaw = new TextFieldWidget("Yaw", Category.Farming, "0")
                .subCategory("Setup")
                .tooltip("The yaw you farm at. Used by Automatic Mousemat and shown on the HUD.")
                .visibleWhen(condId, isSelected);
        WIDGETS.add(yaw);
        WIDGET_CROP.put(yaw, farm);
        CROP_YAW.put(farm, yaw);

        TextFieldWidget pitch = new TextFieldWidget("Pitch", Category.Farming, "0")
                .subCategory("Setup")
                .tooltip("The pitch you farm at (-90 to 90). Used by Automatic Mousemat and shown on the HUD.")
                .visibleWhen(condId, isSelected);
        WIDGETS.add(pitch);
        WIDGET_CROP.put(pitch, farm);
        CROP_PITCH.put(farm, pitch);

        TextFieldWidget speed = new TextFieldWidget("Speed", Category.Farming, "100")
                .subCategory("Setup")
                .tooltip("The speed (%) you farm at. Shown on the HUD only.")
                .visibleWhen(condId, isSelected);
        WIDGETS.add(speed);
        WIDGET_CROP.put(speed, farm);
        CROP_SPEED.put(farm, speed);

        DropdownWidget farmType = new DropdownWidget("Farm Type", Category.Farming,
                Arrays.asList("Warping", "Looping"), "Warping")
                .subCategory("Setup")
                .tooltip("Warping: the route ends at an End waypoint, then you warp back to the garden and repeat. Looping: no End waypoint; after the last waypoint the macro heads back to Start and keeps going.")
                .visibleWhen(condId, isSelected)
                .configKey(() -> "Farm Type");
        farmType.onChange(() -> Farming.refreshWaypoints(farm));
        WIDGETS.add(farmType);
        WIDGET_CROP.put(farmType, farm);
        CROP_FARM_TYPE.put(farm, farmType);

        ButtonWidget setStart = new ButtonWidget("Set Start Position", Category.Farming, 21,
                ButtonWidget.FillMode.DYNAMIC, ButtonWidget.Alignment.LEFT,
                () -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.player != null)
                        Farming.setStartPos(farm, mc.player.getX(), mc.player.getY(), mc.player.getZ());
                })
                .subCategory("Setup")
                .tooltip("Sets the Start waypoint to where you're standing. If one exists it is moved (its inputs are kept).")
                .visibleWhen(condId, isSelected);
        WIDGETS.add(setStart);
        WIDGET_CROP.put(setStart, farm);

        ButtonWidget addWaypoint = new ButtonWidget("Add Waypoint", Category.Farming, 21,
                ButtonWidget.FillMode.DYNAMIC, ButtonWidget.Alignment.LEFT,
                () -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.player != null)
                        Farming.addWaypoint(farm, mc.player.getX(), mc.player.getY(), mc.player.getZ());
                })
                .subCategory("Setup")
                .tooltip("Adds a waypoint where you're standing, after the last one. It starts with the previous waypoint's inputs.")
                .visibleWhen(condId, isSelected);
        WIDGETS.add(addWaypoint);
        WIDGET_CROP.put(addWaypoint, farm);

        ButtonWidget setEnd = new ButtonWidget(" Set End Position ", Category.Farming, 21,
                ButtonWidget.FillMode.DYNAMIC, ButtonWidget.Alignment.LEFT,
                () -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.player != null)
                        Farming.setEndPos(farm, mc.player.getX(), mc.player.getY(), mc.player.getZ());
                })
                .subCategory("Setup")
                .tooltip("Sets the End waypoint to where you're standing. Reaching it triggers the warp back to the garden.")
                .visibleWhen(condId, () -> isSelected.get() && "Warping".equals(farmType.getCurrent()));
        WIDGETS.add(setEnd);
        WIDGET_CROP.put(setEnd, farm);

        RouteWidget route = new RouteWidget("Route", Category.Farming, farm, farmType)
                .subCategory("Setup")
                .tooltip("Toggle the inputs held from a waypoint until the next one. Drag a waypoint by its handle to reorder; ✕ removes. Right-click a waypoint to move it to your position.")
                .visibleWhen(condId, isSelected);
        WIDGETS.add(route);
        WIDGET_CROP.put(route, farm);
        CROP_ROUTE.put(farm, route);

        ButtonWidget delete = new ButtonWidget("Delete Farm", Category.Farming, 21,
                ButtonWidget.FillMode.DYNAMIC, ButtonWidget.Alignment.LEFT,
                () -> runLater(() -> deleteFarm(farm)))
                .subCategory("Setup")
                .tooltip("Permanently deletes this farm and its route.")
                .visibleWhen(condId, isSelected);
        WIDGETS.add(delete);
        WIDGET_CROP.put(delete, farm);

        return true;
    }

    /** Removes a farm, its widgets, and its saved data. */
    public static void deleteFarm(String farm) {
        if (!CROPS.contains(farm)) return;

        // Deselect first so the macro stops and waypoint markers vanish.
        if (farm.equals(MacroManager.getSelectedMacro())) {
            MacroManager.deselect();
            Farming.refreshWaypoints(null);
        }

        WIDGET_CROP.entrySet().removeIf(e -> {
            if (!farm.equals(e.getValue())) return false;
            WIDGETS.remove(e.getKey());
            return true;
        });
        CROP_YAW.remove(farm);
        CROP_PITCH.remove(farm);
        CROP_SPEED.remove(farm);
        CROP_FARM_TYPE.remove(farm);
        CROP_ROUTE.remove(farm);

        CROPS.remove(farm);
        ConfigManager.removeFarm(farm);
        chat("§7Deleted farm \"" + farm + "\".");
    }
}