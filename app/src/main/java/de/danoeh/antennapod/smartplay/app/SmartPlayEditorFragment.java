package de.danoeh.antennapod.smartplay.app;

import android.annotation.SuppressLint;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.Nullable;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.smartplay.EpisodeSource;
import de.danoeh.antennapod.smartplay.Exclusions;
import de.danoeh.antennapod.smartplay.SmartPlayDefinition;
import de.danoeh.antennapod.smartplay.SmartPlayRule;
import de.danoeh.antennapod.smartplay.schedule.ActiveHours;
import de.danoeh.antennapod.storage.database.DBReader;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import de.danoeh.antennapod.ui.common.ThemeSwitcher;

public class SmartPlayEditorFragment extends Fragment {
    private static final String TAG = "SmartPlayEditor";
    private static final String ARG_ID = "smartPlayId";
    private static final int MAX_COUNT = 20;
    private static final int MAX_PER_SHOW = 10;
    static final String DRAFT_PREFS = "SmartPlayDrafts";
    private static final SmartPlayRule.Order[] ORDERS = {
        SmartPlayRule.Order.LATEST, SmartPlayRule.Order.OLDEST, SmartPlayRule.Order.RANDOM
    };
    private static final SmartPlayDefinition.PriorityOrder[] PRIORITY_ORDERS = {
        SmartPlayDefinition.PriorityOrder.OLDEST_FIRST, SmartPlayDefinition.PriorityOrder.LATEST_FIRST
    };

    private final List<RuleDraft> rules = new ArrayList<>();
    private final List<PriorityDraft> priorities = new ArrayList<>();
    private final List<SourceOption> sourceOptions = new ArrayList<>();
    private final List<Feed> feeds = new ArrayList<>();
    private final Map<Long, String> allFeedTitles = new HashMap<>();
    private final List<String> allCategories = new ArrayList<>();
    private final Set<Long> bookIds = new HashSet<>();
    private final Set<Long> notInAllIds = new HashSet<>();
    private final Set<Long> fileIds = new HashSet<>();
    private final List<String> mixedInNames = new ArrayList<>();
    private final List<String> otherNames = new ArrayList<>();
    private final List<ActiveHours.Window> otherWindows = new ArrayList<>();
    private final CompositeDisposable disposables = new CompositeDisposable();

    private long smartPlayId;
    private EditText nameView;
    private TextView saveButton;
    private boolean keyboardUp = false;
    private long ignoreSaveUntil = 0;
    private TextView coverageWarning;
    private ChipGroup neverTags;
    private TextView hoursSummary;
    private Exclusions neverInclude = Exclusions.none();
    private String savedSnapshot = "";
    private OnBackPressedCallback backCallback;
    private ChipGroup priorityContainer;
    private RulesAdapter rulesAdapter;
    private ItemTouchHelper touchHelper;
    private boolean loaded = false;
    private MaterialSwitch hoursSwitch;
    private View hoursDetails;
    private ChipGroup hoursDays;
    private Button hoursFrom;
    private Button hoursTo;
    private TextView hoursOverlap;
    private int hoursDayBits;
    private int hoursFromMinute = 6 * 60;
    private int hoursToMinute = 12 * 60;

    private static final class RuleDraft {
        SmartPlayRule.Order order = SmartPlayRule.Order.LATEST;
        int count = 1;
        EpisodeSource source = EpisodeSource.allFeeds();
        Exclusions exclusions = Exclusions.none();
        int maxPerShow = 0;
    }

    private interface ExclusionsCallback {
        void onChosen(Exclusions exclusions);
    }

    private static final class PriorityDraft {
        long feedId;
        SmartPlayDefinition.PriorityOrder order = SmartPlayDefinition.PriorityOrder.OLDEST_FIRST;
    }

    private static final class SourceOption {
        final String label;
        final EpisodeSource source;

        SourceOption(String label, EpisodeSource source) {
            this.label = label;
            this.source = source;
        }

        boolean matches(EpisodeSource other) {
            if (source == null || other.getType() != source.getType()) {
                return false;
            }
            switch (source.getType()) {
                case FEED:
                    return other.getFeedId() == source.getFeedId();
                case CATEGORY:
                    return source.getCategory().equals(other.getCategory());
                default:
                    return true;
            }
        }
    }

    private static final class LoadResult {
        SmartPlayStore.StoredSmartPlay stored;
        List<Feed> feeds;
        Map<Long, String> allTitles;
        Set<Long> books;
        Set<Long> recordings;
        List<String> mixedIn;
        ActiveHours.Window hours;
        List<String> otherNames;
        List<ActiveHours.Window> otherWindows;
    }

    public static SmartPlayEditorFragment newInstance(long smartPlayId) {
        SmartPlayEditorFragment fragment = new SmartPlayEditorFragment();
        Bundle args = new Bundle();
        args.putLong(ARG_ID, smartPlayId);
        fragment.setArguments(args);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        inflater = ThemeSwitcher.sheetInflater(this, inflater); // 1.0.21: in the colours of the world it's opened in
        smartPlayId = getArguments() != null ? getArguments().getLong(ARG_ID, -1) : -1;
        View root = inflater.inflate(R.layout.smartplay_editor_fragment, container, false);
        saveButton = root.findViewById(R.id.smartplay_save_button);
        saveButton.setOnClickListener(v -> {
            if (isNaming()) {
                hideKeyboard();
            } else if (SystemClock.uptimeMillis() >= ignoreSaveUntil) {
                save();
            }
        });
        root.findViewById(R.id.smartplay_cancel_button).setOnClickListener(v -> handleExit());

        nameView = root.findViewById(R.id.smartplay_name);
        nameView.setOnFocusChangeListener((v, hasFocus) -> updateSaveButton());
        nameView.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                hideKeyboard();
                return true;
            }
            return false;
        });
        root.findViewById(R.id.smartplay_scroll).setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_MOVE && nameView.hasFocus()) {
                hideKeyboard();
            }
            return false;
        });
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            int ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            keyboardUp = insets.isVisible(WindowInsetsCompat.Type.ime());
            updateSaveButton();
            // 1.0.33: MainActivity already takes off what's below the page, for every page.
            v.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime));
            return WindowInsetsCompat.CONSUMED;
        });
        coverageWarning = root.findViewById(R.id.smartplay_coverage_warning);
        neverTags = root.findViewById(R.id.smartplay_never_tags);
        priorityContainer = root.findViewById(R.id.smartplay_priority_container);
        hoursSummary = root.findViewById(R.id.smartplay_hours_summary);
        View hoursEditor = root.findViewById(R.id.smartplay_hours_editor);
        hoursSummary.setOnClickListener(v -> hoursEditor.setVisibility(
                hoursEditor.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));

        RecyclerView rulesView = root.findViewById(R.id.smartplay_rules);
        rulesView.setLayoutManager(new LinearLayoutManager(getContext()));
        rulesAdapter = new RulesAdapter();
        rulesView.setAdapter(rulesAdapter);
        touchHelper = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
            @Override
            public boolean onMove(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder from,
                                  @NonNull RecyclerView.ViewHolder to) {
                int fromPosition = from.getBindingAdapterPosition();
                int toPosition = to.getBindingAdapterPosition();
                if (fromPosition < 0 || toPosition < 0) {
                    return false;
                }
                Collections.swap(rules, fromPosition, toPosition);
                rulesAdapter.notifyItemMoved(fromPosition, toPosition);
                updateCoverageWarning();
                return true;
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
            }

            @SuppressLint("NotifyDataSetChanged")
            @Override
            public void clearView(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
                super.clearView(recyclerView, viewHolder);
                rulesAdapter.notifyDataSetChanged();
            }
        });
        touchHelper.attachToRecyclerView(rulesView);

        root.findViewById(R.id.smartplay_add_rule).setOnClickListener(v -> {
            rules.add(new RuleDraft());
            rulesAdapter.notifyItemInserted(rules.size() - 1);
            updateCoverageWarning();
        });
        setupHours(root);

        load();
        return root;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        backCallback = new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                handleExit();
            }
        };
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), backCallback);
    }

    @Override
    public void onPause() {
        super.onPause();
        if (isDirty()) {
            draftPrefs().edit()
                    .putString(draftKey() + "_name", nameView.getText().toString())
                    .putString(draftKey() + "_json", SmartPlayJson.toJson(buildDefinition("draft")))
                    .apply();
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        disposables.clear();
    }

    private SharedPreferences draftPrefs() {
        return requireContext().getSharedPreferences(DRAFT_PREFS, Context.MODE_PRIVATE);
    }

    private String draftKey() {
        return smartPlayId >= 0 ? "draft_" + smartPlayId : "draft_new";
    }

    private void clearDraft() {
        draftPrefs().edit().remove(draftKey() + "_name").remove(draftKey() + "_json").apply();
    }

    private String snapshot() {
        return nameView.getText().toString().trim() + "\n" + SmartPlayJson.toJson(buildDefinition("snapshot"))
                + "\n" + hoursKey();
    }

    private boolean isDirty() {
        return loaded && nameView != null && !snapshot().equals(savedSnapshot);
    }

    private boolean isNaming() {
        return keyboardUp && nameView != null && nameView.hasFocus();
    }

    private void updateSaveButton() {
        if (saveButton == null) {
            return;
        }
        boolean naming = isNaming();
        String label = getString(naming ? R.string.yonder_button_done : R.string.smartplay_save_lower);
        if (!label.contentEquals(saveButton.getText())) {
            saveButton.setText(label);
            if (!naming) {
                ignoreSaveUntil = SystemClock.uptimeMillis() + 500;
            }
        }
    }

    private void hideKeyboard() {
        if (nameView == null) {
            return;
        }
        InputMethodManager imm = (InputMethodManager) nameView.getContext()
                .getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(nameView.getWindowToken(), 0);
        }
        nameView.clearFocus();
    }

    private void handleExit() {
        hideKeyboard();
        if (!isDirty()) {
            clearDraft();
            leave();
            return;
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.smartplay_unsaved_title)
                .setMessage(R.string.smartplay_unsaved_message)
                .setPositiveButton(R.string.yonder_button_save, (dialog, which) -> save())
                .setNegativeButton(R.string.smartplay_discard, (dialog, which) -> {
                    clearDraft();
                    leave();
                })
                .setNeutralButton(R.string.smartplay_keep_editing, null)
                .show();
    }

    private void setupHours(View root) {
        hoursSwitch = root.findViewById(R.id.smartplay_hours_switch);
        hoursDetails = root.findViewById(R.id.smartplay_hours_details);
        hoursDays = root.findViewById(R.id.smartplay_hours_days);
        hoursFrom = root.findViewById(R.id.smartplay_hours_from);
        hoursTo = root.findViewById(R.id.smartplay_hours_to);
        hoursOverlap = root.findViewById(R.id.smartplay_hours_overlap);
        for (int day = Calendar.MONDAY; day <= Calendar.FRIDAY; day++) {
            hoursDayBits |= ActiveHours.dayBit(day);
        }
        for (int day : ScheduleText.DAYS_FROM_MONDAY) {
            Chip chip = new Chip(requireContext());
            chip.setCheckable(true);
            chip.setText(ScheduleText.shortDay(day));
            chip.setTag(day);
            int bit = ActiveHours.dayBit(day);
            chip.setOnCheckedChangeListener((button, checked) -> {
                hoursDayBits = checked ? hoursDayBits | bit : hoursDayBits & ~bit;
                showHours();
            });
            hoursDays.addView(chip);
        }
        hoursSwitch.setOnCheckedChangeListener((button, checked) -> showHours());
        hoursFrom.setOnClickListener(v -> TimePickerLook.show(new TimePickerDialog(requireContext(),
                (picker, hour, minute) -> {
            hoursFromMinute = hour * 60 + minute;
            showHours();
        }, hoursFromMinute / 60, hoursFromMinute % 60, DateFormat.is24HourFormat(requireContext()))));
        hoursTo.setOnClickListener(v -> TimePickerLook.show(new TimePickerDialog(requireContext(),
                (picker, hour, minute) -> {
            hoursToMinute = hour * 60 + minute;
            showHours();
        }, hoursToMinute / 60, hoursToMinute % 60, DateFormat.is24HourFormat(requireContext()))));
    }

    private void applyHours(ActiveHours.Window window) {
        if (window != null) {
            hoursDayBits = window.getDays();
            hoursFromMinute = window.getFromMinute();
            hoursToMinute = window.getToMinute();
        }
        int bits = hoursDayBits;
        for (int i = 0; i < hoursDays.getChildCount(); i++) {
            Chip chip = (Chip) hoursDays.getChildAt(i);
            chip.setChecked((bits & ActiveHours.dayBit((Integer) chip.getTag())) != 0);
        }
        hoursDayBits = bits;
        hoursSwitch.setChecked(window != null);
        showHours();
    }

    private ActiveHours.Window hoursWindow() {
        return hoursSwitch != null && hoursSwitch.isChecked()
                ? new ActiveHours.Window(hoursDayBits, hoursFromMinute, hoursToMinute) : null;
    }

    private String hoursKey() {
        ActiveHours.Window window = hoursWindow();
        return window == null ? "off" : window.getDays() + "," + window.getFromMinute() + "," + window.getToMinute();
    }

    private void showHours() {
        if (hoursSwitch == null) {
            return;
        }
        hoursDetails.setVisibility(hoursSwitch.isChecked() ? View.VISIBLE : View.GONE);
        hoursFrom.setText(getString(R.string.smartplay_hours_from,
                ScheduleText.time(requireContext(), hoursFromMinute / 60, hoursFromMinute % 60)));
        hoursTo.setText(getString(R.string.smartplay_hours_to,
                ScheduleText.time(requireContext(), hoursToMinute / 60, hoursToMinute % 60)));
        ActiveHours.Window window = hoursWindow();
        List<String> overlapping = new ArrayList<>();
        for (int i = 0; i < otherWindows.size(); i++) {
            if (ActiveHours.overlap(window, otherWindows.get(i))) {
                overlapping.add(otherNames.get(i));
            }
        }
        hoursOverlap.setText(getString(R.string.smartplay_hours_overlap,
                TextUtils.join(getString(R.string.list_separator), overlapping)));
        hoursOverlap.setVisibility(overlapping.isEmpty() ? View.GONE : View.VISIBLE);
        showHoursSummary();
    }

    private void leave() {
        hideKeyboard();
        if (backCallback != null) {
            backCallback.setEnabled(false);
        }
        if (isAdded()) {
            getParentFragmentManager().popBackStack();
        }
    }

    private SmartPlayDefinition buildDefinition(String name) {
        SmartPlayDefinition.Builder builder = SmartPlayDefinition.builder(name);
        builder.neverInclude(neverInclude);
        for (PriorityDraft draft : priorities) {
            builder.priorityFeed(draft.feedId, draft.order);
        }
        for (RuleDraft draft : rules) {
            builder.rule(SmartPlayRule.builder().order(draft.order).count(draft.count).source(draft.source)
                    .exclusions(draft.exclusions).maxPerShow(draft.maxPerShow).build());
        }
        return builder.build();
    }

    private void load() {
        disposables.add(Observable.fromCallable(() -> {
            LoadResult result = new LoadResult();
            result.stored = smartPlayId >= 0 ? SmartPlayStore.getInstance(requireContext()).get(smartPlayId) : null;
            List<Feed> subscribed = new ArrayList<>();
            // Shows deleted since 0.9.34 keep their name here, so rules still say "⚠ name (no longer subscribed)".
            result.allTitles = new HashMap<>(DeletedShows.titles(requireContext()));
            for (Feed feed : DBReader.getFeedList()) {
                result.allTitles.put(feed.getId(), title(feed));
                if (feed.getState() == Feed.STATE_SUBSCRIBED) {
                    subscribed.add(feed);
                }
            }
            result.recordings = new HashSet<>();
            result.mixedIn = new ArrayList<>();
            Map<Long, Set<Long>> playsIn = Recordings.playsInByFeed(requireContext());
            for (Feed feed : subscribed) {
                if (LocalFolders.isAddedFiles(feed) || FilesOrder.isFolder(feed)) {
                    result.recordings.add(feed.getId()); // 1.0.24: All podcasts never picks them
                } else if (Recordings.isRecordingsFeed(feed)) {
                    result.recordings.add(feed.getId());
                    Set<Long> chosen = playsIn.get(feed.getId());
                    if (smartPlayId >= 0 && chosen != null && chosen.contains(smartPlayId)) {
                        result.mixedIn.add(title(feed));
                    }
                }
            }
            Collections.sort(result.mixedIn, String.CASE_INSENSITIVE_ORDER);
            result.hours = smartPlayId >= 0 ? SmartPlayHours.get(requireContext(), smartPlayId) : null;
            result.otherNames = new ArrayList<>();
            result.otherWindows = new ArrayList<>();
            for (SmartPlayStore.StoredSmartPlay other : SmartPlayStore.getInstance(requireContext()).getAll()) {
                ActiveHours.Window window = SmartPlayHours.get(requireContext(), other.getId());
                if (other.getId() != smartPlayId && window != null) {
                    result.otherNames.add(other.getDefinition().getName());
                    result.otherWindows.add(window);
                }
            }
            Collections.sort(subscribed, (a, b) -> title(a).compareToIgnoreCase(title(b)));
            result.feeds = subscribed;
            result.books = Books.bookIds(requireContext());
            return result;
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(this::onLoaded, error -> Log.e(TAG, Log.getStackTraceString(error))));
    }

    @SuppressLint("NotifyDataSetChanged")
    private void onLoaded(LoadResult result) {
        feeds.clear();
        feeds.addAll(result.feeds);
        allFeedTitles.clear();
        allFeedTitles.putAll(result.allTitles);
        bookIds.clear();
        bookIds.addAll(result.books);
        notInAllIds.clear();
        notInAllIds.addAll(result.books);
        notInAllIds.addAll(result.recordings);
        fileIds.clear();
        for (Feed feed : feeds) {
            if (feed.isLocalFeed() && !Recordings.isRecordingsFeed(feed)) {
                fileIds.add(feed.getId());
            }
        }
        mixedInNames.clear();
        mixedInNames.addAll(result.mixedIn);
        otherNames.clear();
        otherNames.addAll(result.otherNames);
        otherWindows.clear();
        otherWindows.addAll(result.otherWindows);
        applyHours(result.hours);
        sourceOptions.clear();
        sourceOptions.add(new SourceOption(getString(R.string.smartplay_source_all), EpisodeSource.allFeeds()));
        sourceOptions.add(new SourceOption(getString(R.string.smartplay_source_except_option), null));
        Map<String, Integer> categoryCounts = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Feed feed : feeds) {
            for (String category : CategoryChips.categoriesOf(feed)) {
                Integer count = categoryCounts.get(category);
                categoryCounts.put(category, count == null ? 1 : count + 1);
            }
        }
        allCategories.clear();
        allCategories.addAll(categoryCounts.keySet());
        for (Map.Entry<String, Integer> entry : categoryCounts.entrySet()) {
            EpisodeSource category = EpisodeSource.category(entry.getKey());
            int plural = isBookSource(category) ? R.plurals.smartplay_book_category_option
                    : R.plurals.smartplay_category_option;
            sourceOptions.add(new SourceOption(getResources().getQuantityString(plural,
                    entry.getValue(), entry.getKey(), entry.getValue()), category));
        }
        for (Feed feed : feeds) {
            sourceOptions.add(new SourceOption(title(feed), EpisodeSource.feed(feed.getId())));
        }

        if (result.stored != null) {
            applyDefinition(result.stored.getDefinition().getName(), result.stored.getDefinition());
        } else {
            rules.clear();
            priorities.clear();
            neverInclude = Exclusions.none();
            nameView.setText(R.string.smartplay_new_name);
            rules.add(new RuleDraft());
            refreshAll();
        }
        loaded = true;
        savedSnapshot = snapshot();
        showHoursSummary();
        offerDraft();
    }

    private void applyDefinition(String name, SmartPlayDefinition definition) {
        rules.clear();
        priorities.clear();
        nameView.setText(name);
        neverInclude = definition.getNeverInclude();
        for (SmartPlayRule rule : definition.getRules()) {
            RuleDraft draft = new RuleDraft();
            draft.order = rule.getOrder();
            draft.count = rule.getCount();
            draft.source = rule.getSource();
            draft.exclusions = rule.getExclusions();
            draft.maxPerShow = Math.min(rule.getMaxPerShow(), MAX_PER_SHOW);
            if (isBookSource(draft.source)) {
                draft.order = SmartPlayRule.Order.NEXT_CHAPTER;
            } else if (draft.order == SmartPlayRule.Order.NEXT_CHAPTER) {
                draft.order = SmartPlayRule.Order.LATEST;
            }
            rules.add(draft);
            ensureSourceOption(rule.getSource());
        }
        for (SmartPlayDefinition.PriorityFeed feed : definition.getPriorityFeeds()) {
            PriorityDraft draft = new PriorityDraft();
            draft.feedId = feed.getFeedId();
            draft.order = feed.getOrder();
            priorities.add(draft);
        }
        refreshAll();
    }

    @SuppressLint("NotifyDataSetChanged")
    private void refreshAll() {
        rulesAdapter.notifyDataSetChanged();
        showPriorities();
        showNeverInclude();
        updateCoverageWarning();
        showHoursSummary();
    }

    private void offerDraft() {
        SharedPreferences prefs = draftPrefs();
        String draftName = prefs.getString(draftKey() + "_name", null);
        String draftJson = prefs.getString(draftKey() + "_json", null);
        if (draftName == null || draftJson == null) {
            return;
        }
        SmartPlayDefinition draft = SmartPlayJson.fromJson(draftName, draftJson);
        String draftSnapshot = draftName.trim() + "\n" + SmartPlayJson.toJson(SmartPlayJson.fromJson("snapshot",
                draftJson));
        if (draftSnapshot.equals(snapshot())) {
            clearDraft();
            return;
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.smartplay_draft_title)
                .setMessage(R.string.smartplay_draft_message)
                .setPositiveButton(R.string.smartplay_restore_draft, (dialog, which) ->
                        applyDefinition(draftName, draft))
                .setNegativeButton(R.string.smartplay_discard, (dialog, which) -> clearDraft())
                .setCancelable(false)
                .show();
    }

    private void showNeverInclude() {
        if (neverTags == null) {
            return;
        }
        neverTags.removeAllViews();
        List<String> names = exclusionList(neverInclude);
        if (names.isEmpty()) {
            names.add(getString(R.string.smartplay_never_nothing));
        }
        for (String name : names) {
            neverTags.addView(tag(name, v -> pickNeverInclude(
                    chosen -> {
                        neverInclude = chosen;
                        showNeverInclude();
                        updateCoverageWarning();
                    })));
        }
    }

    private Chip tag(String text, View.OnClickListener onClick) {
        Chip chip = new Chip(requireContext());
        chip.setText(text);
        chip.setTypeface(ResourcesCompat.getFont(requireContext(), R.font.bricolage_extrabold));
        chip.setTextSize(16);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setOnClickListener(onClick);
        return chip;
    }

    private String exclusionNames(Exclusions exclusions) {
        return TextUtils.join(getString(R.string.list_separator), exclusionList(exclusions));
    }

    private List<String> exclusionList(Exclusions exclusions) {
        List<String> names = new ArrayList<>();
        for (String category : allCategories) {
            if (exclusions.getCategories().contains(category)) {
                names.add(category);
            }
        }
        for (String category : exclusions.getCategories()) {
            if (!names.contains(category)) {
                names.add(category);
            }
        }
        for (long feedId : exclusions.getFeedIds()) {
            names.add(feedTitle(feedId));
        }
        return names;
    }

    private String sourceShortName(EpisodeSource source) {
        switch (source.getType()) {
            case FEED:
                return feedTitle(source.getFeedId());
            case CATEGORY:
                return source.getCategory();
            default:
                return getString(R.string.smartplay_source_all);
        }
    }

    private String exceptLabel(RuleDraft draft) {
        SmartPlayRule rule = SmartPlayRule.builder().source(draft.source).exclusions(draft.exclusions).build();
        int shows = 0;
        for (Feed feed : feeds) {
            if (rule.coversFeed(feed.getId(), new HashSet<>(CategoryChips.categoriesOf(feed)),
                    notInAllIds.contains(feed.getId()))) {
                shows++;
            }
        }
        String showCount = getResources().getQuantityString(R.plurals.smartplay_show_count, shows, shows);
        if (draft.exclusions.isEmpty()) {
            return getString(R.string.smartplay_except_add, showCount);
        }
        return getString(R.string.smartplay_except_summary,
                exclusionNames(draft.exclusions), showCount);
    }

    private void pickNeverInclude(ExclusionsCallback callback) {
        List<Long> feedIds = new ArrayList<>();
        for (Feed feed : feeds) {
            feedIds.add(feed.getId());
        }
        pickExclusions(R.string.smartplay_never_header, neverInclude, new ArrayList<>(allCategories), feedIds,
                callback);
    }

    /**
     * 1.0.29: a rule for a category offers only that category's shows; any other rule offers everything.
     * Whatever is already left out is always offered too, so it can be put back.
     */
    private void pickRuleExclusions(EpisodeSource source, Exclusions current, ExclusionsCallback callback) {
        boolean oneCategory = source.getType() == EpisodeSource.Type.CATEGORY;
        List<String> categories = new ArrayList<>();
        for (String category : allCategories) {
            if (!oneCategory || current.getCategories().contains(category)) {
                categories.add(category);
            }
        }
        for (String category : current.getCategories()) {
            if (!categories.contains(category)) {
                categories.add(category);
            }
        }
        List<Long> feedIds = new ArrayList<>();
        for (Feed feed : feeds) {
            if (!oneCategory || current.getFeedIds().contains(feed.getId())
                    || source.coversFeed(feed.getId(), new HashSet<>(CategoryChips.categoriesOf(feed)))) {
                feedIds.add(feed.getId());
            }
        }
        for (long feedId : current.getFeedIds()) {
            if (!feedIds.contains(feedId)) {
                feedIds.add(feedId);
            }
        }
        pickExclusions(R.string.smartplay_except_title, current, categories, feedIds, callback);
    }

    /** 1.0.29: when a rule's choice changes, what was left out stays left out only if the new choice has it too. */
    private Exclusions stillLeftOut(EpisodeSource source, Exclusions current) {
        if (source.getType() == EpisodeSource.Type.ALL_FEEDS) {
            return current;
        }
        if (source.getType() == EpisodeSource.Type.FEED) {
            return Exclusions.none();
        }
        Set<String> categories = new HashSet<>();
        List<Long> feedIds = new ArrayList<>();
        for (Feed feed : feeds) {
            Set<String> feedCategories = new HashSet<>(CategoryChips.categoriesOf(feed));
            if (!source.coversFeed(feed.getId(), feedCategories)) {
                continue;
            }
            if (current.getFeedIds().contains(feed.getId())) {
                feedIds.add(feed.getId());
            }
            feedCategories.retainAll(current.getCategories());
            categories.addAll(feedCategories);
        }
        categories.remove(source.getCategory());
        return new Exclusions(categories, feedIds);
    }

    private void pickExclusions(int title, Exclusions current, List<String> offeredCategories,
                                List<Long> offeredFeeds, ExclusionsCallback callback) {
        if (!loaded) {
            return;
        }
        List<String> labels = new ArrayList<>();
        List<Boolean> checkedList = new ArrayList<>();
        for (String category : offeredCategories) {
            labels.add(category);
            checkedList.add(current.getCategories().contains(category));
        }
        for (long feedId : offeredFeeds) {
            labels.add(feedTitle(feedId));
            checkedList.add(current.getFeedIds().contains(feedId));
        }
        boolean[] checked = new boolean[checkedList.size()];
        for (int i = 0; i < checked.length; i++) {
            checked[i] = checkedList.get(i);
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(title)
                .setMultiChoiceItems(labels.toArray(new String[0]), checked,
                        (dialog, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton(R.string.yonder_button_ok, (dialog, which) -> {
                    List<String> categories = new ArrayList<>();
                    List<Long> feedIds = new ArrayList<>();
                    for (int i = 0; i < checked.length; i++) {
                        if (!checked[i]) {
                            continue;
                        }
                        if (i < offeredCategories.size()) {
                            categories.add(offeredCategories.get(i));
                        } else {
                            feedIds.add(offeredFeeds.get(i - offeredCategories.size()));
                        }
                    }
                    for (String category : current.getCategories()) {
                        if (!offeredCategories.contains(category)) {
                            categories.add(category);
                        }
                    }
                    for (long feedId : current.getFeedIds()) {
                        if (!offeredFeeds.contains(feedId)) {
                            feedIds.add(feedId);
                        }
                    }
                    callback.onChosen(new Exclusions(categories, feedIds));
                })
                .setNegativeButton(R.string.yonder_button_cancel, null)
                .show();
    }

    private void updateCoverageWarning() {
        if (!loaded || coverageWarning == null) {
            return;
        }
        boolean pointsAtUnsubscribed = false;
        for (RuleDraft draft : rules) {
            if (draft.source.getType() == EpisodeSource.Type.FEED && !isSubscribed(draft.source.getFeedId())) {
                pointsAtUnsubscribed = true;
            }
        }
        SmartPlayDefinition definition = buildDefinition("check");
        List<String> uncovered = new ArrayList<>();
        for (Feed feed : feeds) {
            if (notInAllIds.contains(feed.getId())) {
                continue;
            }
            if (!definition.coversFeed(feed.getId(), new HashSet<>(CategoryChips.categoriesOf(feed)))) {
                uncovered.add(title(feed));
            }
        }
        StringBuilder text = new StringBuilder();
        if (!uncovered.isEmpty()) {
            text.append(getResources().getQuantityString(R.plurals.smartplay_uncovered_shows,
                    uncovered.size(), uncovered.size(), TextUtils.join(getString(R.string.list_separator), uncovered)));
        }
        if (pointsAtUnsubscribed) {
            if (text.length() > 0) {
                text.append("\n");
            }
            text.append(getString(R.string.smartplay_rule_unsubscribed));
        }
        coverageWarning.setText(text.toString());
        coverageWarning.setVisibility(text.length() > 0 ? View.VISIBLE : View.GONE);
        showHoursSummary();
    }

    private void showHoursSummary() {
        if (hoursSummary == null) {
            return;
        }
        ActiveHours.Window window = hoursWindow();
        String active = window == null ? getString(R.string.smartplay_hours_always)
                : getString(R.string.smartplay_hours_active,
                        ScheduleText.time(requireContext(), window.getFromMinute() / 60, window.getFromMinute() % 60),
                        ScheduleText.time(requireContext(), window.getToMinute() / 60, window.getToMinute() % 60),
                        daysText(window.getDays()));
        int episodes = 0;
        for (RuleDraft draft : rules) {
            episodes += draft.count;
        }
        hoursSummary.setText(getString(R.string.smartplay_hours_and_size, active,
                getResources().getQuantityString(R.plurals.smartplay_makes_about, episodes, episodes)));
    }

    private String daysText(int bits) {
        int weekdays = 0;
        for (int day = Calendar.MONDAY; day <= Calendar.FRIDAY; day++) {
            weekdays |= ActiveHours.dayBit(day);
        }
        int weekend = ActiveHours.dayBit(Calendar.SATURDAY) | ActiveHours.dayBit(Calendar.SUNDAY);
        if (bits == (weekdays | weekend)) {
            return getString(R.string.smartplay_days_every);
        } else if (bits == weekdays) {
            return getString(R.string.smartplay_days_weekdays);
        } else if (bits == weekend) {
            return getString(R.string.smartplay_days_weekends);
        }
        List<String> names = new ArrayList<>();
        for (int day : ScheduleText.DAYS_FROM_MONDAY) {
            if ((bits & ActiveHours.dayBit(day)) != 0) {
                names.add(ScheduleText.shortDay(day));
            }
        }
        return getString(R.string.smartplay_days_list, TextUtils.join(" ", names));
    }

    private boolean isSubscribed(long feedId) {
        for (Feed feed : feeds) {
            if (feed.getId() == feedId) {
                return true;
            }
        }
        return false;
    }

    private void ensureSourceOption(EpisodeSource source) {
        for (SourceOption option : sourceOptions) {
            if (option.matches(source)) {
                return;
            }
        }
        String label;
        if (source.getType() == EpisodeSource.Type.CATEGORY) {
            label = getResources().getQuantityString(R.plurals.smartplay_category_option, 0,
                    source.getCategory(), 0);
        } else if (allFeedTitles.containsKey(source.getFeedId())) {
            label = getString(R.string.smartplay_unsubscribed_show, allFeedTitles.get(source.getFeedId()));
        } else {
            label = getString(R.string.smartplay_unknown_show);
        }
        sourceOptions.add(new SourceOption(label, source));
    }

    private int sourceIndex(EpisodeSource source) {
        for (int i = 0; i < sourceOptions.size(); i++) {
            if (sourceOptions.get(i).matches(source)) {
                return i;
            }
        }
        return 0;
    }

    private static String title(Feed feed) {
        String title = feed.getTitle();
        return title != null ? title : "";
    }

    private String feedTitle(long feedId) {
        for (Feed feed : feeds) {
            if (feed.getId() == feedId) {
                return title(feed);
            }
        }
        if (allFeedTitles.containsKey(feedId)) {
            return getString(R.string.smartplay_unsubscribed_show, allFeedTitles.get(feedId));
        }
        return getString(R.string.smartplay_unknown_show);
    }

    private static String stacked(int number) {
        String digits = String.valueOf(number);
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0) {
                text.append('\n');
            }
            text.append(digits.charAt(i));
        }
        return text.toString();
    }

    private ArrayAdapter<String> sourceAdapter(List<String> labels) {
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(requireContext(),
                R.layout.wildink_spinner_item, labels) {
            @NonNull
            @Override
            public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
                TextView view = (TextView) super.getView(position, convertView, parent);
                EpisodeSource source = sourceOptions.get(position).source;
                if (source != null && source.getType() != EpisodeSource.Type.ALL_FEEDS) {
                    view.setText(sourceShortName(source));
                }
                return view;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return adapter;
    }

    private ArrayAdapter<String> spinnerAdapter(List<String> labels) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(requireContext(),
                R.layout.wildink_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return adapter;
    }

    private List<String> orderLabels(boolean book) {
        List<String> labels = new ArrayList<>();
        if (book) {
            labels.add(getString(R.string.smartplay_order_next_chapter));
            return labels;
        }
        labels.add(getString(R.string.smartplay_order_latest));
        labels.add(getString(R.string.smartplay_order_oldest));
        labels.add(getString(R.string.smartplay_order_random));
        return labels;
    }

    private boolean isBookSource(EpisodeSource source) {
        switch (source.getType()) {
            case FEED:
                return bookIds.contains(source.getFeedId());
            case CATEGORY:
                if (Books.CATEGORY.equals(source.getCategory())) {
                    return true;
                }
                boolean any = false;
                for (Feed feed : feeds) {
                    if (CategoryChips.categoriesOf(feed).contains(source.getCategory())) {
                        if (!bookIds.contains(feed.getId())) {
                            return false;
                        }
                        any = true;
                    }
                }
                return any;
            default:
                return false;
        }
    }

    private void bindOrderAndCount(RuleHolder holder, RuleDraft draft) {
        boolean book = isBookSource(draft.source);
        if (book) {
            draft.order = SmartPlayRule.Order.NEXT_CHAPTER;
        } else if (draft.order == SmartPlayRule.Order.NEXT_CHAPTER) {
            draft.order = SmartPlayRule.Order.LATEST;
        }
        holder.order.setOnItemSelectedListener(null);
        holder.order.setAdapter(spinnerAdapter(orderLabels(book)));
        holder.order.setSelection(book ? 0 : draft.order.ordinal(), false);
        holder.order.setOnItemSelectedListener(new SimpleSelectionListener(selected -> {
            draft.order = isBookSource(draft.source) ? SmartPlayRule.Order.NEXT_CHAPTER : ORDERS[selected];
            bindOrderNote(holder, draft);
        }));
        bindOrderNote(holder, draft);

        holder.count.setOnItemSelectedListener(null);
        holder.count.setAdapter(spinnerAdapter(countLabels(book)));
        holder.count.setSelection(Math.min(draft.count, MAX_COUNT) - 1, false);
        holder.count.setOnItemSelectedListener(new SimpleSelectionListener(selected ->
                draft.count = selected + 1));

        boolean allFeeds = draft.source.getType() == EpisodeSource.Type.ALL_FEEDS;
        String note = getString(R.string.smartplay_books_not_in_all);
        if (!mixedInNames.isEmpty()) {
            note += " " + getString(R.string.smartplay_recordings_chosen,
                    TextUtils.join(getString(R.string.list_separator), mixedInNames));
        }
        holder.note.setText(note);
        holder.note.setVisibility(allFeeds && (!notInAllIds.isEmpty() || !mixedInNames.isEmpty())
                ? View.VISIBLE : View.GONE);
    }

    private void bindOrderNote(RuleHolder holder, RuleDraft draft) {
        boolean files = draft.source.getType() == EpisodeSource.Type.FEED
                && fileIds.contains(draft.source.getFeedId());
        int note = 0;
        if (draft.order == SmartPlayRule.Order.LATEST && !files) {
            note = R.string.smartplay_order_latest_note;
        } else if (draft.order == SmartPlayRule.Order.OLDEST) {
            note = files ? R.string.smartplay_order_oldest_files_note : R.string.smartplay_order_oldest_note;
        } else if (draft.order == SmartPlayRule.Order.RANDOM) {
            note = R.string.smartplay_order_random_note;
        }
        holder.orderNote.setText(note != 0 ? getString(note) : "");
        holder.orderNote.setVisibility(note != 0 ? View.VISIBLE : View.GONE);
    }

    private List<String> countLabels(boolean book) {
        List<String> labels = new ArrayList<>();
        for (int i = 1; i <= MAX_COUNT; i++) {
            labels.add(getResources().getQuantityString(book ? R.plurals.smartplay_chapter_count : R.plurals.smartplay_episode_count, i, i));
        }
        return labels;
    }

    private List<String> maxPerShowLabels() {
        List<String> labels = new ArrayList<>();
        labels.add(getString(R.string.smartplay_max_none));
        for (int i = 1; i <= MAX_PER_SHOW; i++) {
            labels.add(getString(R.string.smartplay_max_per_show, i));
        }
        return labels;
    }

    private List<String> sourceLabels() {
        List<String> labels = new ArrayList<>();
        for (SourceOption option : sourceOptions) {
            labels.add(option.label);
        }
        return labels;
    }

    private void showPriorities() {
        priorityContainer.removeAllViews();
        for (PriorityDraft draft : priorities) {
            String order = getString(draft.order == SmartPlayDefinition.PriorityOrder.OLDEST_FIRST
                    ? R.string.smartplay_priority_oldest_lower : R.string.smartplay_priority_newest_lower);
            priorityContainer.addView(tag(getString(R.string.smartplay_priority_tag, feedTitle(draft.feedId), order),
                    v -> editPriority(draft)));
        }
        Chip add = tag(getString(R.string.smartplay_add_tag), v -> pickPriorityShow());
        add.setContentDescription(getString(R.string.smartplay_add_priority));
        priorityContainer.addView(add);
    }

    private void editPriority(PriorityDraft draft) {
        String[] choices = {
            getString(R.string.smartplay_priority_oldest),
            getString(R.string.smartplay_priority_newest),
            getString(R.string.smartplay_remove)
        };
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(feedTitle(draft.feedId))
                .setItems(choices, (dialog, which) -> {
                    if (which == 2) {
                        priorities.remove(draft);
                    } else {
                        draft.order = PRIORITY_ORDERS[which];
                    }
                    showPriorities();
                    updateCoverageWarning();
                })
                .setNegativeButton(R.string.yonder_button_cancel, null)
                .show();
    }

    private void pickPriorityShow() {
        if (!loaded || feeds.isEmpty()) {
            return;
        }
        String[] titles = new String[feeds.size()];
        for (int i = 0; i < feeds.size(); i++) {
            titles[i] = title(feeds.get(i));
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.smartplay_add_priority)
                .setItems(titles, (dialog, which) -> {
                    long feedId = feeds.get(which).getId();
                    for (PriorityDraft existing : priorities) {
                        if (existing.feedId == feedId) {
                            return;
                        }
                    }
                    PriorityDraft draft = new PriorityDraft();
                    draft.feedId = feedId;
                    priorities.add(draft);
                    showPriorities();
                    updateCoverageWarning();
                })
                .setNegativeButton(R.string.yonder_button_cancel, null)
                .show();
    }

    private void save() {
        if (!loaded) {
            return;
        }
        String name = nameView.getText().toString().trim();
        if (name.isEmpty()) {
            Toast.makeText(requireContext(), R.string.smartplay_name_missing, Toast.LENGTH_LONG).show();
            return;
        }
        if (rules.isEmpty() && priorities.isEmpty()) {
            Toast.makeText(requireContext(), R.string.smartplay_needs_rule, Toast.LENGTH_LONG).show();
            return;
        }
        ActiveHours.Window hours = hoursWindow();
        if (hours != null && (hours.getDays() == 0 || hours.getFromMinute() == hours.getToMinute())) {
            Toast.makeText(requireContext(), R.string.record_needs_times, Toast.LENGTH_LONG).show();
            return;
        }
        SmartPlayDefinition definition = buildDefinition(name);
        boolean isActive = smartPlayId >= 0 && smartPlayId == SmartPlayQueueManager.getInstance().getActiveId();
        disposables.add(Observable.fromCallable(() -> {
            SmartPlayStore store = SmartPlayStore.getInstance(requireContext());
            long id = smartPlayId;
            if (smartPlayId >= 0) {
                store.update(smartPlayId, definition);
            } else {
                id = store.insert(definition);
            }
            SmartPlayHours.set(requireContext(), id, hours);
            SmartPlayHours.reschedule(requireContext());
            return id;
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(id -> {
                    SmartPlayQueueManager.getInstance().onSmartPlaysChanged();
                    clearDraft();
                    savedSnapshot = snapshot();
                    NextUpQuestions.onSmartPlaySetUp(getActivity());
                    if (isActive) {
                        askToRebuild();
                    } else {
                        leave();
                    }
                }, error -> Log.e(TAG, Log.getStackTraceString(error))));
    }

    private void askToRebuild() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.smartplay_rebuild_question)
                .setMessage(R.string.smartplay_rebuild_question_message)
                .setPositiveButton(R.string.yonder_button_rebuild_now, (dialog, which) ->
                        SmartPlayQueueManager.getInstance().rebuildNow())
                .setNegativeButton(R.string.smartplay_later, null)
                .setOnDismissListener(dialog -> leave())
                .show();
    }

    private interface PositionCallback {
        void onSelected(int position);
    }

    private final class SimpleSelectionListener implements AdapterView.OnItemSelectedListener {
        private final PositionCallback callback;

        SimpleSelectionListener(PositionCallback callback) {
            this.callback = callback;
        }

        @Override
        public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
            callback.onSelected(position);
            updateCoverageWarning();
        }

        @Override
        public void onNothingSelected(AdapterView<?> parent) {
        }
    }

    private final class RuleHolder extends RecyclerView.ViewHolder {
        final TextView number;
        final TextView title;
        final Spinner order;
        final Spinner count;
        final Spinner source;
        final TextView except;
        final TextView maxPerShow;
        final TextView note;
        final TextView orderNote;

        @SuppressLint("ClickableViewAccessibility")
        RuleHolder(View itemView) {
            super(itemView);
            number = itemView.findViewById(R.id.rule_number);
            title = itemView.findViewById(R.id.rule_title);
            order = itemView.findViewById(R.id.rule_order);
            count = itemView.findViewById(R.id.rule_count);
            source = itemView.findViewById(R.id.rule_source);
            except = itemView.findViewById(R.id.rule_except);
            maxPerShow = itemView.findViewById(R.id.rule_max_per_show);
            note = itemView.findViewById(R.id.rule_books_note);
            orderNote = itemView.findViewById(R.id.rule_order_note);
            itemView.findViewById(R.id.rule_drag).setOnTouchListener((v, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    touchHelper.startDrag(this);
                }
                return false;
            });
            itemView.findViewById(R.id.rule_delete).setOnClickListener(v -> {
                int position = getBindingAdapterPosition();
                if (position >= 0) {
                    rules.remove(position);
                    rulesAdapter.notifyDataSetChanged();
                    updateCoverageWarning();
                }
            });
        }
    }

    private final class RulesAdapter extends RecyclerView.Adapter<RuleHolder> {
        @NonNull
        @Override
        public RuleHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.smartplay_rule_item, parent, false);
            return new RuleHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull RuleHolder holder, int position) {
            RuleDraft draft = rules.get(position);
            holder.number.setText(stacked(position + 1));
            holder.title.setText(position == 0
                    ? R.string.smartplay_rule_head_start : R.string.smartplay_rule_head_then);

            bindOrderAndCount(holder, draft);

            holder.source.setOnItemSelectedListener(null);
            List<String> labels = sourceLabels();
            if (draft.source.getType() == EpisodeSource.Type.ALL_FEEDS && !draft.exclusions.isEmpty()) {
                labels.set(0, getString(R.string.smartplay_source_all_except, exclusionNames(draft.exclusions)));
            }
            holder.source.setAdapter(sourceAdapter(labels));
            holder.source.setSelection(sourceIndex(draft.source), false);
            holder.source.setOnItemSelectedListener(new SimpleSelectionListener(selected -> {
                if (sourceOptions.get(selected).source == null) {
                    holder.source.setSelection(sourceIndex(draft.source), false);
                    pickRuleExclusions(EpisodeSource.allFeeds(), draft.exclusions, chosen -> {
                        draft.source = EpisodeSource.allFeeds();
                        draft.exclusions = chosen;
                        int at = holder.getBindingAdapterPosition();
                        if (at >= 0) {
                            rulesAdapter.notifyItemChanged(at);
                        }
                        updateCoverageWarning();
                    });
                    return;
                }
                if (!sourceOptions.get(selected).matches(draft.source) && !draft.exclusions.isEmpty()) {
                    draft.exclusions = stillLeftOut(sourceOptions.get(selected).source, draft.exclusions);
                    holder.itemView.post(() -> {
                        int at = holder.getBindingAdapterPosition();
                        if (at >= 0) {
                            rulesAdapter.notifyItemChanged(at);
                        }
                    });
                }
                draft.source = sourceOptions.get(selected).source;
                holder.except.setText(exceptLabel(draft));
                bindOrderAndCount(holder, draft);
            }));

            holder.except.setText(exceptLabel(draft));
            holder.except.setOnClickListener(v -> pickRuleExclusions(draft.source, draft.exclusions,
                    chosen -> {
                        draft.exclusions = chosen;
                        holder.except.setText(exceptLabel(draft));
                        updateCoverageWarning();
                    }));

            List<String> maxLabels = maxPerShowLabels();
            holder.maxPerShow.setText(maxLabels.get(draft.maxPerShow));
            holder.maxPerShow.setOnClickListener(v -> new MaterialAlertDialogBuilder(requireContext())
                    .setSingleChoiceItems(maxLabels.toArray(new String[0]), draft.maxPerShow, (dialog, which) -> {
                        draft.maxPerShow = which;
                        holder.maxPerShow.setText(maxLabels.get(which));
                        updateCoverageWarning();
                        dialog.dismiss();
                    })
                    .setNegativeButton(R.string.yonder_button_cancel, null)
                    .show());
        }

        @Override
        public int getItemCount() {
            return rules.size();
        }
    }
}
