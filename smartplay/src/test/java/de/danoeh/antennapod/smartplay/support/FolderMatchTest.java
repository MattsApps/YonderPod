package de.danoeh.antennapod.smartplay.support;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FolderMatchTest {

    private static Map<String, Long> files(Object... namesAndSizes) {
        Map<String, Long> files = new HashMap<>();
        for (int i = 0; i < namesAndSizes.length; i += 2) {
            files.put((String) namesAndSizes[i], ((Integer) namesAndSizes[i + 1]).longValue());
        }
        return files;
    }

    @Test
    public void theSameFilesMatch() {
        assertTrue(FolderMatch.isSame(files("a", 10, "b", 20, "c", 30), files("a", 10, "b", 20, "c", 30, "d", 5)));
    }

    @Test
    public void aFewMissingOrRetaggedFilesStillMatch() {
        assertTrue(FolderMatch.isSame(files("a", 10, "b", 20, "c", 30), files("a", 10, "b", 25)));
    }

    @Test
    public void halfTheNamesIsNotEnough() {
        assertFalse(FolderMatch.isSame(files("a", 10, "b", 20), files("a", 10)));
    }

    @Test
    public void commonNamesWithOtherSizesAreAnotherFolder() {
        assertFalse(FolderMatch.isSame(files("Track 1.mp3", 10, "Track 2.mp3", 20),
                files("Track 1.mp3", 11, "Track 2.mp3", 21, "Track 3.mp3", 31)));
    }

    @Test
    public void unknownSizesGoByName() {
        assertTrue(FolderMatch.isSame(files("a", 0, "b", 0), files("a", 10, "b", 20)));
    }

    @Test
    public void noKnownFilesNeverMatch() {
        assertFalse(FolderMatch.isSame(files(), files("a", 10)));
    }
}
