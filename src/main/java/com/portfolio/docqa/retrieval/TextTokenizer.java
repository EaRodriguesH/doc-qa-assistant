package com.portfolio.docqa.retrieval;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class TextTokenizer {

    private static final Pattern TOKEN_PATTERN = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final Pattern DIACRITICS = Pattern.compile("\\p{InCombiningDiacriticalMarks}+");

    private static final Set<String> STOPWORDS = Set.of(
            // English
            "a", "an", "and", "are", "as", "at", "be", "by", "do", "does", "for", "from",
            "has", "have", "how", "i", "in", "is", "it", "of", "on", "or", "that", "the",
            "this", "to", "was", "we", "what", "when", "where", "which", "who", "with", "you",
            // Portuguese (excluding tokens already listed above: "as", "do")
            "o", "os", "um", "uma", "de", "da", "das", "dos", "e", "em", "no", "na",
            "nos", "nas", "para", "por", "com", "como", "qual", "quais", "que", "se", "ao", "aos"
    );

    private TextTokenizer() {
    }

    public static List<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String folded = DIACRITICS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD))
                .replaceAll("")
                .toLowerCase(Locale.ROOT);
        Matcher matcher = TOKEN_PATTERN.matcher(folded);
        List<String> tokens = new ArrayList<>();
        while (matcher.find()) {
            String tok = matcher.group();
            if (tok.length() >= 2 && !STOPWORDS.contains(tok)) {
                tokens.add(tok);
            }
        }
        return tokens;
    }
}
