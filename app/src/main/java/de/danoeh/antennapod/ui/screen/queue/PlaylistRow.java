package de.danoeh.antennapod.ui.screen.queue;

import android.content.Context;
import android.view.View;
import android.widget.TextView;

import androidx.core.content.res.ResourcesCompat;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.playback.Playable;
import de.danoeh.antennapod.net.common.NetworkUtils;
import de.danoeh.antennapod.playback.service.PlaybackStatus;
import de.danoeh.antennapod.smartplay.app.RecordingGaps;
import de.danoeh.antennapod.ui.common.Converter;
import de.danoeh.antennapod.ui.common.DateFormatter;
import de.danoeh.antennapod.ui.episodeslist.EpisodeItemViewHolder;

final class PlaylistRow {
    private PlaylistRow() {
    }

    static void style(EpisodeItemViewHolder holder, View.OnClickListener onPlay) {
        FeedItem item = holder.getFeedItem();
        if (item == null || item.getFeed() == null) {
            return;
        }
        View row = holder.itemView;
        Context context = row.getContext();
        TextView show = row.findViewById(R.id.txtvShow);
        // 1.0.16: a saved radio recording's status in place of its show's name (its title already names it).
        show.setText(RecordingGaps.statusOr(context, item.getFeed().getDisplayTitle(),
                item.getMedia() != null ? item.getMedia().getLocalFileUrl() : null));
        show.setVisibility(View.VISIBLE);
        TextView title = row.findViewById(R.id.txtvTitle);
        title.setTypeface(ResourcesCompat.getFont(context, R.font.bricolage_extrabold));
        row.findViewById(R.id.size).setVisibility(View.GONE);
        row.findViewById(R.id.sizeSeparator).setVisibility(View.GONE);
        FeedMedia media = item.getMedia();
        boolean started = media != null && media.getDuration() > 0
                && (item.isInProgress() || PlaybackStatus.isPlaying(media));
        if (started) {
            showLeft(holder, media.getDuration(), media.getPosition());
        } else {
            TextView date = row.findViewById(R.id.txtvPubDate);
            String text = DateFormatter.formatAbbrev(context, item.getPubDate());
            if (media != null && media.getDuration() > 0) {
                text = context.getString(R.string.playlist_date_length, text,
                        Converter.getDurationStringLocalized(context, media.getDuration()));
            }
            date.setText(text);
            hideTimes(row);
        }
        // 0.9.36: a play button (pause on the playing episode) instead of the ⋮; long press opens the menu.
        boolean playing = media != null && PlaybackStatus.isCurrentlyPlaying(media);
        holder.secondaryActionIcon.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play_24dp);
        holder.secondaryActionButton.setContentDescription(context.getString(
                playing ? R.string.pause_label : R.string.play_label));
        holder.secondaryActionButton.setOnClickListener(onPlay);
        // 1.0.25: a small cloud on rows that will stream; offline, they fade (downloaded rows are unchanged).
        boolean streams = willStream(item);
        holder.streams.setVisibility(streams ? View.VISIBLE : View.GONE);
        holder.hideSeparatorIfNecessary();
        if (streams && NetworkUtils.isOffline()) {
            holder.container.setAlpha(OFFLINE_ALPHA);
        }
    }

    private static final float OFFLINE_ALPHA = 0.4f;

    /** Not downloaded, so playing it needs the internet (folders, books on the phone and recordings don't). */
    static boolean willStream(FeedItem item) {
        FeedMedia media = item.getMedia();
        return media != null && !media.isDownloaded() && !media.isLiveRadio()
                && (item.getFeed() == null || !item.getFeed().isLocalFeed());
    }

    static void showLeft(EpisodeItemViewHolder holder, int duration, int position) {
        if (duration <= 0 || position == Playable.INVALID_TIME) {
            return;
        }
        View row = holder.itemView;
        Context context = row.getContext();
        TextView date = row.findViewById(R.id.txtvPubDate);
        date.setText(context.getString(R.string.playlist_time_left,
                Converter.getDurationStringLocalized(context, Math.max(0, duration - position))));
        hideTimes(row);
    }

    private static void hideTimes(View row) {
        row.findViewById(R.id.txtvPosition).setVisibility(View.GONE);
        row.findViewById(R.id.txtvDuration).setVisibility(View.GONE);
    }
}
