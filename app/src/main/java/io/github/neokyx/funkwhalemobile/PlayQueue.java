package io.github.neokyx.funkwhalemobile;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * File d'attente, dans l'ordre où elle sera jouée. Chaque morceau retient son rang d'origine,
 * ce qui permet de quitter la lecture aléatoire sans rien perdre.
 * N'utilise aucune classe Android.
 */
public final class PlayQueue {

    public static final String OFF = "off";
    public static final String ALL = "all";
    public static final String ONE = "one";
    private static final int MAX = 1000;

    private static final class Item {
        final JSONObject track;
        double rank;

        Item(JSONObject track, double rank) {
            this.track = track;
            this.rank = rank;
        }
    }

    private final List<Item> items = new ArrayList<Item>();
    private final Random random;
    private int index = -1;
    private boolean shuffle;
    private String repeat = OFF;
    /** Change quand la liste change : l'interface sait ainsi si elle doit la relire. */
    private int revision;

    public PlayQueue() {
        this(new Random());
    }

    PlayQueue(Random random) {
        this.random = random;
    }

    public int size() { return items.size(); }
    public int index() { return index; }
    public int revision() { return revision; }
    public boolean shuffled() { return shuffle; }
    public String repeat() { return repeat; }

    public JSONObject current() {
        return index >= 0 && index < items.size() ? items.get(index).track : null;
    }

    /** Remplace la file. start vaut -1 pour commencer au hasard. */
    public void set(JSONArray tracks, int start, boolean shuffled) {
        items.clear();
        for (int i = 0; i < tracks.length() && i < MAX; i++) {
            JSONObject track = tracks.optJSONObject(i);
            if (track != null) items.add(new Item(track, i));
        }
        shuffle = shuffled;
        index = items.isEmpty() ? -1 : start < 0 ? random.nextInt(items.size()) : Math.min(start, items.size() - 1);
        if (shuffle) mix();
        revision++;
    }

    /** Mélange tout, le morceau en cours passant en tête. */
    private void mix() {
        if (index < 0) return;
        Item now = items.remove(index);
        Collections.shuffle(items, random);
        items.add(0, now);
        index = 0;
    }

    public void setShuffle(boolean on) {
        if (on == shuffle) return;
        shuffle = on;
        if (index >= 0) {
            Item now = items.get(index);
            if (on) {
                mix();
            } else {
                Collections.sort(items, new Comparator<Item>() {
                    @Override
                    public int compare(Item a, Item b) {
                        return Double.compare(a.rank, b.rank);
                    }
                });
                index = items.indexOf(now);
            }
        }
        revision++;
    }

    public void setRepeat(String mode) {
        repeat = ALL.equals(mode) || ONE.equals(mode) ? mode : OFF;
    }

    /** Ajoute après le morceau en cours, ou à la fin. */
    public void add(JSONArray tracks, boolean next) {
        int at = next && index >= 0 ? index + 1 : items.size();
        double low = 0;
        double high = 0;
        boolean between = next && index >= 0;
        if (between) {
            low = items.get(index).rank;
            high = Double.POSITIVE_INFINITY;
            for (Item item : items) if (item.rank > low && item.rank < high) high = item.rank;
            if (high == Double.POSITIVE_INFINITY) high = low + 1;
        } else {
            for (Item item : items) low = Math.max(low, item.rank);
        }
        int count = Math.min(tracks.length(), MAX - items.size());
        for (int i = 0; i < count; i++) {
            JSONObject track = tracks.optJSONObject(i);
            if (track == null) continue;
            double rank = between ? low + (high - low) * (i + 1) / (count + 1) : low + 1 + i;
            items.add(at++, new Item(track, rank));
        }
        if (index < 0 && !items.isEmpty()) index = 0;
        revision++;
    }

    /** Retire un morceau ; renvoie vrai si c'était celui en cours. */
    public boolean remove(int position) {
        if (position < 0 || position >= items.size()) return false;
        items.remove(position);
        revision++;
        boolean current = position == index;
        if (position < index) index--;
        if (index >= items.size()) index = items.size() - 1;
        return current;
    }

    public boolean jump(int position) {
        if (position < 0 || position >= items.size()) return false;
        index = position;
        return true;
    }

    /** Passe au suivant. automatic = le morceau est arrivé au bout ; renvoie faux s'il faut s'arrêter. */
    public boolean next(boolean automatic) {
        if (items.isEmpty()) return false;
        if (automatic && ONE.equals(repeat)) return true;
        if (index + 1 < items.size()) {
            index++;
            return true;
        }
        if (OFF.equals(repeat)) return false;
        index = 0;
        return true;
    }

    public boolean previous() {
        if (index > 0) {
            index--;
            return true;
        }
        if (OFF.equals(repeat) || items.isEmpty()) return false;
        index = items.size() - 1;
        return true;
    }

    public void clear() {
        items.clear();
        index = -1;
        revision++;
    }

    public JSONArray tracks() {
        JSONArray out = new JSONArray();
        for (Item item : items) out.put(item.track);
        return out;
    }

    // --- Sauvegarde ----------------------------------------------------------

    public JSONObject save() throws JSONException {
        JSONArray ranks = new JSONArray();
        for (Item item : items) ranks.put(item.rank);
        return new JSONObject().put("tracks", tracks()).put("ranks", ranks).put("index", index)
                .put("shuffle", shuffle).put("repeat", repeat);
    }

    public void restore(JSONObject saved) {
        JSONArray tracks = saved.optJSONArray("tracks");
        JSONArray ranks = saved.optJSONArray("ranks");
        if (tracks == null || ranks == null || tracks.length() != ranks.length()) return;
        items.clear();
        for (int i = 0; i < tracks.length(); i++) {
            JSONObject track = tracks.optJSONObject(i);
            if (track != null) items.add(new Item(track, ranks.optDouble(i, i)));
        }
        index = Math.max(-1, Math.min(saved.optInt("index", -1), items.size() - 1));
        shuffle = saved.optBoolean("shuffle");
        setRepeat(saved.optString("repeat"));
        revision++;
    }
}
