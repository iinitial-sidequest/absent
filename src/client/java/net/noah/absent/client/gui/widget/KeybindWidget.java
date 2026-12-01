package net.noah.absent.client.gui.widget;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.noah.absent.client.category.Category;
import net.noah.absent.client.gui.Colors;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

import static net.noah.absent.client.gui.GuiUtil.playClickSound;

public class KeybindWidget extends Widget {

    private List<Integer>             keys;
    private final List<Integer>       defaultKeys;
    private final List<Integer>       tempKeys  = new ArrayList<>();
    private boolean                   listening = false;

    public KeybindWidget(String name, Category category, int... defaultKeys) {
        super(name, category);
        this.keys        = new ArrayList<>();
        this.defaultKeys = new ArrayList<>();
        for (int k : defaultKeys) {
            this.keys.add(k);
            this.defaultKeys.add(k);
        }
    }

    public List<Integer> getKeys() { return new ArrayList<>(keys); }

    // ── Key name helpers ──────────────────────────────────────────────────────

    private String keyName(int keyCode) {
        return switch (keyCode) {
            case GLFW.GLFW_KEY_SPACE         -> "SPACE";
            case GLFW.GLFW_KEY_ENTER         -> "ENTER";
            case GLFW.GLFW_KEY_TAB           -> "TAB";
            case GLFW.GLFW_KEY_BACKSPACE     -> "BKSP";
            case GLFW.GLFW_KEY_DELETE        -> "DEL";
            case GLFW.GLFW_KEY_RIGHT         -> "RIGHT";
            case GLFW.GLFW_KEY_LEFT          -> "LEFT";
            case GLFW.GLFW_KEY_DOWN          -> "DOWN";
            case GLFW.GLFW_KEY_UP            -> "UP";
            case GLFW.GLFW_KEY_CAPS_LOCK     -> "CAPS";
            case GLFW.GLFW_KEY_F1            -> "F1";
            case GLFW.GLFW_KEY_F2            -> "F2";
            case GLFW.GLFW_KEY_F3            -> "F3";
            case GLFW.GLFW_KEY_F4            -> "F4";
            case GLFW.GLFW_KEY_F5            -> "F5";
            case GLFW.GLFW_KEY_F6            -> "F6";
            case GLFW.GLFW_KEY_F7            -> "F7";
            case GLFW.GLFW_KEY_F8            -> "F8";
            case GLFW.GLFW_KEY_F9            -> "F9";
            case GLFW.GLFW_KEY_F10           -> "F10";
            case GLFW.GLFW_KEY_F11           -> "F11";
            case GLFW.GLFW_KEY_F12           -> "F12";
            case GLFW.GLFW_KEY_LEFT_SHIFT    -> "L-SHIFT";
            case GLFW.GLFW_KEY_LEFT_CONTROL  -> "L-CTRL";
            case GLFW.GLFW_KEY_LEFT_ALT      -> "L-ALT";
            case GLFW.GLFW_KEY_RIGHT_SHIFT   -> "R-SHIFT";
            case GLFW.GLFW_KEY_RIGHT_CONTROL -> "R-CTRL";
            case GLFW.GLFW_KEY_RIGHT_ALT     -> "R-ALT";
            default -> {
                String n = GLFW.glfwGetKeyName(keyCode, 0);
                yield n != null ? n.toUpperCase() : "?" + keyCode;
            }
        };
    }

    private String displayText(List<Integer> keyList) {
        if (keyList.isEmpty()) return "None";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < keyList.size(); i++) {
            sb.append(keyName(keyList.get(i)));
            if (i < keyList.size() - 1) sb.append(" + ");
        }
        return sb.toString();
    }

    private boolean isModifier(int key) {
        return key == GLFW.GLFW_KEY_LEFT_SHIFT   || key == GLFW.GLFW_KEY_LEFT_CONTROL
                || key == GLFW.GLFW_KEY_LEFT_ALT  || key == GLFW.GLFW_KEY_RIGHT_SHIFT
                || key == GLFW.GLFW_KEY_RIGHT_CONTROL || key == GLFW.GLFW_KEY_RIGHT_ALT;
    }

    private int badgeW(String text) {
        return Math.min(controlW(), Math.max(40, Minecraft.getInstance().font.width(text) + 16));
    }

    private boolean isKeybindHovered(double mouseX, double mouseY) {
        String label = listening ? (tempKeys.isEmpty() ? "..." : displayText(tempKeys)) : displayText(keys);
        int bw = badgeW(label);
        int bx = x + width - bw - 2;
        int by = y + 2;
        int bh = height - 4;
        return mouseX >= bx && mouseX < bx + bw && mouseY >= by && mouseY < by + bh;
    }

    // ── Rendering ────────────────────────────────────────────────────────────

    @Override
    public void render(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        renderRowBg(g, isHovered(mouseX, mouseY), height);
        renderLabel(g);

        String label = listening ? (tempKeys.isEmpty() ? "..." : displayText(tempKeys)) : displayText(keys);
        int bw = badgeW(label);
        int bx = x + width - bw - 2;
        int by = y + 2;
        int bh = height - 4;

        boolean boxHovered = !listening && mouseX >= bx && mouseX < bx + bw && mouseY >= by && mouseY < by + bh;
        int boxColor = listening ? Colors.INPUT_EDITING : boxHovered ? Colors.INPUT_FOCUSED : Colors.INPUT_BG;
        fillRounded(g, bx, by, bw, bh, boxColor, 3);

        var font = Minecraft.getInstance().font;
        int tx = bx + (bw - font.width(label)) / 2;
        int ty = by + bh / 2 - font.lineHeight / 2;
        g.text(font, label, tx, ty, listening ? Colors.TEXT_ACTIVE : Colors.TEXT_PRIMARY, false);
    }

    // ── Input ────────────────────────────────────────────────────────────────

    @Override
    public void mouseClicked(MouseButtonEvent event, boolean bl) {
        if (event.button() == 0 && isKeybindHovered(event.x(), event.y())) {
            listening = !listening;
            tempKeys.clear();
            playClickSound();
        } else if (listening) {
            listening = false;
            tempKeys.clear();
        }
    }

    @Override
    public void keyPressed(KeyEvent event) {
        if (!listening) return;
        int key = event.key();

        if (key == GLFW.GLFW_KEY_ESCAPE) {
            listening = false; tempKeys.clear(); return;
        }
        if (key == GLFW.GLFW_KEY_BACKSPACE || key == GLFW.GLFW_KEY_DELETE) {
            keys.clear(); listening = false; tempKeys.clear(); return;
        }
        if (isModifier(key)) {
            if (!tempKeys.contains(key)) tempKeys.add(key);
            return;
        }

        // Commit: build key list from modifier bits, then the primary key
        List<Integer> newKeys = new ArrayList<>();
        int mods = event.modifiers();
        if ((mods & 2) != 0) newKeys.add(GLFW.GLFW_KEY_LEFT_CONTROL);
        if ((mods & 1) != 0) newKeys.add(GLFW.GLFW_KEY_LEFT_SHIFT);
        if ((mods & 4) != 0) newKeys.add(GLFW.GLFW_KEY_LEFT_ALT);
        newKeys.add(key);
        keys      = newKeys;
        listening = false;
        tempKeys.clear();
    }

    // ── Config ───────────────────────────────────────────────────────────────

    @Override
    public void saveToConfig(JsonObject json) {
        JsonArray arr = new JsonArray();
        for (int k : keys) arr.add(k);
        json.add(configKey(), arr);
    }

    @Override
    public void loadFromConfig(JsonObject json) {
        if (json.has(configKey())) {
            keys.clear();
            json.get(configKey()).getAsJsonArray().forEach(e -> keys.add(e.getAsInt()));
        }
    }

    @Override
    public void resetToDefault() {
        keys.clear();
        keys.addAll(defaultKeys);
        listening = false;
        tempKeys.clear();
    }
}