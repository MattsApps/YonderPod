package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.widget.TextViewCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import de.danoeh.antennapod.BuildConfig;
import de.danoeh.antennapod.R;
import de.danoeh.antennapod.activity.MainActivity;
import de.danoeh.antennapod.smartplay.SmartPlayLists;
import de.danoeh.antennapod.storage.preferences.RadioPreferences;
import de.danoeh.antennapod.storage.preferences.UserPreferences;

/** The wordmark at the top of each surface: "yonder", "tip me", or a brief "thank you". */
final class TipMark {
    private static final float THANKS_SP = 40;

    private TipMark() {
    }

    static void bind(Fragment fragment, @Nullable View root) {
        if (root == null || fragment.getContext() == null) {
            return;
        }
        TextView mark = root.findViewById(R.id.worldMark);
        if (mark == null) {
            return;
        }
        Context context = fragment.requireContext();
        Tip.checkOnce(context);
        mark.removeCallbacks((Runnable) mark.getTag(R.id.tip_mark_back));
        mark.animate().cancel();
        mark.setAlpha(1f);
        TextViewCompat.setTextAppearance(mark, R.style.TextAppearance_WildInk_Wordmark);
        mark.setOnClickListener(null);
        mark.setOnLongClickListener(null);
        mark.setClickable(false);
        mark.setLongClickable(false);
        mark.setBackground(null);
        mark.setContentDescription(null);
        View note = root.findViewById(R.id.tipNote);
        if (note != null) {
            note.setVisibility(View.GONE);
        }

        long thanks = Tip.thanksLeft(context);
        if (thanks > 0) {
            mark.setText(R.string.tip_thank_you_mark);
            mark.setTextSize(TypedValue.COMPLEX_UNIT_SP, THANKS_SP);
            mark.setTextColor(MaterialColors.getColor(mark, R.attr.colorPrimary));
            mark.setAlpha(0f);
            mark.animate().alpha(1f).setDuration(400).start();
            Runnable back = () -> bind(fragment, root);
            mark.setTag(R.id.tip_mark_back, back);
            mark.postDelayed(back, thanks);
            return;
        }
        if (Tip.showTipMe(context)) {
            mark.setText(R.string.tip_me_mark);
            mark.setTextColor(MaterialColors.getColor(mark, R.attr.colorPrimary));
            mark.setBackground(selectable(mark.getContext()));
            mark.setContentDescription(context.getString(R.string.tip_me_description));
            mark.setOnClickListener(v -> {
                if (fragment.getActivity() instanceof MainActivity) {
                    MainActivity activity = (MainActivity) fragment.getActivity();
                    if (fragment instanceof WorldSurface) {
                        activity.openWorld(((WorldSurface) fragment).world());
                    } else {
                        activity.hideWorlds();
                    }
                }
                TipShop.open(fragment);
            });
            mark.setOnLongClickListener(v -> {
                Tip.dismissForToday(context);
                Toast.makeText(context, R.string.tip_dismissed, Toast.LENGTH_SHORT).show();
                return true;
            });
            showNote(context, note);
            return;
        }
        mark.setText(R.string.yonder_wordmark);
        if (BuildConfig.OWN_PHONE) {
            mark.setOnLongClickListener(v -> {
                testMenu(fragment, mark.getContext());
                return true;
            });
        }
    }

    /** 1.0.27: Matt's own phone only (-PownPhone): "tip me" as testers see it, or back to always "Zennor". */
    private static void testMenu(Fragment fragment, Context context) {
        CharSequence[] choices = {context.getString(R.string.tip_test_jump),
            context.getString(R.string.tip_test_year_out), context.getString(R.string.tip_test_normal),
            context.getString(R.string.radio_data_test), context.getString(R.string.old_export_test),
            context.getString(R.string.starter_smart_play_test), context.getString(R.string.episode_data_test)};
        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.tip_test_title)
                .setItems(choices, (dialog, which) -> {
                    if (which == 0) {
                        Tip.testJumpMonth(context);
                    } else if (which == 1) {
                        Tip.testYearRanOut(context);
                    } else if (which == 6) {
                        EpisodeDataQuestion.testAskAgain(context);
                    } else if (which == 5) {
                        SmartPlayStore.getInstance(context).insert(SmartPlayLists.stuff());
                        SmartPlayQueueManager.getInstance().onSmartPlaysChanged();
                    } else if (which == 4) {
                        if (fragment.getActivity() instanceof MainActivity) {
                            OldExport.test((MainActivity) fragment.getActivity(), fragment instanceof WorldSurface
                                    ? ((WorldSurface) fragment).world() : WorldSurface.PODCASTS);
                        }
                    } else if (which == 3) {
                        UserPreferences.setAllowMobileRadio(false);
                        UserPreferences.setAllowMobileRecording(false);
                        RadioPreferences.forgetDataAnswer();
                        RadioDataQuestion.settingsChanged(context.getApplicationContext());
                    } else {
                        Tip.testBackToNormal(context);
                    }
                })
                .show();
    }

    /** The small note under "tip me", once each time it comes back, until "got it". */
    private static void showNote(Context context, @Nullable View note) {
        if (note == null) {
            return;
        }
        int which = Tip.note(context);
        if (which == Tip.NOTE_NONE) {
            return;
        }
        ((TextView) note.findViewById(R.id.tipNoteText)).setText(
                which == Tip.NOTE_YEAR ? R.string.tip_note_year_up : R.string.tip_note_month_up);
        note.findViewById(R.id.tipNoteOk).setOnClickListener(v -> Tip.noteSeen(context));
        note.setVisibility(View.VISIBLE);
    }

    @Nullable
    private static Drawable selectable(Context context) {
        TypedArray array = context.obtainStyledAttributes(new int[] {android.R.attr.selectableItemBackground});
        try {
            return array.getDrawable(0);
        } finally {
            array.recycle();
        }
    }
}
