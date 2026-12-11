package de.danoeh.antennapod.ui.common;

import android.content.Context;
import android.os.Bundle;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import androidx.annotation.StyleRes;
import androidx.fragment.app.Fragment;

public abstract class ThemeSwitcher {
    @StyleRes
    public static int getNoTitleTheme(Context context) {
        Palette.applyCustomColours(context);
        return Palette.app(context).noTitleTheme;
    }

    @StyleRes
    public static int getTranslucentTheme(Context context) {
        Palette.applyCustomColours(context);
        return Palette.app(context).translucentTheme;
    }

    @StyleRes
    public static int getWorldTheme(Context context, int world) {
        return Palette.forWorld(context, world).noTitleTheme;
    }

    /**
     * 1.0.21: the world whose sheet a page was opened on: in a page's arguments (set by MainActivity) or a
     * screen's intent (Tune's Advanced). Every part of a world uses that world's colours.
     */
    public static final String KEY_SHEET_WORLD = "sheetWorld";

    /** 1.0.21: the world the page (or the page it's inside) was opened in, or -1 if none was noted. */
    public static int sheetWorld(Fragment fragment) {
        for (Fragment f = fragment; f != null; f = f.getParentFragment()) {
            Bundle args = f.getArguments();
            if (args != null && args.containsKey(KEY_SHEET_WORLD)) {
                int world = args.getInt(KEY_SHEET_WORLD);
                return isWorld(world) ? world : -1;
            }
        }
        return -1;
    }

    public static boolean isWorld(int world) {
        return world >= Palette.BOOKS && world <= Palette.RADIO;
    }

    /** 1.0.21: the page's inflater in the colours of the world it was opened in (unchanged if none). */
    public static LayoutInflater sheetInflater(Fragment fragment, LayoutInflater inflater) {
        int world = sheetWorld(fragment);
        if (world < 0) {
            return inflater;
        }
        Context context = fragment.requireContext();
        return inflater.cloneInContext(new ContextThemeWrapper(context, getWorldTheme(context, world)));
    }

    /**
     * 1.0.21: the context for a dialog or bottom sheet a page opens (or the player: the world of what's playing),
     * in that world's colours, window and all; the plain context where no world was noted.
     */
    public static Context sheetContext(Fragment fragment) {
        int world = sheetWorld(fragment);
        Context context = fragment.requireContext();
        return world < 0 ? context : new ContextThemeWrapper(context, getWorldTheme(context, world));
    }

    /** 1.0.21: a bottom sheet in the colours of the world it's opened in (see sheetContext). */
    public static com.google.android.material.bottomsheet.BottomSheetDialog bottomSheet(Fragment fragment,
                                                                                       int theme) {
        return new com.google.android.material.bottomsheet.BottomSheetDialog(sheetContext(fragment), theme);
    }

    /** 1.0.21: a screen's theme for a world (its own activity, such as Advanced), or the app's if world is -1. */
    @StyleRes
    public static int getSheetTheme(Context context, int world) {
        if (!isWorld(world)) {
            return getNoTitleTheme(context);
        }
        Palette.applyCustomColours(context);
        return getWorldTheme(context, world);
    }
}
