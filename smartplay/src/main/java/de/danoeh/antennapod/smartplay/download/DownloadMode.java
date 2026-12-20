package de.danoeh.antennapod.smartplay.download;

public enum DownloadMode {
    MANUAL,
    LATEST,
    STREAM_LATEST,
    IN_ORDER,
    STREAM_IN_ORDER,
    BACKWARDS,
    IGNORE;

    public boolean downloads() {
        return this == LATEST || this == IN_ORDER || this == BACKWARDS;
    }

    public boolean streams() {
        return this == STREAM_LATEST || this == STREAM_IN_ORDER;
    }

    /** 1.0.25: the same mode with Stream chosen (latest and in order keep their order; anything else, latest). */
    public DownloadMode toStream() {
        switch (this) {
            case STREAM_LATEST:
            case STREAM_IN_ORDER:
                return this;
            case IN_ORDER:
                return STREAM_IN_ORDER;
            default:
                return STREAM_LATEST;
        }
    }

    /** 1.0.25: the same mode with Download chosen (a stream mode becomes its download twin). */
    public DownloadMode toDownload() {
        switch (this) {
            case STREAM_LATEST:
                return LATEST;
            case STREAM_IN_ORDER:
                return IN_ORDER;
            default:
                return this;
        }
    }
}
