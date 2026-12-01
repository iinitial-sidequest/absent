package net.noah.absent.client.recorder;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.noah.absent.client.macro.MacroManager;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;

/**
 * Records a human play session to disk so it can be analysed later.
 *
 * Output: {@code <gameDir>/absent_recordings/rec-<timestamp>[-label].jsonl.gz}
 * One JSON object per line, each with a kind tag {@code "k"} and a timestamp
 * {@code "t"} in milliseconds since the recording started (monotonic clock, so
 * rows from different sources interleave correctly).
 *
 *   meta  header: settings (sensitivity, fov, ...) and a short legend
 *   m     raw mouse movement, per frame:     dy = yaw degrees, dp = pitch degrees
 *   key   exact key / mouse-button edge:     n = name, d = 1 down / 0 up
 *   tick  20 Hz state: position, velocity, rotation, held keys, crosshair target
 *   b     a block near the crosshair changed (mined / respawned): p, from, to
 *   c     game message or action bar (o = 1 for action bar)
 *   w     tab-list widget lines (powders, area, pickaxe ability, ...), on change
 *   inv   hotbar snapshot at start (name, ids, lore, custom data)
 *   i     held item / selected slot changed
 *   s     state change: screen opened/closed, window focus, world change, macro on/off
 *   p     once a second: fps and ping
 *   mark  user marker added with /absent record mark
 *   end   last row
 *
 * Disk writing happens on a background thread so recording never stalls the
 * game (a stall would distort the very timings being recorded).
 *
 * All public hooks are cheap no-ops while not recording.
 */
public final class Recorder {

    private Recorder() {}

    // ── Tunables ──────────────────────────────────────────────────────────────

    private static final int FORMAT_VERSION  = 1;
    private static final int WATCH_MAX       = 8;    // recently targeted blocks watched for changes
    private static final int TAB_POLL_TICKS  = 10;
    private static final int PERF_POLL_TICKS = 20;
    private static final int MAX_LORE_LINES  = 80;
    private static final int MAX_TEXT_LEN    = 400;

    /** Tab-list lines are only logged if they contain one of these (keeps player names out). */
    private static final String[] TAB_KEYWORDS = {
            "powder", "gemstone", "mithril", "glacite", "area:", "pickaxe", "commission", "forge"
    };

    // ── State (touched only from the client thread, except where noted) ───────

    private static volatile boolean recording = false;

    private static LogWriter writer;
    private static File      rawFile;
    private static String    sessionName = "";
    private static long      startNanos;
    private static long      startWallMs;

    private static int  tickCount;
    private static long mouseRows, keyRows, tickRows, blockRows, msgRows;
    private static int  errorCount;

    private static final Map<String, Boolean> keyState = new HashMap<>();
    private static final Map<Block, String>   blockIds = new HashMap<>();

    /** Recently targeted block positions (access-ordered, capped) → last seen block id. */
    private static final LinkedHashMap<Long, String> watch =
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, String> eldest) {
                    return size() > WATCH_MAX;
                }
            };

    private static String       lastHeldSig;
    private static String       lastScreen;
    private static boolean      lastFocus;
    private static boolean      lastMacro;
    private static ClientLevel  lastLevel;
    private static String       lastTabSig = "";
    private static String       lastOverlay = "";

    static {
        // If the game closes mid-recording, still flush + compress what we have.
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (recording) stop("game closed");
            LogWriter w = writer;
            if (w != null) w.join(10_000);
        }, "absent-recorder-shutdown"));
    }

    // ── Public state accessors ────────────────────────────────────────────────

    public static boolean isRecording() { return recording; }

    public static long elapsedMs() {
        return recording ? (System.nanoTime() - startNanos) / 1_000_000L : 0L;
    }

    public static String status() {
        if (!recording) return "Not recording.";
        return "Recording '" + sessionName + "'  " + formatDuration(elapsedMs())
                + "  |  " + tickRows + " ticks, " + mouseRows + " mouse, "
                + keyRows + " key, " + blockRows + " block events, " + msgRows + " messages"
                + "  |  ~" + (writer == null ? 0 : writer.bytesWritten() / 1024) + " KB written";
    }

    // ── Start / stop ──────────────────────────────────────────────────────────

    /** Starts a recording. Returns a message for the player (success or the reason it failed). */
    public static synchronized String start(String label) {
        Minecraft mc = Minecraft.getInstance();
        if (recording)
            return "Already recording '" + sessionName + "'. Use /absent record stop first.";
        if (mc.player == null || mc.level == null)
            return "Join a world before recording.";

        File dir = new File(mc.gameDirectory, "absent_recordings");
        if (!dir.isDirectory() && !dir.mkdirs())
            return "Could not create folder " + dir.getPath();

        String stamp = java.time.LocalDateTime.now()
                .format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        String clean = sanitizeLabel(label);
        sessionName = "rec-" + stamp + (clean.isEmpty() ? "" : "-" + clean);
        rawFile = new File(dir, sessionName + ".jsonl");

        LogWriter w;
        try {
            w = new LogWriter(rawFile);
        } catch (IOException e) {
            return "Could not open " + rawFile.getPath() + " (" + e.getMessage() + ")";
        }

        // Reset per-session state.
        tickCount = 0;
        mouseRows = keyRows = tickRows = blockRows = msgRows = 0;
        errorCount = 0;
        keyState.clear();
        watch.clear();
        lastHeldSig = null;
        lastScreen  = screenName(mc);
        lastFocus   = mc.isWindowActive();
        lastMacro   = MacroManager.isRunning();
        lastLevel   = mc.level;
        lastTabSig  = "";
        lastOverlay = "";

        startNanos  = System.nanoTime();
        startWallMs = System.currentTimeMillis();
        writer      = w;
        w.start();
        recording = true;

        try {
            emit(buildMeta(mc, clean));
            snapshotInventory(mc);
            snapshotHeldKeys(mc);
        } catch (RuntimeException e) {
            errorRow("start", e);
        }

        return "Recording started: absent_recordings/" + sessionName + ".jsonl.gz  "
                + "(play normally; /absent record stop to finish)";
    }

    /** Stops the recording (if any). Saving/compressing continues in the background. */
    public static synchronized String stop(String reason) {
        if (!recording) return "Not recording.";
        recording = false;

        LogWriter w = writer;
        long elapsed = (System.nanoTime() - startNanos) / 1_000_000L;
        String summary = formatDuration(elapsed) + ", " + tickRows + " ticks, " + mouseRows
                + " mouse, " + keyRows + " key, " + blockRows + " block events";

        if (w != null) {
            w.offer(new Row("end").t(startNanos).str("reason", reason)
                    .num("ms", elapsed, 0).num("ticks", tickRows, 0).end());
            w.close();
        }
        return "Recording stopped (" + reason + "): " + summary
                + ". Saving to absent_recordings/" + sessionName + ".jsonl.gz ...";
    }

    /** Adds a user marker row, e.g. "new vein" or "doing the thing now". */
    public static String mark(String text) {
        if (!recording) return "Not recording.";
        emit(new Row("mark").t(startNanos).str("m", clip(text)).end());
        return "Marked: " + clip(text);
    }

    // ── Hooks: raw input (called from mixins) ─────────────────────────────────

    /**
     * Mouse movement as applied by {@code Entity#turn}. The first argument becomes
     * yaw, the second pitch; both are scaled by 0.15 inside the game.
     */
    public static void onMouseTurn(double mouseX, double mouseY) {
        if (!recording) return;
        try {
            double dyaw = mouseX * 0.15, dpitch = mouseY * 0.15;
            if (dyaw == 0.0 && dpitch == 0.0) return;
            mouseRows++;
            emit(new Row("m").t(startNanos).num("dy", dyaw, 4).num("dp", dpitch, 4).end());
        } catch (RuntimeException e) {
            errorRow("mouse", e);
        }
    }

    /** A key or mouse button changed state (called from KeyMapping#setDown). */
    public static void onKey(String mappingName, boolean down) {
        if (!recording) return;
        try {
            String name = mappingName.startsWith("key.") ? mappingName.substring(4) : mappingName;
            Boolean last = keyState.put(name, down);
            if (last == null ? !down : last == down) return;   // no actual change
            keyRows++;
            emit(new Row("key").t(startNanos).str("n", name).intv("d", down ? 1 : 0).end());
        } catch (RuntimeException e) {
            errorRow("key", e);
        }
    }

    /** A game/system message or action bar line arrived. */
    public static void onMessage(Component message, boolean overlay) {
        if (!recording) return;
        try {
            String s = message.getString();
            if (s.isBlank()) return;
            if (overlay) {                       // action bar repeats itself; log changes only
                if (s.equals(lastOverlay)) return;
                lastOverlay = s;
            }
            msgRows++;
            emit(new Row("c").t(startNanos).intv("o", overlay ? 1 : 0).str("m", clip(s)).end());
        } catch (RuntimeException e) {
            errorRow("message", e);
        }
    }

    // ── Hook: client tick (20 Hz) ─────────────────────────────────────────────

    public static void tick() {
        if (!recording) return;
        try {
            Minecraft mc = Minecraft.getInstance();

            tickCount++;
            trackScreenFocusLevel(mc);

            LocalPlayer p  = mc.player;
            ClientLevel lv = mc.level;
            if (p == null || lv == null) return;

            // ── tick row ──────────────────────────────────────────────────────
            Vec3 pos = p.position();
            Vec3 vel = p.getDeltaMovement();
            Options o = mc.options;
            int keys = bit(o.keyUp, 1) | bit(o.keyLeft, 2) | bit(o.keyDown, 4) | bit(o.keyRight, 8)
                     | bit(o.keyJump, 16) | bit(o.keyShift, 32) | bit(o.keySprint, 64)
                     | bit(o.keyAttack, 128) | bit(o.keyUse, 256);

            Row row = new Row("tick").t(startNanos)
                    .num("n", tickCount, 0)
                    .num("gt", lv.getGameTime(), 0)
                    .num("x", pos.x, 3).num("y", pos.y, 3).num("z", pos.z, 3)
                    .num("vx", vel.x, 4).num("vy", vel.y, 4).num("vz", vel.z, 4)
                    .num("yaw", p.getYRot(), 4).num("pitch", p.getXRot(), 4)
                    .intv("g", p.onGround() ? 1 : 0)
                    .intv("keys", keys)
                    .intv("slot", p.getInventory().getSelectedSlot());

            HitResult hr = mc.hitResult;
            String targetId = null;
            BlockPos targetPos = null;
            if (hr instanceof BlockHitResult bhr && hr.getType() == HitResult.Type.BLOCK) {
                targetPos = bhr.getBlockPos();
                targetId  = blockId(lv.getBlockState(targetPos).getBlock());
                Vec3 hit  = bhr.getLocation();
                row.open("tg")
                   .intArr("p", targetPos.getX(), targetPos.getY(), targetPos.getZ())
                   .str("id", targetId)
                   .numArr("h", 3, hit.x, hit.y, hit.z)
                   .num("d", p.getEyePosition().distanceTo(hit), 3)
                   .close();
            }
            tickRows++;
            emit(row.end());

            // ── blocks changing near the crosshair ────────────────────────────
            checkWatchedBlocks(lv, p);
            if (targetPos != null) watch.putIfAbsent(targetPos.asLong(), targetId);

            // ── held item ─────────────────────────────────────────────────────
            trackHeldItem(p);

            // ── slower polls ──────────────────────────────────────────────────
            if (tickCount % TAB_POLL_TICKS == 0)  pollTabList(mc);
            if (tickCount % PERF_POLL_TICKS == 0) pollPerf(mc, p);

        } catch (RuntimeException e) {
            errorRow("tick", e);
            if (errorCount >= 50) stop("too many errors");
        }
    }

    // ── Tick helpers ──────────────────────────────────────────────────────────

    private static void trackScreenFocusLevel(Minecraft mc) {
        String sc = screenName(mc);
        if (!Objects.equals(sc, lastScreen)) {
            lastScreen = sc;
            emit(new Row("s").t(startNanos).str("e", "screen").strOrNull("v", sc).end());
        }
        boolean macro = MacroManager.isRunning();
        if (macro != lastMacro) {
            lastMacro = macro;
            emit(new Row("s").t(startNanos).str("e", "macro").intv("v", macro ? 1 : 0)
                    .str("name", String.valueOf(MacroManager.getSelectedMacro())).end());
        }
        boolean focus = mc.isWindowActive();
        if (focus != lastFocus) {
            lastFocus = focus;
            emit(new Row("s").t(startNanos).str("e", "focus").intv("v", focus ? 1 : 0).end());
        }
        if (mc.level != lastLevel) {
            watch.clear();
            emit(new Row("s").t(startNanos).str("e", "level").intv("v", mc.level != null ? 1 : 0).end());
            lastLevel = mc.level;
        }
    }

    private static void checkWatchedBlocks(ClientLevel lv, LocalPlayer p) {
        if (watch.isEmpty()) return;
        List<Map.Entry<Long, String>> changed = null;
        for (Map.Entry<Long, String> e : watch.entrySet()) {
            BlockPos bp = BlockPos.of(e.getKey());
            String now = blockId(lv.getBlockState(bp).getBlock());
            if (!now.equals(e.getValue())) {
                if (changed == null) changed = new ArrayList<>(2);
                changed.add(Map.entry(e.getKey(), now));
            }
        }
        if (changed == null) return;
        for (Map.Entry<Long, String> c : changed) {
            BlockPos bp = BlockPos.of(c.getKey());
            String from = watch.get(c.getKey());   // note: also refreshes LRU order
            watch.put(c.getKey(), c.getValue());
            blockRows++;
            emit(new Row("b").t(startNanos)
                    .intArr("p", bp.getX(), bp.getY(), bp.getZ())
                    .str("from", from).str("to", c.getValue())
                    .num("d", p.getEyePosition().distanceTo(Vec3.atCenterOf(bp)), 2)
                    .end());
        }
    }

    private static void trackHeldItem(LocalPlayer p) {
        int slot = p.getInventory().getSelectedSlot();
        ItemStack st = p.getInventory().getSelectedItem();
        String sig = slot + "|" + itemId(st) + "|" + (st.isEmpty() ? "" : st.getHoverName().getString());
        if (sig.equals(lastHeldSig)) return;
        lastHeldSig = sig;
        emit(itemRow("i", slot, st));
    }

    private static void pollTabList(Minecraft mc) {
        ClientPacketListener conn = mc.getConnection();
        if (conn == null) return;
        List<String> hits = new ArrayList<>();
        for (PlayerInfo info : conn.getOnlinePlayers()) {
            Component c = info.getTabListDisplayName();
            if (c == null) continue;
            String s = c.getString().strip();
            if (s.isEmpty()) continue;
            String low = s.toLowerCase(Locale.ROOT);
            for (String kw : TAB_KEYWORDS) {
                if (low.contains(kw)) { hits.add(s); break; }
            }
        }
        Collections.sort(hits);      // entry order isn't stable; sorted makes change-detection reliable
        String sig = String.join("\n", hits);
        if (sig.equals(lastTabSig)) return;
        lastTabSig = sig;
        emit(new Row("w").t(startNanos).strArr("lines", hits).end());
    }

    private static void pollPerf(Minecraft mc, LocalPlayer p) {
        int ping = -1;
        ClientPacketListener conn = mc.getConnection();
        if (conn != null) {
            PlayerInfo me = conn.getPlayerInfo(p.getUUID());
            if (me != null) ping = me.getLatency();
        }
        emit(new Row("p").t(startNanos).intv("fps", mc.getFps()).intv("ping", ping).end());
    }

    // ── Snapshots taken once at the start ─────────────────────────────────────

    private static void snapshotInventory(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null) return;
        for (int i = 0; i < 9; i++) {
            ItemStack st = p.getInventory().getItem(i);
            if (!st.isEmpty()) emit(itemRow("inv", i, st));
        }
        // The held-item row also fires on the first tick; seed so we don't duplicate it.
        ItemStack held = p.getInventory().getSelectedItem();
        lastHeldSig = p.getInventory().getSelectedSlot() + "|" + itemId(held) + "|"
                + (held.isEmpty() ? "" : held.getHoverName().getString());
    }

    /** Keys already held when recording begins (e.g. attack held down). */
    private static void snapshotHeldKeys(Minecraft mc) {
        Options o = mc.options;
        net.minecraft.client.KeyMapping[] ks = {
                o.keyUp, o.keyLeft, o.keyDown, o.keyRight, o.keyJump,
                o.keyShift, o.keySprint, o.keyAttack, o.keyUse
        };
        for (net.minecraft.client.KeyMapping k : ks) {
            if (k != null && k.isDown()) onKey(k.getName(), true);
        }
    }

    private static String buildMeta(Minecraft mc, String label) {
        Options o = mc.options;
        return new Row("meta").t(startNanos)
                .intv("v", FORMAT_VERSION)
                .str("label", label)
                .intv("macroRunning", MacroManager.isRunning() ? 1 : 0)
                .str("macro", String.valueOf(MacroManager.getSelectedMacro()))
                .str("started", OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                .num("tickMs", 50, 0)
                .num("sens", o.sensitivity().get(), 4)
                .intv("invX", o.invertMouseX().get() ? 1 : 0)
                .intv("invY", o.invertMouseY().get() ? 1 : 0)
                .intv("rawMouse", o.rawMouseInput().get() ? 1 : 0)
                .intv("smooth", o.smoothCamera ? 1 : 0)
                .intv("fov", o.fov().get())
                .intv("fpsLimit", o.framerateLimit().get())
                .intv("guiScale", o.guiScale().get())
                .intArr("win", mc.getWindow().getWidth(), mc.getWindow().getHeight())
                .str("legend",
                        "t=ms since start. m: dy=yaw deg, dp=pitch deg applied per frame. "
                      + "key: n=name d=1 down/0 up (exact edges). "
                      + "tick: n=tick#, gt=world time, x/y/z, v*=velocity, yaw/pitch, g=onGround, "
                      + "keys=bitmask(W1 A2 S4 D8 jump16 sneak32 sprint64 attack128 use256), "
                      + "slot=hotbar, tg={p,id,h=hit point,d=dist}. "
                      + "b: block at p changed from->to, d=dist. c: message, o=1 action bar. "
                      + "w: tab-list widget lines. inv/i: item name/id/sb/lore/cd. "
                      + "s: e=screen|focus|level. p: fps,ping. mark: user note.")
                .end();
    }

    // ── Item description ──────────────────────────────────────────────────────

    private static String itemRow(String kind, int slot, ItemStack st) {
        Row r = new Row(kind).t(startNanos).intv("s", slot).str("id", itemId(st));
        if (st.isEmpty()) return r.end();
        r.str("n", st.getHoverName().getString());

        CustomData cd = st.get(DataComponents.CUSTOM_DATA);
        if (cd != null) {
            var tag = cd.copyTag();
            tag.getString("id").ifPresent(id -> r.str("sb", id));
            r.str("cd", clip(tag.toString(), 4000));
        }
        var lore = st.get(DataComponents.LORE);
        if (lore != null) {
            List<String> lines = new ArrayList<>();
            for (Component c : lore.lines()) {
                if (lines.size() >= MAX_LORE_LINES) break;
                lines.add(clip(c.getString()));
            }
            r.strArr("lore", lines);
        }
        return r.end();
    }

    private static String itemId(ItemStack st) {
        return st.isEmpty() ? "minecraft:air" : BuiltInRegistries.ITEM.getKey(st.getItem()).toString();
    }

    private static String blockId(Block b) {
        return blockIds.computeIfAbsent(b, k -> BuiltInRegistries.BLOCK.getKey(k).toString());
    }

    // ── Misc helpers ──────────────────────────────────────────────────────────

    private static int bit(net.minecraft.client.KeyMapping k, int mask) {
        return (k != null && k.isDown()) ? mask : 0;
    }

    private static String screenName(Minecraft mc) {
        var s = mc.gui.screen();
        return s == null ? null : s.getClass().getSimpleName();
    }

    private static String sanitizeLabel(String label) {
        if (label == null) return "";
        String s = label.replaceAll("[^A-Za-z0-9_-]", "_");
        return s.length() > 40 ? s.substring(0, 40) : s;
    }

    private static String clip(String s) { return clip(s, MAX_TEXT_LEN); }

    private static String clip(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    private static String formatDuration(long ms) {
        long s = ms / 1000;
        return String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
    }

    private static void emit(String line) {
        LogWriter w = writer;
        if (w != null) w.offer(line);
    }

    private static void errorRow(String where, RuntimeException e) {
        errorCount++;
        if (errorCount <= 5) {
            emit(new Row("err").t(startNanos).str("where", where)
                    .str("e", String.valueOf(e)).end());
        }
    }

    // ═════════════════════════════════════════════════════════════════════════
    //  JSON row builder
    // ═════════════════════════════════════════════════════════════════════════

    private static final double[] POW10 = {1, 10, 100, 1000, 10000, 100000};

    private static final class Row {
        private final StringBuilder sb = new StringBuilder(192);
        private boolean first = false;   // after the kind tag there is always a comma

        Row(String kind) {
            sb.append("{\"k\":\"").append(kind).append('"');
        }

        Row t(long startNanos) {
            return num("t", (System.nanoTime() - startNanos) / 1_000_000.0, 3);
        }

        private Row key(String k) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(k).append("\":");
            return this;
        }

        Row num(String k, double v, int decimals) {
            key(k);
            if (Double.isNaN(v) || Double.isInfinite(v)) { sb.append('0'); return this; }
            if (decimals == 0) { sb.append(Math.round(v)); return this; }
            double p = POW10[decimals];
            sb.append(Math.round(v * p) / p);
            return this;
        }

        Row intv(String k, int v) {
            key(k).sb.append(v);
            return this;
        }

        Row str(String k, String v) {
            key(k);
            esc(sb, v == null ? "" : v);
            return this;
        }

        Row strOrNull(String k, String v) {
            key(k);
            if (v == null) sb.append("null"); else esc(sb, v);
            return this;
        }

        Row intArr(String k, int... vs) {
            key(k).sb.append('[');
            for (int i = 0; i < vs.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(vs[i]);
            }
            sb.append(']');
            return this;
        }

        Row numArr(String k, int decimals, double... vs) {
            key(k).sb.append('[');
            double p = POW10[decimals];
            for (int i = 0; i < vs.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(Math.round(vs[i] * p) / p);
            }
            sb.append(']');
            return this;
        }

        Row strArr(String k, List<String> vs) {
            key(k).sb.append('[');
            for (int i = 0; i < vs.size(); i++) {
                if (i > 0) sb.append(',');
                esc(sb, vs.get(i));
            }
            sb.append(']');
            return this;
        }

        Row open(String k) {
            key(k).sb.append('{');
            first = true;
            return this;
        }

        Row close() {
            sb.append('}');
            first = false;
            return this;
        }

        String end() {
            return sb.append('}').toString();
        }

        private static void esc(StringBuilder sb, String s) {
            sb.append('"');
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '"'  -> sb.append("\\\"");
                    case '\\' -> sb.append("\\\\");
                    case '\n' -> sb.append("\\n");
                    case '\r' -> sb.append("\\r");
                    case '\t' -> sb.append("\\t");
                    default -> {
                        if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                        else sb.append(c);
                    }
                }
            }
            sb.append('"');
        }
    }

    // ═════════════════════════════════════════════════════════════════════════
    //  Background writer: queue -> .jsonl, then compress to .jsonl.gz
    // ═════════════════════════════════════════════════════════════════════════

    private static final class LogWriter implements Runnable {

        private static final String POISON = new String("<end>");   // compared by identity

        private final BlockingQueue<String> queue = new LinkedBlockingQueue<>();
        private final File raw;
        private final BufferedWriter out;
        private final Thread thread;
        private volatile long bytes;

        LogWriter(File raw) throws IOException {
            this.raw = raw;
            this.out = new BufferedWriter(
                    new OutputStreamWriter(new FileOutputStream(raw), StandardCharsets.UTF_8), 1 << 16);
            this.thread = new Thread(this, "absent-recorder-writer");
            this.thread.setDaemon(true);
        }

        void start()               { thread.start(); }
        void offer(String line)    { queue.offer(line); }
        void close()               { queue.offer(POISON); }
        long bytesWritten()        { return bytes; }

        void join(long ms) {
            try { thread.join(ms); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        }

        @Override
        public void run() {
            String problem = null;
            try {
                long lastFlush = System.nanoTime();
                while (true) {
                    String line = queue.poll(500, TimeUnit.MILLISECONDS);
                    if (line == POISON) break;
                    if (line != null) {
                        out.write(line);
                        out.write('\n');
                        bytes += line.length() + 1;
                    }
                    if (System.nanoTime() - lastFlush > 1_000_000_000L) {
                        out.flush();
                        lastFlush = System.nanoTime();
                    }
                }
            } catch (IOException | InterruptedException e) {
                problem = String.valueOf(e);
            } finally {
                try { out.close(); } catch (IOException e) { if (problem == null) problem = String.valueOf(e); }
            }

            File gz = new File(raw.getPath() + ".gz");
            if (problem == null) {
                try (InputStream in = new BufferedInputStream(new FileInputStream(raw), 1 << 16);
                     OutputStream gzOut = new GZIPOutputStream(
                             new BufferedOutputStream(new FileOutputStream(gz), 1 << 16), 1 << 16)) {
                    in.transferTo(gzOut);
                } catch (IOException e) {
                    problem = "compression failed: " + e;
                }
            }

            final String message;
            if (problem == null) {
                raw.delete();
                message = String.format(Locale.ROOT, "Recording saved: absent_recordings/%s (%.1f MB).",
                        gz.getName(), gz.length() / 1_048_576.0);
            } else {
                // Keep the uncompressed file; it is still complete up to the problem.
                message = "Recording finished with a problem (" + problem + "). Raw file kept: absent_recordings/" + raw.getName();
            }
            tellPlayer(message);
        }

        private static void tellPlayer(String message) {
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                if (mc.player != null) mc.player.sendSystemMessage(Component.literal(message));
            });
        }
    }
}
