package de.danoeh.antennapod.smartplay.app;

import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.TextView;

import de.danoeh.antennapod.R;

/**
 * Places the video circle on the Podcasts screen (1.0.11) the way LivePauseFit places live pause's live circle:
 * by measuring, never by fixed sizes. It is the small stop circle's size, just left of the big circle with the
 * same gap live pause leaves, level with the big circle's middle, so it sits clear of the "playing from" words
 * above and the small stop circle hanging off the left edge below. It is moved with translation, so showing or
 * hiding it never shifts anything else.
 */
final class VideoCircleFit {
    /** The circle's diameter, as a share of the big circle's (as the small stop circle). */
    private static final float DOT_SHARE = 0.32f;
    /** The gap between it and the big circle, as a share of the big circle (as live pause). */
    private static final float GAP_SHARE = 0.06f;
    /** Its centre, as a share of the big circle's height from the big circle's top. */
    private static final float CENTRE_HEIGHT_SHARE = 0.5f;
    /** The word "video", as a share of the circle (a little smaller than "live", being longer). */
    private static final float TEXT_SHARE = 0.24f;

    private VideoCircleFit() {
    }

    static void bind(View root) {
        View play = root.findViewById(R.id.worldPlay);
        View video = root.findViewById(R.id.worldVideo);
        if (play == null || !(video instanceof TextView)) {
            return;
        }
        ViewTreeObserver.OnPreDrawListener listener = () -> fit(play, (TextView) video);
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View view) {
                view.getViewTreeObserver().addOnPreDrawListener(listener);
            }

            @Override
            public void onViewDetachedFromWindow(View view) {
                view.getViewTreeObserver().removeOnPreDrawListener(listener);
            }
        });
    }

    private static boolean fit(View play, TextView video) {
        if (video.getVisibility() != View.VISIBLE || play.getWidth() == 0) {
            return true;
        }
        int size = play.getHeight();
        int dot = Math.round(size * DOT_SHARE);
        boolean changed = false;
        ViewGroup.LayoutParams params = video.getLayoutParams();
        if (params.width != dot || params.height != dot) {
            params.width = dot;
            params.height = dot;
            video.setLayoutParams(params);
            changed = true;
        }
        float textSize = dot * TEXT_SHARE;
        if (Math.abs(video.getTextSize() - textSize) >= 0.5f) {
            video.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize);
            changed = true;
        }
        float x = play.getLeft() - size * GAP_SHARE - dot - video.getLeft();
        float y = play.getTop() + size * CENTRE_HEIGHT_SHARE - dot / 2f - video.getTop();
        if (Math.abs(video.getTranslationX() - x) >= 0.5f || Math.abs(video.getTranslationY() - y) >= 0.5f) {
            video.setTranslationX(x);
            video.setTranslationY(y);
        }
        return !changed;
    }
}
