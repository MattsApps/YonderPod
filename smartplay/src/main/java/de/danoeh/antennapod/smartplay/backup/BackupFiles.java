package de.danoeh.antennapod.smartplay.backup;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class BackupFiles {
    public static final String EXTENSION = ".yonder";
    private static final Pattern AUTOMATIC = Pattern.compile(
            "Yonder-auto-\\d{4}-\\d{2}-\\d{2}-\\d{4}(-\\d+-shows)?\\.yonder");
    private static final Pattern SHOWS = Pattern.compile("-(\\d{1,6})-shows\\.yonder$");
    public static final int DEFAULT_KEEP = 5;

    public static final class Found {
        public final String name;
        public final long modified;

        public Found(String name, long modified) {
            this.name = name;
            this.modified = modified;
        }
    }

    private BackupFiles() {
    }

    public static String manualName(long time, TimeZone zone, int shows) {
        return "Yonder-backup-" + stamp(time, zone) + "-" + shows + "-shows" + EXTENSION;
    }

    public static String automaticName(long time, TimeZone zone, int shows) {
        return automaticStart(time, zone) + "-" + shows + "-shows" + EXTENSION;
    }

    /** An automatic backup's name without its number of shows: the same for any two made in the same minute. */
    public static String automaticStart(long time, TimeZone zone) {
        return "Yonder-auto-" + stamp(time, zone);
    }

    /** 1.0.28: how many shows a backup holds, from its name; -1 for one made before the name said so. */
    public static int shows(String name) {
        Matcher matcher = SHOWS.matcher(name == null ? "" : name);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : -1;
    }

    public static boolean isAutomatic(String name) {
        return name != null && AUTOMATIC.matcher(name).matches();
    }

    public static List<String> toDelete(List<Found> files, int keep) {
        List<Found> automatic = new ArrayList<>();
        for (Found file : files) {
            if (isAutomatic(file.name)) {
                automatic.add(file);
            }
        }
        Collections.sort(automatic, (a, b) -> {
            int byTime = Long.compare(b.modified, a.modified);
            return byTime != 0 ? byTime : b.name.compareTo(a.name);
        });
        List<String> result = new ArrayList<>();
        for (int i = Math.max(1, keep); i < automatic.size(); i++) {
            result.add(automatic.get(i).name);
        }
        return result;
    }

    public static long intervalDays(String frequency) {
        return "weekly".equals(frequency) ? 7 : 1;
    }

    private static String stamp(long time, TimeZone zone) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US);
        format.setTimeZone(zone);
        return format.format(new Date(time));
    }
}
