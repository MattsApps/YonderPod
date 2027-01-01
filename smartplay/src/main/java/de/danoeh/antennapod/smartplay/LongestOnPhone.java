package de.danoeh.antennapod.smartplay;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 1.0.37: the order an Oldest rule plays in. Downloads go longest on the phone first. Streamed episodes have no
 * download date, so their shows take turns (the one heard longest ago first) and are spread evenly among the
 * downloads. Then every show's episodes are put in release order: nothing moves up, later ones wait behind
 * earlier ones, so a new download never jumps ahead of other shows. Last, a podcast doesn't play twice in a row
 * while another show is waiting (Matt, 1 Jan).
 */
final class LongestOnPhone {
    private static final Comparator<SmartPlayEpisode> RELEASE_ORDER =
            Comparator.comparingLong(SmartPlayEpisode::getPubDate)
                    .thenComparingLong(SmartPlayEpisode::getId);
    private static final Comparator<SmartPlayEpisode> ON_PHONE_LONGEST =
            Comparator.comparingLong(SmartPlayEpisode::getOnPhoneSince)
                    .thenComparing(RELEASE_ORDER);

    private LongestOnPhone() {
    }

    static List<SmartPlayEpisode> sort(List<SmartPlayEpisode> episodes) {
        List<SmartPlayEpisode> onPhone = new ArrayList<>();
        List<SmartPlayEpisode> streamed = new ArrayList<>();
        for (SmartPlayEpisode episode : episodes) {
            (episode.isDownloaded() ? onPhone : streamed).add(episode);
        }
        onPhone.sort(ON_PHONE_LONGEST);
        return keptApart(eachShowInReleaseOrder(spread(onPhone, takingTurns(streamed))));
    }

    private static List<SmartPlayEpisode> takingTurns(List<SmartPlayEpisode> streamed) {
        List<List<SmartPlayEpisode>> shows = new ArrayList<>(byShow(streamed).values());
        shows.sort((a, b) -> {
            int lastHeard = Long.compare(a.get(0).getShowLastHeard(), b.get(0).getShowLastHeard());
            return lastHeard != 0 ? lastHeard : RELEASE_ORDER.compare(a.get(0), b.get(0));
        });
        List<SmartPlayEpisode> result = new ArrayList<>();
        for (int turn = 0; result.size() < streamed.size(); turn++) {
            for (List<SmartPlayEpisode> show : shows) {
                if (turn < show.size()) {
                    result.add(show.get(turn));
                }
            }
        }
        return result;
    }

    private static List<SmartPlayEpisode> spread(List<SmartPlayEpisode> onPhone, List<SmartPlayEpisode> streamed) {
        List<SmartPlayEpisode> result = new ArrayList<>();
        int i = 0;
        int j = 0;
        while (i < onPhone.size() || j < streamed.size()) {
            boolean takeOnPhone = j >= streamed.size() || (i < onPhone.size()
                    && (2L * i + 1) * streamed.size() <= (2L * j + 1) * onPhone.size());
            result.add(takeOnPhone ? onPhone.get(i++) : streamed.get(j++));
        }
        return result;
    }

    /** Goes down the order; an episode whose turn has come waits until its show's earlier releases have gone. */
    private static List<SmartPlayEpisode> eachShowInReleaseOrder(List<SmartPlayEpisode> order) {
        Map<Long, List<SmartPlayEpisode>> shows = byShow(order);
        Map<Long, Integer> gone = new HashMap<>();
        Set<Long> turnHasCome = new HashSet<>();
        List<SmartPlayEpisode> result = new ArrayList<>();
        for (SmartPlayEpisode turn : order) {
            turnHasCome.add(turn.getId());
            List<SmartPlayEpisode> show = shows.get(turn.getFeedId());
            int next = gone.containsKey(turn.getFeedId()) ? gone.get(turn.getFeedId()) : 0;
            while (next < show.size() && turnHasCome.contains(show.get(next).getId())) {
                result.add(show.get(next++));
            }
            gone.put(turn.getFeedId(), next);
        }
        return result;
    }

    /** A repeat of the same podcast waits for the next other show. Tracks, chapters and recordings stay together. */
    private static List<SmartPlayEpisode> keptApart(List<SmartPlayEpisode> order) {
        List<SmartPlayEpisode> waiting = new ArrayList<>(order);
        List<SmartPlayEpisode> result = new ArrayList<>();
        while (!waiting.isEmpty()) {
            int next = 0;
            if (!result.isEmpty()) {
                SmartPlayEpisode last = result.get(result.size() - 1);
                while (last.isPodcast() && next < waiting.size()
                        && waiting.get(next).getFeedId() == last.getFeedId()) {
                    next++;
                }
            }
            result.add(waiting.remove(next < waiting.size() ? next : 0));
        }
        return result;
    }

    /** Each show's episodes in release order, shows in the order they first appear. */
    private static Map<Long, List<SmartPlayEpisode>> byShow(List<SmartPlayEpisode> episodes) {
        Map<Long, List<SmartPlayEpisode>> result = new LinkedHashMap<>();
        for (SmartPlayEpisode episode : episodes) {
            List<SmartPlayEpisode> show = result.get(episode.getFeedId());
            if (show == null) {
                show = new ArrayList<>();
                result.put(episode.getFeedId(), show);
            }
            show.add(episode);
        }
        for (List<SmartPlayEpisode> show : result.values()) {
            show.sort(RELEASE_ORDER);
        }
        return result;
    }
}
