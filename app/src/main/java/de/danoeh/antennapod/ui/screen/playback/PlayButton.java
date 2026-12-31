package de.danoeh.antennapod.ui.screen.playback;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.animation.LinearInterpolator;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.vectordrawable.graphics.drawable.AnimatedVectorDrawableCompat;
import de.danoeh.antennapod.R;

public class PlayButton extends AppCompatImageButton {
    private static final long TURN_MS = 1600;
    private static final int FULL_TURN = 10_000;
    private static final long PRESS_MAX_MS = 10_000;
    private boolean isShowPlay = true;
    private boolean isVideoScreen = false;
    private boolean isWaiting = false;
    @Nullable
    private ObjectAnimator turning;
    private final Runnable pressTimeout = () -> setIsWaiting(false);

    public PlayButton(@NonNull Context context) {
        super(context);
    }

    public PlayButton(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public PlayButton(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setIsVideoScreen(boolean isVideoScreen) {
        this.isVideoScreen = isVideoScreen;
    }

    /** 1.0.32: play was just pressed: the hourglass at once, until the player says what's happening. */
    public void showPressed() {
        setIsWaiting(true);
        postDelayed(pressTimeout, PRESS_MAX_MS);
    }

    public boolean isWaiting() {
        return isWaiting;
    }

    /** 1.0.32: the turning hourglass instead of play or pause, while there's no sound yet or it has dropped out. */
    public void setIsWaiting(boolean waiting) {
        removeCallbacks(pressTimeout);
        if (isWaiting == waiting) {
            return;
        }
        isWaiting = waiting;
        if (waiting) {
            setContentDescription(getContext().getString(R.string.waiting_for_sound));
            Drawable hourglass = AppCompatResources.getDrawable(getContext(), R.drawable.widget_hourglass_turning);
            setImageDrawable(hourglass);
            turning = ObjectAnimator.ofInt(hourglass, "level", 0, FULL_TURN);
            turning.setDuration(TURN_MS);
            turning.setInterpolator(new LinearInterpolator());
            turning.setRepeatCount(ValueAnimator.INFINITE);
            turning.start();
        } else {
            stopTurning();
            setContentDescription(getContext().getString(isShowPlay ? R.string.play_label : R.string.pause_label));
            setImageResource(isShowPlay ? R.drawable.ic_play_48dp : R.drawable.ic_pause);
        }
    }

    private void stopTurning() {
        if (turning != null) {
            turning.cancel();
            turning = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        setIsWaiting(false);
    }

    public void setIsShowPlay(boolean showPlay) {
        if (this.isShowPlay != showPlay) {
            this.isShowPlay = showPlay;
            if (isWaiting) {
                return; // drawn once the hourglass goes
            }
            setContentDescription(getContext().getString(showPlay ? R.string.play_label : R.string.pause_label));
            if (isVideoScreen) {
                setImageResource(showPlay ? R.drawable.ic_play_video_white : R.drawable.ic_pause_video_white);
            } else if (!isShown()) {
                setImageResource(showPlay ? R.drawable.ic_play_48dp : R.drawable.ic_pause);
            } else if (showPlay) {
                AnimatedVectorDrawableCompat drawable = AnimatedVectorDrawableCompat.create(
                        getContext(), R.drawable.ic_animate_pause_play);
                setImageDrawable(drawable);
                drawable.start();
            } else {
                AnimatedVectorDrawableCompat drawable = AnimatedVectorDrawableCompat.create(
                        getContext(), R.drawable.ic_animate_play_pause);
                setImageDrawable(drawable);
                drawable.start();
            }
        }
    }
}
