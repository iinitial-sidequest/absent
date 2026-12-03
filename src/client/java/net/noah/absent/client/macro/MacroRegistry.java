package net.noah.absent.client.macro;

import net.noah.absent.client.gui.widget.WidgetManager;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The skills shown in the "Choose Macro" menu.
 *
 * Every skill registered here gets its own button in that menu automatically, and clicking it lists that
 * skill's macros. To add a new skill (say Foraging), register it once in {@link #init()}:
 *
 * <pre>
 *   register(new Skill("Foraging", () -> List.of("Tree Cutter"), name -> MacroManager.selectMacro(name, new Foraging()),
 *            "No foraging macros yet."));
 * </pre>
 *
 * {@code macros} is read every frame, so it can be a live list (the Farming skill lists whatever farms exist).
 */
public final class MacroRegistry {

    private MacroRegistry() {}

    public static final class Skill {
        public final String name;
        private final Supplier<List<String>> macros;
        private final Consumer<String> onSelect;
        public final String emptyHint;

        public Skill(String name, Supplier<List<String>> macros, Consumer<String> onSelect, String emptyHint) {
            this.name = name;
            this.macros = macros;
            this.onSelect = onSelect;
            this.emptyHint = emptyHint;
        }

        /** The macros to list right now. */
        public List<String> macros() { return macros.get(); }

        /** Selects {@code macro} as the active macro (stopping whatever was selected before). */
        public void select(String macro) { onSelect.accept(macro); }
    }

    private static final List<Skill> SKILLS = new ArrayList<>();

    public static List<Skill> skills() { return SKILLS; }

    public static void register(Skill skill) { SKILLS.add(skill); }

    /** Registers the built-in skills. Called once from {@code WidgetManager.init()}. */
    public static void init() {
        SKILLS.clear();

        register(new Skill("Farming",
                () -> WidgetManager.CROPS,
                farm -> MacroManager.selectMacro(farm, new Farming()),
                "You have no farms yet. Create one in Settings > Farming > Setup."));

        register(new Skill("Mining",
                () -> List.of(Mining.MACRO_NAME),
                name -> {
                    Farming.refreshWaypoints(null);
                    MacroManager.selectMacro(name, new Mining());
                },
                "No mining macros yet."));

        register(new Skill("Fishing",
                () -> List.of(),
                name -> {},
                "No fishing macros yet."));
    }
}