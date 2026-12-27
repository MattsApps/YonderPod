package de.danoeh.antennapod.ui.common;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

/**
 * 1.0.28: the ready-made colours. One quiet background with a bold highlight for each world, in the order Files,
 * Podcasts, Radio. The other colours come from CustomColours.derive, and match the themes in wildink.xml.
 */
public enum Scheme {
    INK("ink", 0xFF121212, new int[] {0xFFFFC233, 0xFFFF6B3D, 0xFF37C8C3},
            new int[] {R.style.Theme_WildInk_InkFiles_NoTitle,
                R.style.Theme_WildInk_InkPodcasts_NoTitle,
                R.style.Theme_WildInk_InkRadio_NoTitle},
            new int[] {R.style.Theme_WildInk_InkFiles_Translucent,
                R.style.Theme_WildInk_InkPodcasts_Translucent,
                R.style.Theme_WildInk_InkRadio_Translucent},
            R.string.scheme_ink),
    LINEN("linen", 0xFFFAF6EE, new int[] {0xFF1F7A6D, 0xFFD9421A, 0xFF2F56C6},
            new int[] {R.style.Theme_WildInk_LinenFiles_NoTitle,
                R.style.Theme_WildInk_LinenPodcasts_NoTitle,
                R.style.Theme_WildInk_LinenRadio_NoTitle},
            new int[] {R.style.Theme_WildInk_LinenFiles_Translucent,
                R.style.Theme_WildInk_LinenPodcasts_Translucent,
                R.style.Theme_WildInk_LinenRadio_Translucent},
            R.string.scheme_linen),
    WHITEWASH("whitewash", 0xFFF6F8F9, new int[] {0xFFC8502B, 0xFF0057C2, 0xFF00808A},
            new int[] {R.style.Theme_WildInk_WhitewashFiles_NoTitle,
                R.style.Theme_WildInk_WhitewashPodcasts_NoTitle,
                R.style.Theme_WildInk_WhitewashRadio_NoTitle},
            new int[] {R.style.Theme_WildInk_WhitewashFiles_Translucent,
                R.style.Theme_WildInk_WhitewashPodcasts_Translucent,
                R.style.Theme_WildInk_WhitewashRadio_Translucent},
            R.string.scheme_whitewash),
    NIGHT_SWIM("nightswim", 0xFF181818, new int[] {0xFFFFD84D, 0xFF4FD8CF, 0xFF6DB8FF},
            new int[] {R.style.Theme_WildInk_NightSwimFiles_NoTitle,
                R.style.Theme_WildInk_NightSwimPodcasts_NoTitle,
                R.style.Theme_WildInk_NightSwimRadio_NoTitle},
            new int[] {R.style.Theme_WildInk_NightSwimFiles_Translucent,
                R.style.Theme_WildInk_NightSwimPodcasts_Translucent,
                R.style.Theme_WildInk_NightSwimRadio_Translucent},
            R.string.scheme_nightswim),
    BLUSH("blush", 0xFFF8F0EE, new int[] {0xFFB3541E, 0xFFC2185B, 0xFF6A35C9},
            new int[] {R.style.Theme_WildInk_BlushFiles_NoTitle,
                R.style.Theme_WildInk_BlushPodcasts_NoTitle,
                R.style.Theme_WildInk_BlushRadio_NoTitle},
            new int[] {R.style.Theme_WildInk_BlushFiles_Translucent,
                R.style.Theme_WildInk_BlushPodcasts_Translucent,
                R.style.Theme_WildInk_BlushRadio_Translucent},
            R.string.scheme_blush),
    AFTERGLOW("afterglow", 0xFF232221, new int[] {0xFFFFB84D, 0xFFFF6B9F, 0xFFBBA2FF},
            new int[] {R.style.Theme_WildInk_AfterglowFiles_NoTitle,
                R.style.Theme_WildInk_AfterglowPodcasts_NoTitle,
                R.style.Theme_WildInk_AfterglowRadio_NoTitle},
            new int[] {R.style.Theme_WildInk_AfterglowFiles_Translucent,
                R.style.Theme_WildInk_AfterglowPodcasts_Translucent,
                R.style.Theme_WildInk_AfterglowRadio_Translucent},
            R.string.scheme_afterglow);

    public final String key;
    public final int background;
    /** Files, Podcasts, Radio. */
    public final int[] highlights;
    final int[] noTitleThemes;
    final int[] translucentThemes;
    @StringRes
    public final int name;

    Scheme(String key, int background, int[] highlights, int[] noTitleThemes, int[] translucentThemes, int name) {
        this.key = key;
        this.background = background;
        this.highlights = highlights;
        this.noTitleThemes = noTitleThemes;
        this.translucentThemes = translucentThemes;
        this.name = name;
    }

    @Nullable
    public static Scheme fromKey(@Nullable String key) {
        for (Scheme scheme : values()) {
            if (scheme.key.equals(key)) {
                return scheme;
            }
        }
        return null;
    }
}
