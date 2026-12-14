package org.touchhle.android;

/** One guest canvas per launch. Keep the manual choice when switching presets. */
final class ResolutionPolicy {
    static final int SMART = 0, ORIGINAL = 1, CUSTOM = 2;
    final int mode, scale;
    final boolean fullFrame, stretch;

    static int migrate(int stored, boolean hadScale, boolean recommended, int scale,
                       boolean full, boolean stretch) {
        if (stored >= SMART && stored <= CUSTOM) return stored;
        if (!stretch && !full && scale == 1) return ORIGINAL;
        if (stretch || !full || (hadScale && !recommended)) return CUSTOM;
        return SMART;
    }

    ResolutionPolicy(int mode, int recommended, int scale, boolean fullFrame, boolean stretch) {
        this.mode = mode == CUSTOM || mode == ORIGINAL ? mode : SMART;
        int requested = this.mode == CUSTOM ? scale : this.mode == ORIGINAL ? 1 : recommended;
        this.scale = Math.max(1, Math.min(8, requested));
        this.stretch = this.mode == CUSTOM && stretch;
        this.fullFrame = this.mode == SMART || (this.mode == CUSTOM && fullFrame && !stretch);
    }
}
