package cn.hometv.vista.playback;

import cn.hometv.vista.data.QualityTier;
import cn.hometv.vista.data.TimeOfDay;
import cn.hometv.vista.data.VistaClip;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Pure-Java playlist cursor, day/night ordering, and per-pass failure tracker for
 * {@link VistaPlayerEngine}.
 *
 * <p>Prevents infinite retry loops when all clips fail or no cached clips exist in offline mode.
 */
final class VistaPlaylistQueue {
    /** Provides locally cached quality tiers for a clip. */
    interface CacheLookup {
        Set<QualityTier> cachedTiersFor(VistaClip clip);
    }

    private final List<VistaClip> clips = new ArrayList<>();
    private final Set<String> failedClipIdsInPass = new HashSet<>();
    private int currentIndex = -1;

    void setClips(List<VistaClip> source, boolean shuffle) {
        setClips(source, shuffle, null, new Random());
    }

    void setClips(List<VistaClip> source, boolean shuffle, TimeOfDay preferredTimeOfDay) {
        setClips(source, shuffle, preferredTimeOfDay, new Random());
    }

    void setClips(
            List<VistaClip> source,
            boolean shuffle,
            TimeOfDay preferredTimeOfDay,
            Random random) {
        clips.clear();
        failedClipIdsInPass.clear();
        currentIndex = -1;
        if (source == null || source.isEmpty()) {
            return;
        }
        Random rng = random != null ? random : new Random();
        if (preferredTimeOfDay == TimeOfDay.DAY || preferredTimeOfDay == TimeOfDay.NIGHT) {
            List<VistaClip> matching = new ArrayList<>();
            List<VistaClip> neutral = new ArrayList<>();
            List<VistaClip> opposite = new ArrayList<>();
            for (VistaClip clip : source) {
                if (clip == null) {
                    continue;
                }
                if (clip.timeOfDay == preferredTimeOfDay) {
                    matching.add(clip);
                } else if (clip.timeOfDay == TimeOfDay.ANY) {
                    neutral.add(clip);
                } else {
                    opposite.add(clip);
                }
            }
            if (shuffle) {
                shuffleIfMultiple(matching, rng);
                shuffleIfMultiple(neutral, rng);
                shuffleIfMultiple(opposite, rng);
            }
            clips.addAll(matching);
            clips.addAll(neutral);
            clips.addAll(opposite);
            return;
        }
        for (VistaClip clip : source) {
            if (clip != null) {
                clips.add(clip);
            }
        }
        if (shuffle) {
            shuffleIfMultiple(clips, rng);
        }
    }

    boolean isEmpty() {
        return clips.isEmpty();
    }

    List<VistaClip> snapshot() {
        return new ArrayList<>(clips);
    }

    void resetFailures() {
        failedClipIdsInPass.clear();
    }

    void markFailed(String clipId) {
        if (clipId != null) {
            failedClipIdsInPass.add(clipId);
        }
    }

    void focusClipIfPresent(String clipId) {
        if (clipId == null) {
            return;
        }
        for (int i = 0; i < clips.size(); i++) {
            if (clips.get(i).id.equals(clipId)) {
                currentIndex = i;
                return;
            }
        }
    }

    /** Selects the first eligible clip starting from index 0, updating cursor on success. */
    VistaClip selectInitial(boolean requireCached, CacheLookup cacheLookup) {
        int index = findNextIndex(0, 1, requireCached, cacheLookup);
        return selectAt(index);
    }

    /**
     * Prefers the earliest unfailed clip in playlist order that has a cached tier for instant
     * local startup. Falls back to the first unfailed clip when online and nothing is cached.
     */
    VistaClip selectInitialPreferCached(boolean requireCached, CacheLookup cacheLookup) {
        int cachedIndex = findNextIndex(0, 1, true, cacheLookup);
        if (cachedIndex >= 0) {
            return selectAt(cachedIndex);
        }
        if (requireCached) {
            return null;
        }
        return selectAt(findNextIndex(0, 1, false, cacheLookup));
    }

    /** Returns up to {@code maxCount} upcoming unfailed clips wrapping after {@code currentClipId}. */
    List<VistaClip> peekUpcoming(String currentClipId, int maxCount) {
        if (clips.isEmpty() || maxCount <= 0) {
            return Collections.emptyList();
        }
        int baseIndex = currentIndex;
        if (currentClipId != null) {
            for (int i = 0; i < clips.size(); i++) {
                if (clips.get(i).id.equals(currentClipId)) {
                    baseIndex = i;
                    break;
                }
            }
        }
        int start = baseIndex >= 0 ? floorMod(baseIndex + 1, clips.size()) : 0;
        List<VistaClip> upcoming = new ArrayList<>();
        for (int offset = 0; offset < clips.size() && upcoming.size() < maxCount; offset++) {
            VistaClip candidate = clips.get(floorMod(start + offset, clips.size()));
            if (candidate.id.equals(currentClipId)
                    || failedClipIdsInPass.contains(candidate.id)) {
                continue;
            }
            upcoming.add(candidate);
        }
        return upcoming;
    }

    /** Skips relative to the current clip with wrap-around ({@code +1} next, {@code -1} prev). */
    VistaClip skip(int delta, boolean requireCached, CacheLookup cacheLookup) {
        if (clips.isEmpty()) {
            return null;
        }
        int base = currentIndex >= 0 ? currentIndex : 0;
        if (!requireCached || Math.abs(delta) <= 1) {
            int start = floorMod(base + delta, clips.size());
            int direction = delta < 0 ? -1 : 1;
            int index = findNextIndex(start, direction, requireCached, cacheLookup);
            return selectAt(index);
        }
        // Step through eligible cached clips so rapid offline skips don't jump over uncached gaps.
        int direction = delta < 0 ? -1 : 1;
        int steps = Math.abs(delta);
        int cursor = base;
        int found = -1;
        for (int s = 0; s < steps; s++) {
            int nextStart = floorMod(cursor + direction, clips.size());
            int candidate = findNextIndex(nextStart, direction, true, cacheLookup);
            if (candidate < 0) {
                return null;
            }
            found = candidate;
            cursor = candidate;
        }
        return selectAt(found);
    }

    /** Picks the next unfailed clip, preferring cached clips first when requested. */
    VistaClip selectNext(boolean preferCached, boolean offlineOnly, CacheLookup cacheLookup) {
        if (clips.isEmpty()) {
            return null;
        }
        int start = floorMod(currentIndex + 1, clips.size());
        int index = preferCached ? findNextIndex(start, 1, true, cacheLookup) : -1;
        if (index < 0 && !offlineOnly) {
            index = findNextIndex(start, 1, false, cacheLookup);
        }
        return selectAt(index);
    }

    /** Returns true if another tier of {@code clip} or another unfailed clip is cached. */
    boolean hasCachedAlternative(
            VistaClip clip, QualityTier failedTier, CacheLookup cacheLookup) {
        if (clip != null) {
            for (QualityTier tier : cacheLookup.cachedTiersFor(clip)) {
                if (tier != failedTier) {
                    return true;
                }
            }
        }
        String currentId = clip != null ? clip.id : null;
        for (VistaClip candidate : clips) {
            if (!candidate.id.equals(currentId)
                    && !failedClipIdsInPass.contains(candidate.id)
                    && !cacheLookup.cachedTiersFor(candidate).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private VistaClip selectAt(int index) {
        if (index < 0) {
            return null;
        }
        currentIndex = index;
        return clips.get(index);
    }

    private int findNextIndex(
            int startIndex, int direction, boolean requireCached, CacheLookup cacheLookup) {
        int size = clips.size();
        if (size == 0) {
            return -1;
        }
        int step = direction < 0 ? -1 : 1;
        for (int offset = 0; offset < size; offset++) {
            int candidateIdx = floorMod(startIndex + offset * step, size);
            VistaClip candidate = clips.get(candidateIdx);
            if (failedClipIdsInPass.contains(candidate.id)) {
                continue;
            }
            if (!requireCached || !cacheLookup.cachedTiersFor(candidate).isEmpty()) {
                return candidateIdx;
            }
        }
        return -1;
    }

    private static void shuffleIfMultiple(List<VistaClip> list, Random random) {
        if (list.size() > 1) {
            Collections.shuffle(list, random);
        }
    }

    private static int floorMod(int value, int mod) {
        int r = value % mod;
        return r < 0 ? r + mod : r;
    }
}
