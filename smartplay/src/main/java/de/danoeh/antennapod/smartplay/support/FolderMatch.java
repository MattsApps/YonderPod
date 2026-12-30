package de.danoeh.antennapod.smartplay.support;

import java.util.Map;

/**
 * 1.0.31: whether a folder at another address is the one Zennor knows, from its files' names and sizes. More than
 * half the known names must be there. "Track 1.mp3" is in many folders, so where sizes are known at least one of
 * those files must also be the same size.
 */
public final class FolderMatch {
    private FolderMatch() {
    }

    /** Both maps are file name to size in bytes (0 if not known). */
    public static boolean isSame(Map<String, Long> known, Map<String, Long> found) {
        int names = 0;
        int sizesKnown = 0;
        int sizesSame = 0;
        for (Map.Entry<String, Long> track : known.entrySet()) {
            Long size = found.get(track.getKey());
            if (size == null) {
                continue;
            }
            names++;
            if (track.getValue() > 0 && size > 0) {
                sizesKnown++;
                if (track.getValue().equals(size)) {
                    sizesSame++;
                }
            }
        }
        return names * 2 > known.size() && (sizesKnown == 0 || sizesSame > 0);
    }
}
