package net.noah.absent.client.gui;

/**
 * Central color palette for the Absent GUI.
 * Mirrors the shard-tracker website theme (navy surfaces, violet accent).
 */
public final class Colors {
    private Colors() {}

    // ─── Website palette: backgrounds, darkest to lightest ────────────────────
    /** Darkest: input boxes, sidebars, tooltips. */
    public static final int DATA                = 0xFF0F1424;
    /** Page background. */
    public static final int PAGE                = 0xFF101324;
    /** Between data and surface: nested areas (route rows, HUD). */
    public static final int INSET               = 0xFF161B31;
    /** Container that holds the info panels (the GUI window). */
    public static final int PANEL               = 0xFF151A30;
    /** Info panels, buttons, rows. */
    public static final int SURFACE             = 0xFF1C223D;

    // ─── Lines ────────────────────────────────────────────────────────────────
    public static final int BORDER              = 0xFF2D3748;
    public static final int BORDER_SOFT         = 0xFF1E2535;
    /** Faint card outline (website: white at 6%). */
    public static final int CARD_BORDER         = 0xFF272E4B;
    /** Hovered control outline. */
    public static final int BORDER_HOVER        = 0xFF4C3A8A;

    // ─── Accent (violet) ──────────────────────────────────────────────────────
    public static final int ACCENT              = 0xFF7C3AED;
    public static final int ACCENT_HOVER        = 0xFF6D28D9;
    public static final int ACCENT_SOFT         = 0xFFA78BFA;
    public static final int ACCENT_TEXT         = 0xFFC4B5FD;
    /** Selected-item background (website "tab on"). */
    public static final int ACCENT_ACTIVE_BG    = 0xFF2E1065;
    public static final int ACCENT_ACTIVE_BG_HOVER = 0xFF3B1A7A;
    public static final int ACCENT_ACTIVE_TEXT  = 0xFFE9D5FF;

    public static final int SUCCESS             = 0xFF4ADE80;
    public static final int DANGER              = 0xFFE05555;

    // ─── Screen & Panel Backgrounds ───────────────────────────────────────────
    /** Main GUI window fill. */
    public static final int SCREEN_BG           = PANEL;
    /** Category / settings panel background. */
    public static final int PANEL_BG            = INSET;
    /** Tooltip popup background. */
    public static final int TOOLTIP_BG          = DATA;

    // ─── Widget Row Backgrounds ───────────────────────────────────────────────
    public static final int ELEMENT_BG          = SURFACE;
    public static final int ELEMENT_BG_HOVER    = 0xFF252C4D;
    /** Selected row background (e.g. active category). */
    public static final int ELEMENT_SELECTED    = ACCENT_ACTIVE_BG;

    // ─── Category Panel ───────────────────────────────────────────────────────
    public static final int SUB_ACCENT          = ACCENT_SOFT;
    public static final int CONNECTOR           = 0x304B5A78;

    // ─── Input / Control Backgrounds ──────────────────────────────────────────
    public static final int INPUT_BG            = DATA;
    public static final int INPUT_BG_HOVER      = 0xFF171C36;
    /** Hovered input badge or selected dropdown option. */
    public static final int INPUT_FOCUSED       = ACCENT_ACTIVE_BG;
    /** Active editing or listening-for-key control background. */
    public static final int INPUT_EDITING       = 0xFF251A4A;

    // ─── Slider ───────────────────────────────────────────────────────────────
    public static final int SLIDER_TRACK        = BORDER;
    public static final int SLIDER_FILL         = ACCENT;

    // ─── Toggle ───────────────────────────────────────────────────────────────
    public static final int TOGGLE_ON           = ACCENT;
    public static final int TOGGLE_ON_HOVER     = 0xFF8B5CF6;
    public static final int TOGGLE_OFF          = BORDER;
    public static final int TOGGLE_OFF_HOVER    = 0xFF3B4658;

    // ─── Controls ─────────────────────────────────────────────────────────────
    public static final int KNOB                = 0xFFE2E8F0;

    // ─── Text ─────────────────────────────────────────────────────────────────
    public static final int TEXT_PRIMARY        = 0xFFE2E8F0;
    public static final int TEXT_SECONDARY      = 0xFF94A3B8;
    public static final int TEXT_ACTIVE         = ACCENT_TEXT;
    public static final int TEXT_SUBCATEGORY    = 0xFF64748B;
}