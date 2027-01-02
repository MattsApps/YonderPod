package de.danoeh.antennapod.smartplay.download;

/** 1.0.38: what a show just followed starts on, downloading or streaming like the usual settings. */
public final class NewShowDownloads {
    /** "From the beginning" has this many unheard episodes on the phone; the next comes once one is heard. */
    public static final int AT_A_TIME = 3;

    private NewShowDownloads() {
    }

    /** No limit by age: the whole story is older than today. */
    public static ShowDownloadSettings fromTheBeginning(ShowDownloadSettings usual) {
        boolean stream = usual.getMode().streams();
        return new ShowDownloadSettings(stream ? DownloadMode.STREAM_IN_ORDER : DownloadMode.IN_ORDER, AT_A_TIME,
                stream ? ShowDownloadSettings.NO_LIMIT : AT_A_TIME, ShowDownloadSettings.NO_LIMIT,
                usual.isAllowDeletions());
    }

    /** keepAtMost 0 keeps as many as the usual settings do. */
    public static ShowDownloadSettings justTheNewest(ShowDownloadSettings usual, int keepAtMost) {
        return new ShowDownloadSettings(usual.getMode().streams() ? DownloadMode.STREAM_LATEST : DownloadMode.LATEST,
                1, keepAtMost > 0 ? keepAtMost : usual.getKeepAtMost(), usual.getDeleteOlderThanDays(),
                usual.isAllowDeletions());
    }

    public static ShowDownloadSettings byHand(ShowDownloadSettings usual) {
        return new ShowDownloadSettings(DownloadMode.MANUAL, 1, ShowDownloadSettings.NO_LIMIT,
                ShowDownloadSettings.NO_LIMIT, usual.isAllowDeletions());
    }

    /** What the feed says a new show is: a serial gets its own settings, anything else (null) the usual ones. */
    public static ShowDownloadSettings forFeed(boolean serial, ShowDownloadSettings usual) {
        return serial ? fromTheBeginning(usual) : null;
    }
}
