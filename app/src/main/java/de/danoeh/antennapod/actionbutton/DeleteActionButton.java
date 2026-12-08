package de.danoeh.antennapod.actionbutton;

import android.content.Context;
import android.view.View;
import androidx.annotation.DrawableRes;
import androidx.annotation.StringRes;

import java.util.Collections;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.ui.episodeslist.EpisodeDelete;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.storage.database.DBWriter;
import de.danoeh.antennapod.ui.view.LocalDeleteModal;

public class DeleteActionButton extends ItemActionButton {

    public DeleteActionButton(FeedItem item) {
        super(item);
    }

    @Override
    @StringRes
    public int getLabel() {
        return R.string.delete_label;
    }

    @Override
    @DrawableRes
    public int getDrawable() {
        return R.drawable.ic_delete;
    }

    @Override
    public void onClick(Context context) {
        final FeedMedia media = item.getMedia();
        if (media == null) {
            return;
        }

        // 1.0.18: one delete everywhere (out of the playlist and marked played when the setting is on).
        EpisodeDelete.delete(context, item);
    }

    @Override
    public int getVisibility() {
        if (item.getMedia() != null && item.getMedia().isDownloaded()) {
            return View.VISIBLE;
        }

        return View.INVISIBLE;
    }
}
