package livehider.text;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class LiteralFastFilterTest {
    @Test void matchesAsciiAndUnicodeCaseInsensitivelyWithZeroFalseNegatives() {
        List<String> words = List.of("play.example.net", "SecretWord", "布吉岛", "Vlyen");
        LiteralFastFilter filter = LiteralFastFilter.compile(words, true);

        assertFalse(filter.mightMatch(""));
        assertFalse(filter.mightMatch("ordinary chat message 12345"));
        assertTrue(filter.mightMatch("Join PLAY.EXAMPLE.NET now!"));
        assertTrue(filter.mightMatch("prefix_secretword_suffix"));
        assertTrue(filter.mightMatch("欢迎来到布吉岛服务器"));
        assertTrue(filter.mightMatch("§a§lVLYEN"));
    }

    @Test void handlesOverlappingPrefixesAndFailureLinks() {
        LiteralFastFilter filter = LiteralFastFilter.compile(List.of("abcde", "bcd", "def"), false);
        assertFalse(filter.mightMatch("abce"));
        assertTrue(filter.mightMatch("abxbcde"));
        assertTrue(filter.mightMatch("xBCDy"));
        assertTrue(filter.mightMatch("abdef"));
    }

    @Test void conservativelyPassesSpecialUnicodeCaseFoldCharacters() {
        LiteralFastFilter filter = LiteralFastFilter.compile(List.of("istanbul", "kelvin"), true);
        // Turkish dotted I (\u0130) and Kelvin sign (\u212A) must never false-negative.
        assertTrue(filter.mightMatch("\u0130stanbul"));
        assertTrue(filter.mightMatch("\u212Aelvin"));
    }

    @Test void agreesWithRegexPatternAcrossLargePlayerRoster() {
        List<String> roster = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            roster.add("PlayerName_" + i);
        }
        LiteralFastFilter filter = LiteralFastFilter.compile(roster, false);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < roster.size(); i++) {
            if (i > 0) sb.append('|');
            sb.append(Pattern.quote(roster.get(i)));
        }
        Pattern pattern = Pattern.compile("(?:" + sb + ")", Pattern.CASE_INSENSITIVE);

        String[] samples = {
            "Normal sidebar score: 12345",
            "Coins: 99,999 | Lobby #4",
            "Welcome to the server!",
            "Killed by PLAYERNAME_199 with Diamond Sword",
            "playername_0 joined the game",
            "PlayerName_200 is not in roster"
        };
        for (String sample : samples) {
            boolean regexMatched = pattern.matcher(sample).find();
            if (regexMatched) {
                assertTrue(filter.mightMatch(sample), "False negative on: " + sample);
            } else {
                assertFalse(filter.mightMatch(sample), "Unexpected false positive on: " + sample);
            }
        }
    }
}
