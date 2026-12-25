package livehider.text;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Zero-allocation Aho-Corasick DFA pre-filter for literal multi-pattern matching.
 *
 * <p>Guarantees zero false negatives: if {@link #mightMatch(CharSequence)} returns {@code false},
 * no configured literal pattern can match anywhere in the input. On the rare {@code true} path,
 * callers delegate to their exact {@link java.util.regex.Pattern} so overlapping priority,
 * formatting prefixes and full Unicode case-folding semantics remain bit-for-bit identical.
 */
final class LiteralFastFilter {
    private static final int ASCII_SIZE = 128;
    private static final int MAX_DFA_STATES = 4096;
    static final LiteralFastFilter EMPTY = new LiteralFastFilter(true, false, Integer.MAX_VALUE, null, null, null, null);
    static final LiteralFastFilter ALWAYS_MATCH = new LiteralFastFilter(false, true, 0, null, null, null, null);

    private final boolean empty;
    private final boolean bypass;
    private final int minLength;
    /** Flat [state * 128 + asciiChar] transition table; negative values encode an immediate match. */
    private final int[] asciiDfa;
    /** Non-null only when patterns contain non-ASCII characters or exceed MAX_DFA_STATES. */
    private final int[] fail;
    private final boolean[] match;
    private final Map<Character, Integer>[] nonAsciiNext;

    private LiteralFastFilter(boolean empty, boolean bypass, int minLength,
                              int[] asciiDfa, int[] fail, boolean[] match,
                              Map<Character, Integer>[] nonAsciiNext) {
        this.empty = empty;
        this.bypass = bypass;
        this.minLength = minLength;
        this.asciiDfa = asciiDfa;
        this.fail = fail;
        this.match = match;
        this.nonAsciiNext = nonAsciiNext;
    }

    @SuppressWarnings("unchecked")
    static LiteralFastFilter compile(Collection<String> patterns, boolean unicodeCase) {
        if (patterns == null || patterns.isEmpty()) return EMPTY;

        List<String> valid = new ArrayList<>(patterns.size());
        int minLen = Integer.MAX_VALUE;
        boolean hasNonAscii = false;
        int estimatedNodes = 1;

        for (String raw : patterns) {
            if (raw == null || raw.isEmpty()) continue;
            int len = raw.length();
            if (len < minLen) minLen = len;
            estimatedNodes += len;
            for (int i = 0; i < len; i++) {
                char c = raw.charAt(i);
                if (c >= ASCII_SIZE) {
                    if (isSpecialCaseFoldChar(c)) return ALWAYS_MATCH;
                    hasNonAscii = true;
                }
            }
            valid.add(raw);
        }
        if (valid.isEmpty()) return EMPTY;
        if (estimatedNodes > MAX_DFA_STATES * 2) return ALWAYS_MATCH;

        // Build trie nodes.
        List<int[]> trieAscii = new ArrayList<>();
        List<Map<Character, Integer>> trieNonAscii = hasNonAscii ? new ArrayList<>() : null;
        List<Boolean> trieMatch = new ArrayList<>();
        trieAscii.add(new int[ASCII_SIZE]);
        if (hasNonAscii) trieNonAscii.add(null);
        trieMatch.add(Boolean.FALSE);

        for (String pattern : valid) {
            int state = 0;
            for (int i = 0; i < pattern.length(); i++) {
                char c = normalizeChar(pattern.charAt(i), unicodeCase);
                if (c < ASCII_SIZE) {
                    int[] row = trieAscii.get(state);
                    int next = row[c];
                    if (next == 0) {
                        next = trieAscii.size();
                        if (next >= MAX_DFA_STATES) return ALWAYS_MATCH;
                        row[c] = next;
                        trieAscii.add(new int[ASCII_SIZE]);
                        if (hasNonAscii) trieNonAscii.add(null);
                        trieMatch.add(Boolean.FALSE);
                    }
                    state = next;
                } else {
                    Map<Character, Integer> map = trieNonAscii.get(state);
                    if (map == null) {
                        map = new HashMap<>(4);
                        trieNonAscii.set(state, map);
                    }
                    Integer nextObj = map.get(c);
                    int next;
                    if (nextObj == null) {
                        next = trieAscii.size();
                        if (next >= MAX_DFA_STATES) return ALWAYS_MATCH;
                        map.put(c, next);
                        trieAscii.add(new int[ASCII_SIZE]);
                        trieNonAscii.add(null);
                        trieMatch.add(Boolean.FALSE);
                    } else {
                        next = nextObj;
                    }
                    state = next;
                }
            }
            trieMatch.set(state, Boolean.TRUE);
        }

        int numStates = trieAscii.size();
        int[] failArr = new int[numStates];
        boolean[] matchArr = new boolean[numStates];
        for (int i = 0; i < numStates; i++) matchArr[i] = trieMatch.get(i);

        // BFS to build failure links & complete ASCII DFA transitions.
        int[] dfa = new int[numStates * ASCII_SIZE];
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        int[] rootRow = trieAscii.get(0);
        for (int ch = 0; ch < ASCII_SIZE; ch++) {
            int next = rootRow[ch];
            if (next != 0) {
                failArr[next] = 0;
                queue.add(next);
            }
            dfa[ch] = next;
        }
        if (hasNonAscii && trieNonAscii.get(0) != null) {
            for (int next : trieNonAscii.get(0).values()) {
                failArr[next] = 0;
                queue.add(next);
            }
        }

        while (!queue.isEmpty()) {
            int u = queue.poll();
            int f = failArr[u];
            if (matchArr[f]) matchArr[u] = true;
            int[] uRow = trieAscii.get(u);
            int uBase = u * ASCII_SIZE;
            int fBase = f * ASCII_SIZE;
            for (int ch = 0; ch < ASCII_SIZE; ch++) {
                int v = uRow[ch];
                if (v != 0) {
                    failArr[v] = dfa[fBase + ch];
                    dfa[uBase + ch] = v;
                    queue.add(v);
                } else {
                    dfa[uBase + ch] = dfa[fBase + ch];
                }
            }
            if (hasNonAscii && trieNonAscii.get(u) != null) {
                for (Map.Entry<Character, Integer> entry : trieNonAscii.get(u).entrySet()) {
                    char ch = entry.getKey();
                    int v = entry.getValue();
                    int k = f;
                    while (k != 0) {
                        Map<Character, Integer> km = trieNonAscii.get(k);
                        if (km != null && km.containsKey(ch)) break;
                        k = failArr[k];
                    }
                    Map<Character, Integer> km = trieNonAscii.get(k);
                    failArr[v] = (km != null && km.containsKey(ch)) ? km.get(ch) : 0;
                    if (matchArr[failArr[v]]) matchArr[v] = true;
                    queue.add(v);
                }
            }
        }

        // Encode match states as negative indices inside the ASCII DFA so the inner loop has 1 branch.
        for (int i = 0; i < dfa.length; i++) {
            int target = dfa[i];
            if (matchArr[target]) dfa[i] = -1;
        }

        Map<Character, Integer>[] nonAsciiArr = null;
        if (hasNonAscii) {
            nonAsciiArr = new Map[numStates];
            for (int i = 0; i < numStates; i++) nonAsciiArr[i] = trieNonAscii.get(i);
        }

        return new LiteralFastFilter(false, false, minLen, dfa,
            hasNonAscii ? failArr : null, hasNonAscii ? matchArr : null, nonAsciiArr);
    }

    /** Zero-allocation O(N) check. Returns false only when guaranteed no pattern matches. */
    boolean mightMatch(CharSequence text) {
        if (empty || text == null) return false;
        if (bypass) return true;
        int len = text.length();
        if (len < minLength) return false;
        int[] dfa = this.asciiDfa;
        Map<Character, Integer>[] nonAscii = this.nonAsciiNext;
        int state = 0;
        if (nonAscii == null) {
            for (int i = 0; i < len; i++) {
                char c = text.charAt(i);
                if (c < ASCII_SIZE) {
                    int lc = (c >= 'A' && c <= 'Z') ? (c | 32) : c;
                    state = dfa[(state << 7) | lc];
                    if (state < 0) return true;
                } else {
                    if (isSpecialCaseFoldChar(c)) return true;
                    state = 0;
                }
            }
            return false;
        }
        int[] failArr = this.fail;
        boolean[] matchArr = this.match;
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c < ASCII_SIZE) {
                int lc = (c >= 'A' && c <= 'Z') ? (c | 32) : c;
                state = dfa[(state << 7) | lc];
                if (state < 0) return true;
            } else {
                if (isSpecialCaseFoldChar(c)) return true;
                char lc = Character.toLowerCase(c);
                while (state != 0) {
                    Map<Character, Integer> map = nonAscii[state];
                    if (map != null && map.containsKey(lc)) break;
                    state = failArr[state];
                }
                Map<Character, Integer> map = nonAscii[state];
                Integer next = map != null ? map.get(lc) : null;
                state = next != null ? next : 0;
                if (matchArr[state]) return true;
            }
        }
        return false;
    }

    private static char normalizeChar(char c, boolean unicodeCase) {
        if (c >= 'A' && c <= 'Z') return (char) (c | 32);
        return unicodeCase && c >= ASCII_SIZE ? Character.toLowerCase(c) : c;
    }

    /** Conservative check for characters with non-1:1 Unicode case folding (İ, ı, ß, ſ, K, surrogates). */
    private static boolean isSpecialCaseFoldChar(char c) {
        return c == '\u0130' || c == '\u0131' || c == '\u00DF' || c == '\u017F' || c == '\u212A'
            || Character.isSurrogate(c);
    }
}
