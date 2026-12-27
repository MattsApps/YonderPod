package de.danoeh.antennapod.ui.common;

import android.content.Context;

import androidx.annotation.Nullable;

import de.danoeh.antennapod.storage.preferences.UserPreferences;

/**
 * 1.0.28: everyone keeps the colours they have. Run once when Zennor is updated from an earlier version, and again
 * after an older backup is restored (PreferenceUpgrader): each old ready-made palette in use becomes a custom
 * palette under its old name. Someone who never chose one was using the old defaults, so those are kept too. A
 * palette chosen for a world but not showing (One palette everywhere, or a hidden world) is kept as well. Below
 * Android 11 there are no custom palettes, so the old one stays as it is.
 */
public final class KeptPalettes {
    private static final String[] OLD_DEFAULTS = {"plum", "charcoal", "night"};
    private static final String OLD_EVERYWHERE = "charcoal";

    private KeptPalettes() {
    }

    public static void keep(Context context) {
        CustomPalettes.all(); // brings the very first custom palette into the list, if there is one
        boolean everywhere = UserPreferences.isPaletteEverywhere();
        String one = kept(context, UserPreferences.getChosenPalette(), OLD_EVERYWHERE, everywhere);
        if (one != null) {
            UserPreferences.setPalette(one);
        }
        for (int world = Palette.BOOKS; world <= Palette.RADIO; world++) {
            String day = kept(context, UserPreferences.getChosenWorldPalette(world), OLD_DEFAULTS[world],
                    !everywhere && UserPreferences.isWorldShown(world));
            if (day != null) {
                UserPreferences.setWorldPalette(world, day);
            }
            String night = UserPreferences.getWorldNightPalette(world);
            if (!night.isEmpty()) {
                UserPreferences.setWorldNightPalette(world, kept(context, night, OLD_DEFAULTS[world], true));
            }
        }
    }

    /** What to store so the colours stay the same, or null for one never chosen and not showing (it goes to Ink). */
    @Nullable
    private static String kept(Context context, @Nullable String chosen, String oldDefault, boolean showing) {
        String key = chosen;
        if (key == null) {
            if (!showing) {
                return null;
            }
            key = oldDefault;
        }
        if (CustomPalettes.isCustom(key)) {
            if (Palette.customSupported() && CustomPalettes.get(key) != null) {
                return key;
            }
            key = oldDefault;
        }
        if (Scheme.fromKey(key) != null) {
            return key;
        }
        WildInkPalette old = WildInkPalette.fromKey(key);
        if (old == null) {
            old = WildInkPalette.CHARCOAL;
        }
        return Palette.customSupported() ? CustomPalettes.keep(old, context.getString(old.name)) : old.key;
    }
}
