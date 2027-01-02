package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.net.discovery.ItunesPodcastSearcher;
import de.danoeh.antennapod.net.discovery.ItunesTopListLoader;
import de.danoeh.antennapod.net.discovery.PodcastSearchResult;
import de.danoeh.antennapod.smartplay.find.MattsPicks;
import de.danoeh.antennapod.smartplay.find.Topics;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.ui.appstartintent.OnlineFeedviewActivityStarter;
import de.danoeh.antennapod.ui.screen.feed.FeedItemlistFragment;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * Finding podcasts. 1.0.38: a topic shows Apple's most popular shows for it (and Matt's picks come first among the
 * topics, in English); a tap opens a show's row out, and ticked shows are followed together.
 */
public class FindPodcastsFragment extends FindFragment {
    private static final String TAG = "FindPodcasts";
    private static final int TRENDING = 25;
    private static final int TAB_TRENDING = 1;
    private static final int TAB_TOPICS = 2;
    private static final int PICKS = -1;
    /** In landscape on a phone, the page title makes room for the list. */
    private static final int SHORT_SCREEN_DP = 480;

    private static final String ARG_TOPIC = "topic";
    private static final String ARG_TOPIC_POSITION = "topicPosition";

    /** The topic this page lists the shows of, or null on the search page itself. */
    @Nullable
    private String topic;
    /** Its place in the list of topics, or PICKS. */
    private int topicPosition;
    private View titleRow;
    private TextView follow;
    private View footerView;

    public static FindPodcastsFragment openOnTopics() {
        FindPodcastsFragment fragment = new FindPodcastsFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_TAB, TAB_TOPICS);
        fragment.setArguments(args);
        return fragment;
    }

    /** A topic's shows are a page of their own, so back and a pull down lead to the topics again. */
    private static FindPodcastsFragment forTopic(String topic, int position) {
        FindPodcastsFragment fragment = openOnTopics();
        fragment.getArguments().putString(ARG_TOPIC, topic);
        fragment.getArguments().putInt(ARG_TOPIC_POSITION, position);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        if (getArguments() != null) {
            topic = getArguments().getString(ARG_TOPIC);
            topicPosition = getArguments().getInt(ARG_TOPIC_POSITION);
        }
        View root = super.onCreateView(inflater, container, savedInstanceState);
        titleRow = root.findViewById(R.id.findTitleRow);
        follow = root.findViewById(R.id.findFollow);
        footerView = root.findViewById(R.id.findFooter);
        if (topic != null) {
            ((TextView) root.findViewById(R.id.findTitle)).setText(topic);
            root.findViewById(R.id.findSearch).setVisibility(View.GONE);
            root.findViewById(R.id.findLine).setVisibility(View.GONE);
            root.findViewById(R.id.findTabsScroll).setVisibility(View.GONE);
        }
        follow.setOnClickListener(v -> followTicked());
        showTitle(getResources().getConfiguration());
        onResultsChanged();
        return root;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        titleRow = null;
        follow = null;
        footerView = null;
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        showTitle(newConfig);
    }

    private void showTitle(Configuration configuration) {
        if (titleRow != null) {
            titleRow.setVisibility(topic == null && configuration.screenHeightDp < SHORT_SCREEN_DP
                    ? View.GONE : View.VISIBLE);
        }
    }

    @Override
    protected int world() {
        return R.string.world_podcasts;
    }

    @Override
    protected int hint() {
        return R.string.tend_find_podcast;
    }

    @Override
    protected int[] tabLabels() {
        return new int[] {R.string.find_results, R.string.find_trending, R.string.find_topics};
    }

    @Override
    protected int actionLabel() {
        return R.string.find_follow;
    }

    @Override
    protected int doneLabel() {
        return R.string.find_following;
    }

    @Override
    protected int footer() {
        return R.string.find_paste_feed;
    }

    @Override
    protected boolean footerIsLink() {
        return true;
    }

    @Override
    protected int rowLayout() {
        return R.layout.find_podcast_row;
    }

    // Topics ---------------------------------------------------------------------------------------------

    @Override
    protected void select(int newTab, String text) {
        super.select(newTab, topic != null ? topic : text);
    }

    @Override
    protected void onChoice(Result result) {
        TendRows.open(this, forTopic(result.title, (Integer) result.payload));
    }

    @Override
    protected List<Result> fetch(int tab, String query) throws Exception {
        Context app = requireContext().getApplicationContext();
        if (tab == TAB_TOPICS && topic == null) {
            return topics(app);
        }
        if (tab == TAB_TOPICS && topicPosition == PICKS) {
            return picks(app);
        }
        List<PodcastSearchResult> found = Collections.emptyList();
        if (tab == TAB_TRENDING) {
            found = new ItunesTopListLoader(app).loadToplist(country(app), TRENDING, Collections.emptyList());
        } else if (tab == TAB_TOPICS) {
            try {
                found = new ItunesTopListLoader(app).loadTopic(country(app), Topics.appleNumber(topicPosition));
            } catch (Exception e) {
                Log.e(TAG, "No chart for " + topic + ", searching for the word", e);
            }
        }
        if (tab != TAB_TRENDING && found.isEmpty()) {
            found = new ItunesPodcastSearcher().search(topic != null ? topic : query).blockingGet();
        }
        Set<String> urls = Follow.subscribedUrls();
        Set<String> titles = Follow.subscribedTitles();
        List<Result> results = new ArrayList<>();
        for (PodcastSearchResult podcast : found) {
            results.add(result(podcast, urls, titles));
        }
        return results;
    }

    private static String country(Context app) {
        SharedPreferences prefs = app.getSharedPreferences(ItunesTopListLoader.PREFS, Context.MODE_PRIVATE);
        return prefs.getString(ItunesTopListLoader.PREF_KEY_COUNTRY_CODE, Locale.getDefault().getCountry());
    }

    private static Result result(PodcastSearchResult podcast, Set<String> urls, Set<String> titles) {
        Result result = new Result();
        result.title = podcast.title;
        result.meta = podcast.author != null ? podcast.author : "";
        result.description = podcast.description != null ? podcast.description.trim() : "";
        result.artUrl = podcast.imageUrl;
        result.payload = podcast;
        result.done = (podcast.feedUrl != null && urls.contains(podcast.feedUrl))
                || (podcast.title != null && titles.contains(podcast.title.trim()));
        return result;
    }

    private static List<Result> topics(Context app) {
        List<Result> results = new ArrayList<>();
        if (inEnglish(app)) {
            results.add(choice(app.getString(R.string.find_picks), PICKS));
        }
        String[] names = app.getResources().getStringArray(R.array.find_podcast_categories);
        for (int i = 0; i < names.length; i++) {
            results.add(choice(names[i], i));
        }
        return results;
    }

    private static Result choice(String title, int position) {
        Result result = new Result();
        result.title = title;
        result.choice = true;
        result.payload = position;
        return result;
    }

    /** Matt's picks are in his own words, so they only show while Zennor's own words are English. */
    private static boolean inEnglish(Context app) {
        Configuration english = new Configuration(app.getResources().getConfiguration());
        english.setLocale(Locale.ENGLISH);
        return app.createConfigurationContext(english).getString(R.string.find_topics)
                .equals(app.getString(R.string.find_topics));
    }

    /** In his order and words; the address and artwork come from Apple. One Apple doesn't know is left out. */
    private static List<Result> picks(Context app) throws Exception {
        Map<Long, PodcastSearchResult> found = new ItunesPodcastSearcher().lookup(MattsPicks.appleNumbers());
        String[] names = app.getResources().getStringArray(R.array.find_picks_names);
        String[] descriptions = app.getResources().getStringArray(R.array.find_picks_descriptions);
        String[] tips = app.getResources().getStringArray(R.array.find_picks_tips);
        Set<String> urls = Follow.subscribedUrls();
        Set<String> titles = Follow.subscribedTitles();
        List<Result> results = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            PodcastSearchResult podcast = found.get(MattsPicks.all().get(i).getAppleNumber());
            if (podcast == null) {
                Log.e(TAG, "Apple has no feed for " + names[i]);
                continue;
            }
            Result result = result(podcast, urls, titles);
            result.title = names[i];
            result.description = descriptions[i];
            result.tip = app.getString(R.string.find_pick_tip, tips[i]);
            result.pick = i;
            results.add(result);
        }
        return results;
    }

    // Rows -----------------------------------------------------------------------------------------------

    @Override
    protected void bindMore(View view, Result result) {
        TextView description = view.findViewById(R.id.resultDescription);
        description.setText(result.description.replaceAll("\\s+", " "));
        description.setVisibility(result.open || result.description.isEmpty() ? View.GONE : View.VISIBLE);
        view.findViewById(R.id.resultOpen).setVisibility(result.open ? View.VISIBLE : View.GONE);
        TextView full = view.findViewById(R.id.resultFull);
        full.setText(result.description);
        full.setVisibility(result.description.isEmpty() ? View.GONE : View.VISIBLE);
        TextView tip = view.findViewById(R.id.resultTip);
        tip.setText(result.tip);
        tip.setVisibility(result.tip == null ? View.GONE : View.VISIBLE);
        view.findViewById(R.id.resultPreview).setOnClickListener(v -> preview(result));
        View start = view.findViewById(R.id.resultStart);
        start.setVisibility(result.done && result.pick >= 0
                && MattsPicks.all().get(result.pick).getStart() == MattsPicks.Start.MANUAL ? View.VISIBLE : View.GONE);
        start.setOnClickListener(v -> openEpisodes(result));
        CheckBox tick = view.findViewById(R.id.resultTick);
        tick.setOnCheckedChangeListener(null);
        tick.setVisibility(result.choice || result.done ? View.GONE : View.VISIBLE);
        tick.setChecked(result.ticked);
        tick.setContentDescription(result.title);
        tick.setOnCheckedChangeListener((button, checked) -> {
            result.ticked = checked;
            onResultsChanged();
        });
    }

    @Override
    protected void open(Result result) {
        result.open = !result.open;
        redraw();
    }

    private void preview(Result result) {
        PodcastSearchResult podcast = (PodcastSearchResult) result.payload;
        if (podcast.feedUrl != null) {
            startActivity(new OnlineFeedviewActivityStarter(requireContext(), podcast.feedUrl).getIntent());
        }
    }

    private void openEpisodes(Result result) {
        PodcastSearchResult podcast = (PodcastSearchResult) result.payload;
        disposables.add(Single.fromCallable(() -> {
            long byTitle = 0;
            for (Feed feed : DBReader.getFeedList()) {
                if (feed.getState() != Feed.STATE_SUBSCRIBED) {
                    continue;
                }
                if (podcast.feedUrl != null && podcast.feedUrl.equals(feed.getDownloadUrl())) {
                    return feed.getId();
                }
                if (podcast.title != null && feed.getTitle() != null
                        && podcast.title.trim().equals(feed.getTitle().trim())) {
                    byTitle = feed.getId();
                }
            }
            return byTitle;
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(feedId -> {
                    if (feedId != 0) {
                        TendRows.open(this, FeedItemlistFragment.newInstance(feedId));
                    }
                }, error -> Log.e(TAG, Log.getStackTraceString(error))));
    }

    // Following ------------------------------------------------------------------------------------------

    private List<Result> ticked() {
        List<Result> ticked = new ArrayList<>();
        for (Result result : results) {
            if (result.ticked && !result.done) {
                ticked.add(result);
            }
        }
        return ticked;
    }

    @Override
    protected void onResultsChanged() {
        if (follow == null) {
            return;
        }
        int count = ticked().size();
        follow.setText(getResources().getQuantityString(R.plurals.find_follow_shows, count, count));
        follow.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
        footerView.setVisibility(count > 0 ? View.GONE : View.VISIBLE);
    }

    private void followTicked() {
        Context app = requireContext().getApplicationContext();
        List<Result> chosen = ticked();
        List<FollowFlow.Show> shows = new ArrayList<>();
        for (Result result : chosen) {
            PodcastSearchResult podcast = (PodcastSearchResult) result.payload;
            shows.add(new FollowFlow.Show(podcast.feedUrl, podcast.title, podcast.imageUrl,
                    result.pick >= 0 ? MattsPicks.all().get(result.pick) : null));
        }
        if (shows.isEmpty()) {
            return;
        }
        String category = topic != null && topicPosition != PICKS ? topic : null;
        FollowFlow.follow(this, shows, followed -> {
            List<String> failed = new ArrayList<>();
            for (int i = 0; i < chosen.size(); i++) {
                chosen.get(i).ticked = false;
                chosen.get(i).done = shows.get(i).followed;
                if (!shows.get(i).followed) {
                    failed.add(chosen.get(i).title);
                }
            }
            if (getView() != null) {
                redraw();
            }
            if (!failed.isEmpty()) {
                Toast.makeText(app, app.getString(R.string.follow_failed,
                        TextUtils.join(app.getString(R.string.list_separator), failed)), Toast.LENGTH_LONG).show();
            }
            FollowFlow.box(app, this, followed, category);
        }, error -> Toast.makeText(app, R.string.find_error, Toast.LENGTH_LONG).show());
    }

    /** Not used: podcasts are ticked, then followed together. */
    @Override
    protected void act(Result result, Runnable onDone) {
    }

    @Override
    protected void onFooter() {
        View view = LayoutInflater.from(requireContext()).inflate(R.layout.radio_add_link_dialog, null);
        EditText url = view.findViewById(R.id.link_url);
        url.setHint(R.string.find_feed_link_hint);
        view.findViewById(R.id.link_name).setVisibility(View.GONE);
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.find_paste_feed)
                .setView(view)
                .setPositiveButton(R.string.find_open, (dialog, which) -> {
                    String link = url.getText().toString().trim();
                    if (!link.isEmpty()) {
                        startActivity(new OnlineFeedviewActivityStarter(requireContext(), link).getIntent());
                    }
                })
                .setNegativeButton(R.string.yonder_button_cancel, null)
                .show();
    }
}
