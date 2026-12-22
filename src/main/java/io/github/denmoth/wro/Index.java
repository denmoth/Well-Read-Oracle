package io.github.denmoth.wro;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Finds pages by meaning and by the words of the question. Pages not read by the model yet are found by words only. */
final class Index {
    private static final Pattern ABOUT_CRAFT = Pattern.compile("\\b(?:из чего|рецепт|получить|скрафтить|крафт|recipe|craft|made of)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);
    private static final double CRAFT = 0.1;
    private static final int PIECE = 450;
    private static final int PIECES = 40;
    private static final Pattern NOT_WORD = Pattern.compile("[^\\p{L}\\d]+");

    record Piece(Page page, String text, int[] title, int[] words) {
        String forModel() {
            return page.title() + ". " + text;
        }
    }

    record Hit(Page page, String text, double score) {
    }

    final List<Piece> pieces = new ArrayList<>();
    /** Filled while the search already works. */
    final short[][] directions;
    private final Map<String, Integer> roots = new HashMap<>();
    private final int[] rarity;

    Index(Collection<Page> pages) {
        for (Page page : pages) {
            int[] title = numbers(page.title());
            for (String text : split(page.text())) {
                pieces.add(new Piece(page, text, title, numbers(text)));
            }
        }
        directions = new short[pieces.size()][];
        rarity = new int[roots.size()];
        for (Piece piece : pieces) {
            for (int root : piece.words) {
                rarity[root]++;
            }
        }
    }

    List<Hit> search(String question, float[] direction, int limit) {
        int size = pieces.size();
        double[] scores = new double[size];
        double best = -1;
        double worst = 1;
        for (int i = 0; i < size; i++) {
            short[] piece = directions[i];
            if (direction != null && piece != null) {
                scores[i] = Model.dot(direction, piece);
                best = Math.max(best, scores[i]);
                worst = Math.min(worst, scores[i]);
            } else {
                scores[i] = Double.NaN;
            }
        }
        Set<String> asked = roots(question);
        int[] known = asked.stream().map(roots::get).filter(root -> root != null && root < rarity.length).mapToInt(Integer::intValue).toArray();
        double[] weights = Arrays.stream(known).mapToDouble(root -> Math.log(1 + size / (1.0 + rarity[root]))).toArray();
        double total = Arrays.stream(weights).sum() + (asked.size() - known.length) * Math.log(1 + size) + 1e-9;

        // 0.25 was chosen on 26 questions about a real pack: 14 first places against 11 without words
        double weight = Settings.WORDS.get();
        boolean craft = ABOUT_CRAFT.matcher(question).find();
        Map<Page, Hit> hits = new HashMap<>();
        for (int i = 0; i < size; i++) {
            Piece piece = pieces.get(i);
            double words = 0;
            for (int k = 0; k < known.length; k++) {
                if (contains(piece.title, known[k])) {
                    words += weights[k];
                } else if (contains(piece.words, known[k])) {
                    words += 0.6 * weights[k];
                }
            }
            double meaning = Double.isNaN(scores[i]) || best <= worst ? 0 : (scores[i] - worst) / (best - worst);
            if (meaning == 0 && words == 0) {
                continue;
            }
            double score = meaning + weight * words / total + piece.page.bonus() + (craft && piece.page.wiki().equals(Library.ITEMS) ? CRAFT : 0);
            Hit old = hits.get(piece.page);
            if (old == null || old.score < score) {
                hits.put(piece.page, new Hit(piece.page, piece.text, score));
            }
        }
        return hits.values().stream().sorted(Comparator.comparingDouble(Hit::score).reversed()).limit(limit).toList();
    }

    private static boolean contains(int[] sorted, int root) {
        return Arrays.binarySearch(sorted, root) >= 0;
    }

    private int[] numbers(String text) {
        return roots(text).stream().mapToInt(root -> roots.computeIfAbsent(root, r -> roots.size())).sorted().toArray();
    }

    /** Beginnings of words, a stand-in for grammar that does for most languages with endings. The short one is for relatives, the long one for the same word. */
    static Set<String> roots(String text) {
        Set<String> result = new HashSet<>();
        for (String word : NOT_WORD.split(text.toLowerCase(Locale.ROOT).replace('ё', 'е'))) {
            if (word.codePoints().anyMatch(Index::isSyllable)) {
                pairs(word, result);
                continue;
            }
            int length = word.length();
            if (length > 3) {
                result.add(word.substring(0, 4));
                if (length > 5) {
                    result.add(word.substring(0, 6));
                }
            }
        }
        return result;
    }

    /** Written without spaces, or with words of two or three signs. */
    private static boolean isSyllable(int c) {
        return switch (Character.UnicodeScript.of(c)) {
            case HAN, HIRAGANA, KATAKANA, HANGUL, THAI, LAO, KHMER, MYANMAR -> true;
            default -> false;
        };
    }

    private static void pairs(String word, Set<String> result) {
        int[] signs = word.codePoints().toArray();
        for (int i = 0; i + 1 < signs.length; i++) {
            result.add(new String(signs, i, 2));
        }
        if (signs.length == 1) {
            result.add(word);
        }
    }

    static List<String> split(String text) {
        List<String> result = new ArrayList<>();
        int from = 0;
        while (from < text.length() && result.size() < PIECES) {
            int to = Math.min(text.length(), from + PIECE);
            if (to < text.length()) {
                int end = Math.max(text.lastIndexOf(". ", to), text.lastIndexOf('\n', to));
                if (end <= from + PIECE / 3) {
                    end = text.lastIndexOf(' ', to);
                }
                to = end <= from ? to : end + 1;
            }
            String piece = text.substring(from, to).strip();
            if (!piece.isEmpty()) {
                result.add(piece);
            }
            from = to;
        }
        return result.isEmpty() ? List.of("") : result;
    }
}
