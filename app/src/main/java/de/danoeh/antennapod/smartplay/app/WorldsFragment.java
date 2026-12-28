package de.danoeh.antennapod.smartplay.app;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import java.util.List;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.activity.MainActivity;
import de.danoeh.antennapod.smartplay.worlds.WorldPages;
import de.danoeh.antennapod.ui.common.Palette;
import de.danoeh.antennapod.ui.common.ThemeSwitcher;

public class WorldsFragment extends Fragment {
    public static final String TAG = "WorldsFragment";
    private static final String ARG_PAGE = "page";

    private ViewPager2 pager;
    private WorldPages pages;
    private boolean swiped = false;
    /** 1.0.30: the longest the worlds off screen wait for the one on screen to load. */
    private static final long OTHERS_WAIT_MS = 1500;
    private boolean othersMayLoad = false;
    private final Runnable letOthersLoad = this::letOthersLoad;

    public static WorldsFragment newInstance(int page) {
        WorldsFragment fragment = new WorldsFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_PAGE, page);
        fragment.setArguments(args);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        inflater = ThemeSwitcher.sheetInflater(this, inflater); // 1.0.21: in the colours of the world it's opened in
        WorldsLayout layout = (WorldsLayout) inflater.inflate(R.layout.worlds_fragment, container, false);
        pages = AppShelves.pages(requireContext());
        pager = layout.findViewById(R.id.worldsPager);
        pager.setAdapter(new FragmentStateAdapter(this) {
            @NonNull
            @Override
            public Fragment createFragment(int position) {
                int page = pages.pageAt(position);
                switch (page) {
                    case WorldSurface.BOOKS:
                        return new BooksSurface();
                    case WorldSurface.RADIO:
                        return new RadioSurface();
                    case WorldPages.LEFT_SHELF:
                    case WorldPages.RIGHT_SHELF:
                        return ShelfSurface.newInstance(page);
                    case WorldSurface.PODCASTS:
                    default:
                        return new PodcastsSurface();
                }
            }

            @Override
            public int getItemCount() {
                return pages.size();
            }
        });
        pager.setOffscreenPageLimit(Math.max(1, pages.size() - 1));
        int[] grounds = new int[pages.size()];
        for (int position = 0; position < grounds.length; position++) {
            grounds[position] = Palette.forWorld(requireContext(), worldOf(pages.pageAt(position))).background;
        }
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageScrolled(int position, float offset, int offsetPixels) {
                int next = Math.min(position + 1, grounds.length - 1);
                layout.setBackgroundColor(ColorUtils.blendARGB(grounds[position], grounds[next], offset));
            }

            @Override
            public void onPageScrollStateChanged(int state) {
                if (state == ViewPager2.SCROLL_STATE_DRAGGING) {
                    swiped = true;
                    cancelWaitingTaps();
                } else if (state == ViewPager2.SCROLL_STATE_IDLE) {
                    swiped = false;
                }
            }

            @Override
            public void onPageSelected(int position) {
                refreshStatusBar();
                int page = pages.pageAt(position);
                for (Fragment fragment : getChildFragmentManager().getFragments()) {
                    if (fragment instanceof WorldSurface && ((WorldSurface) fragment).world() == page) {
                        ((WorldSurface) fragment).loadIfHeld();
                    } else if (fragment instanceof WorldSurface) {
                        ((WorldSurface) fragment).cancelStart();
                    }
                }
                if (swiped && pages.opensDirectly(page)) {
                    openOnlyApp(page);
                }
            }
        });
        if (savedInstanceState == null) {
            int first = getArguments() != null ? getArguments().getInt(ARG_PAGE, WorldSurface.PODCASTS)
                    : WorldSurface.PODCASTS;
            if (pages.opensDirectly(first)) {
                first = pages.worldBeside(first);
            }
            pager.setCurrentItem(pages.positionOf(first), false);
        }
        layout.setPager(pager);
        layout.setOnSwipeUp(() -> {
            int page = currentPage();
            if (WorldPages.isWorld(page) && getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).openWorld(page);
            }
        });
        float density = getResources().getDisplayMetrics().density;
        ViewCompat.setOnApplyWindowInsetsListener(layout, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, bars.top + (int) (28 * density), bars.right, bars.bottom + (int) (8 * density));
            return insets;
        });
        return layout;
    }

    /** 1.0.30: each time the worlds come on screen, the one showing loads before the others. */
    @Override
    public void onStart() {
        super.onStart();
        othersMayLoad = false;
        pager.removeCallbacks(letOthersLoad);
        pager.postDelayed(letOthersLoad, OTHERS_WAIT_MS);
    }

    @Override
    public void onStop() {
        super.onStop();
        pager.removeCallbacks(letOthersLoad);
    }

    boolean mayLoad(int world) {
        int page = currentPage();
        return othersMayLoad || !WorldPages.isWorld(page) || page == world;
    }

    void letOthersLoad() {
        if (othersMayLoad) {
            return;
        }
        othersMayLoad = true;
        for (Fragment fragment : getChildFragmentManager().getFragments()) {
            if (fragment instanceof WorldSurface) {
                ((WorldSurface) fragment).loadIfHeld();
            }
        }
    }

    /** A tap still waiting for its world to load is forgotten as soon as a swipe begins. */
    private void cancelWaitingTaps() {
        for (Fragment fragment : getChildFragmentManager().getFragments()) {
            if (fragment instanceof WorldSurface) {
                ((WorldSurface) fragment).cancelWaitingTap();
            }
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (isOutOfDate() && pager != null) {
            pager.post(() -> {
                if (getActivity() instanceof MainActivity) {
                    ((MainActivity) getActivity()).refreshWorlds();
                }
            });
        }
    }

    private int worldOf(int page) {
        return WorldPages.isShelf(page) ? pages.worldBeside(page) : page;
    }

    private void openOnlyApp(int shelf) {
        List<AppShelves.App> apps = AppShelves.installed(requireContext(), AppShelves.isRight(shelf));
        int back = pages.positionOf(pages.worldBeside(shelf));
        if (apps.isEmpty()) {
            pager.setCurrentItem(back, true);
            return;
        }
        AppShelves.open(requireActivity(), apps.get(0), () -> pager.postDelayed(() -> {
            if (pager != null) {
                pager.setCurrentItem(back, false);
            }
        }, 400));
    }

    public int currentPage() {
        return pager != null && pages != null ? pages.pageAt(pager.getCurrentItem()) : WorldSurface.PODCASTS;
    }

    public boolean isOutOfDate() {
        return pages != null && getContext() != null && !AppShelves.pages(requireContext()).sameAs(pages);
    }

    public void refreshStatusBar() {
        if (pager != null && getActivity() != null) {
            TendRows.statusBar(getActivity(), Palette.forWorld(requireContext(), worldOf(currentPage())));
        }
    }

    /** 1.0.23: moves to a world without sliding, while the player covers the worlds. */
    public void jumpToWorld(int world) {
        if (pager != null && pages.contains(world)) {
            pager.setCurrentItem(pages.positionOf(world), false);
        }
    }

    public void showPage(int page) {
        if (pager == null) {
            return;
        }
        if (pages.opensDirectly(page)) {
            openOnlyApp(page);
        } else {
            pager.setCurrentItem(pages.positionOf(page), true);
        }
    }
}
