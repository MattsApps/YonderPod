package de.danoeh.antennapod.smartplay.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.widget.TextViewCompat;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.Date;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.activity.MainActivity;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.smartplay.download.DownloadMode;
import de.danoeh.antennapod.smartplay.download.ShowDownloadSettings;
import de.danoeh.antennapod.smartplay.support.FirstRun;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.system.CrashReportWriter;
import de.danoeh.antennapod.ui.common.ThemeSwitcher;
import de.danoeh.antennapod.ui.common.ThemeUtils;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;

public class WelcomeActivity extends AppCompatActivity {
    public static final String EXTRA_OPEN_MOVING = "openMoving";
    public static final String EXTRA_OPEN_TOPICS = "openTopics";
    private static final String PREFS = "YonderWelcome";
    private static final String KEY_SHOWN = "shown";
    private static final String KEY_CRASH_ANSWERED = "crashAnswered";
    private static final String KEY_CRASH_NEVER = "crashNever";
    private static final int PAGES = 6;

    private static final String KEY_BATTERY_VISITED = "battery_visited";

    private ViewPager2 pager;
    private boolean batteryVisited;
    private final ActivityResultLauncher<String> notificationPermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> refreshPage());

    public static void show(Activity activity) {
        activity.startActivity(new Intent(activity, WelcomeActivity.class));
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static void maybeShow(Activity activity) {
        Context app = activity.getApplicationContext();
        Single.fromCallable(() -> {
            for (Feed feed : DBReader.getFeedList()) {
                if (feed.getState() == Feed.STATE_SUBSCRIBED && !Radio.isRadioFeed(feed)) {
                    return true;
                }
            }
            return false;
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(hasShows -> {
                    if (activity.isFinishing()) {
                        return;
                    }
                    if (FirstRun.showWelcome(prefs(app).getBoolean(KEY_SHOWN, false), hasShows)) {
                        prefs(app).edit().putBoolean(KEY_SHOWN, true).apply();
                        show(activity);
                    } else {
                        if (!hasShows) {
                            prefs(app).edit().putBoolean(KEY_SHOWN, true).apply();
                        }
                        maybeAskAboutCrash(activity);
                    }
                }, error -> maybeAskAboutCrash(activity));
    }

    private static void maybeAskAboutCrash(Activity activity) {
        Date crash = CrashReportWriter.getTimestamp();
        long crashTime = crash != null ? crash.getTime() : 0;
        SharedPreferences prefs = prefs(activity);
        if (!FirstRun.askAboutCrash(crashTime, prefs.getLong(KEY_CRASH_ANSWERED, 0),
                prefs.getBoolean(KEY_CRASH_NEVER, false))) {
            return;
        }
        Runnable answered = () -> prefs.edit().putLong(KEY_CRASH_ANSWERED, crashTime).apply();
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.crash_prompt_title)
                .setMessage(R.string.crash_prompt_message)
                .setPositiveButton(R.string.crash_prompt_send, (dialog, which) -> {
                    answered.run();
                    Feedback.send(activity, true, true);
                })
                .setNegativeButton(R.string.crash_prompt_later, (dialog, which) -> answered.run())
                .setNeutralButton(R.string.crash_prompt_never, (dialog, which) -> {
                    answered.run();
                    prefs.edit().putBoolean(KEY_CRASH_NEVER, true).apply();
                })
                .show();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeSwitcher.getNoTitleTheme(this));
        super.onCreate(savedInstanceState);
        setContentView(R.layout.welcome_activity);
        batteryVisited = savedInstanceState != null && savedInstanceState.getBoolean(KEY_BATTERY_VISITED, false);
        pager = findViewById(R.id.welcomePager);
        pager.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @NonNull
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                return new RecyclerView.ViewHolder(LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.welcome_page, parent, false)) {
                };
            }

            @Override
            public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
                bindPage(holder.itemView, position);
            }

            @Override
            public int getItemCount() {
                return PAGES;
            }
        });
        TextView next = findViewById(R.id.welcomeNext);
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                next.setText(position == PAGES - 1 ? R.string.welcome_start_fresh : R.string.welcome_next);
            }
        });
        next.setOnClickListener(v -> {
            if (pager.getCurrentItem() < PAGES - 1) {
                pager.setCurrentItem(pager.getCurrentItem() + 1, true);
            } else {
                finish();
            }
        });
        findViewById(R.id.welcomeSkip).setOnClickListener(v -> finish());
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(KEY_BATTERY_VISITED, batteryVisited);
    }

    /** 1.0.23: back from the battery settings, the battery button shows whether the change was made. */
    @Override
    protected void onResume() {
        super.onResume();
        if (batteryVisited) {
            refreshPage();
            pager.postDelayed(this::refreshPage, 1500); // some phones take a moment to apply it
        }
    }

    private void showBattery(LinearLayout actions) {
        Runnable openSettings = () -> {
            batteryVisited = true;
            UpdateScheduleFragment.fixBatteryOptimisation(this);
        };
        if (!UpdateScheduler.isBatteryOptimised(this)) {
            if (batteryVisited) {
                action(actions, R.string.welcome_battery_done, R.string.welcome_battery_done_why, false,
                        openSettings);
            }
        } else if (batteryVisited) {
            // Samsung's Unrestricted doesn't put Zennor on Android's own list (see BatteryHelp), and there's no way
            // to tell whether it was chosen, so the second step is offered.
            action(actions, R.string.welcome_battery_list, R.string.welcome_battery_list_why, true, () ->
                    BatteryHelp.openAndroidList(this));
        } else {
            action(actions, R.string.welcome_battery, R.string.welcome_battery_why, true, openSettings);
        }
    }

    private void refreshPage() {
        if (pager != null && pager.getAdapter() != null) {
            pager.getAdapter().notifyItemChanged(pager.getCurrentItem());
        }
    }

    private void bindPage(View page, int position) {
        ((TextView) page.findViewById(R.id.welcomeStep)).setText(getString(R.string.welcome_step,
                position + 1, PAGES));
        TextView title = page.findViewById(R.id.welcomeTitle);
        TextView body = page.findViewById(R.id.welcomeBody);
        LinearLayout picture = page.findViewById(R.id.welcomePicture);
        LinearLayout actions = page.findViewById(R.id.welcomeActions);
        picture.removeAllViews();
        actions.removeAllViews();
        switch (position) {
            case 0:
                title.setText(R.string.welcome_worlds_title);
                body.setText(R.string.welcome_worlds_body);
                drawWorlds(picture);
                break;
            case 1:
                title.setText(R.string.welcome_tend_title);
                body.setText(getString(R.string.welcome_tend_page, getString(R.string.welcome_tend_body),
                        getString(R.string.welcome_categories)));
                break;
            case 2:
                title.setText(R.string.welcome_tune_title);
                body.setText(R.string.welcome_tune_body);
                if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this,
                        Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    action(actions, R.string.welcome_notifications, R.string.welcome_notifications_why, true, () ->
                            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS));
                }
                showBattery(actions);
                break;
            case 3:
                title.setText(R.string.welcome_download_title);
                body.setText(R.string.welcome_download_body);
                boolean streaming = DownloadSettingsRepository.getInstance(this).getDefaults().getMode().streams();
                action(actions, R.string.welcome_download, R.string.welcome_download_why, !streaming, () ->
                        setStreamingDefault(false));
                action(actions, R.string.welcome_stream, R.string.welcome_stream_why, streaming, () ->
                        setStreamingDefault(true));
                break;
            case 4:
                title.setText(R.string.welcome_free_title);
                body.setText(R.string.welcome_free_body);
                break;
            case 5:
            default:
                title.setText(R.string.welcome_ready_title);
                body.setText(R.string.welcome_ready_body);
                action(actions, R.string.welcome_find, R.string.welcome_find_why, true, () ->
                        openInZennor(EXTRA_OPEN_TOPICS));
                action(actions, R.string.welcome_moving, R.string.welcome_moving_why, true, () ->
                        openInZennor(EXTRA_OPEN_MOVING));
                break;
        }
    }

    private void openInZennor(String extra) {
        startActivity(new Intent(this, MainActivity.class).putExtra(extra, true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        finish();
    }

    /**
     * 1.0.25: the same choice as Usual download settings in Tune. Stream always streams now (it used to do
     * nothing if the usual mode was manual, work backwards or ignore); every show that follows the usual
     * settings changes with it, so it's saved off the main thread.
     */
    private void setStreamingDefault(boolean stream) {
        DownloadSettingsRepository repository = DownloadSettingsRepository.getInstance(this);
        new Thread(() -> {
            ShowDownloadSettings defaults = repository.getDefaults();
            DownloadMode mode = stream ? defaults.getMode().toStream() : defaults.getMode().toDownload();
            repository.setDefaults(defaults.withMode(mode));
            runOnUiThread(this::refreshPage);
        }, "WelcomeDownloads").start();
    }

    private void action(LinearLayout parent, int label, int why, boolean primary, Runnable onClick) {
        TextView button = new TextView(this);
        TextViewCompat.setTextAppearance(button, R.style.TextAppearance_WildInk_ItemTitle);
        button.setBackgroundResource(R.drawable.wildink_block);
        int padding = (int) (18 * getResources().getDisplayMetrics().density);
        button.setPadding(padding, padding / 2, padding, padding / 2);
        button.setMinHeight((int) (52 * getResources().getDisplayMetrics().density));
        button.setGravity(Gravity.CENTER_VERTICAL);
        if (primary) {
            button.setBackgroundTintList(ColorStateList.valueOf(
                    ThemeUtils.getColorFromAttr(this, R.attr.colorPrimary)));
            button.setTextColor(ThemeUtils.getColorFromAttr(this, R.attr.colorOnPrimary));
            button.setGravity(Gravity.CENTER);
            button.setElevation(4 * getResources().getDisplayMetrics().density);
            TypedValue ripple = new TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
            button.setForeground(ContextCompat.getDrawable(this, ripple.resourceId));
        }
        button.setText(label);
        button.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = padding;
        parent.addView(button, params);
        TextView note = new TextView(this);
        TextViewCompat.setTextAppearance(note, R.style.TextAppearance_WildInk_Detail);
        note.setText(why);
        note.setPadding(0, padding / 3, 0, 0);
        parent.addView(note);
    }

    private void drawWorlds(LinearLayout picture) {
        float density = getResources().getDisplayMetrics().density;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int[] names = {R.string.world_short_books, R.string.world_short_podcasts, R.string.world_short_radio};
        for (int i = 0; i < names.length; i++) {
            TextView world = new TextView(this);
            TextViewCompat.setTextAppearance(world, i == 1 ? R.style.TextAppearance_WildInk_World
                    : R.style.TextAppearance_WildInk_WorldOther);
            world.setText(names[i]);
            world.setGravity(Gravity.CENTER);
            world.setMaxLines(1);
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(world, 10, i == 1 ? 34 : 16, 1,
                    TypedValue.COMPLEX_UNIT_SP);
            row.addView(world, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.setMarginEnd((int) (24 * density));
        picture.addView(row, rowParams);
        FrameLayout play = new FrameLayout(this);
        play.setBackgroundResource(R.drawable.wildink_play_circle);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.wildink_play_centred);
        icon.setColorFilter(ThemeUtils.getColorFromAttr(this, R.attr.colorOnPrimary));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int iconSize = (int) (62 * density);
        play.addView(icon, new FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER));
        int size = (int) (150 * density);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size, size);
        params.topMargin = (int) (24 * density);
        params.gravity = Gravity.END;
        params.setMarginEnd(-size / 4);
        picture.addView(play, params);
    }
}
