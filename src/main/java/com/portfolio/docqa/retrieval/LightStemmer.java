package com.portfolio.docqa.retrieval;

import java.util.List;

/**
 * Lightweight deterministic two-pass stemmer for English and Portuguese tokens:
 * pass 1 removes common plural inflection; pass 2 removes common derivational suffixes.
 */
public final class LightStemmer {

    private static final String[] PLURAL_SUFFIXES = {"oes", "ais", "eis", "ies", "es", "s"};
    private static final String[] DERIVATIONAL_SUFFIXES = {
            "amento", "imento", "acoes", "icoes", "mente", "acao", "icao",
            "ation", "ition", "ment", "ness", "able", "ible", "ing", "ied", "ed"
    };

    private LightStemmer() {
    }

    public static String stem(String token) {
        if (token == null || token.length() <= 4) {
            return token;
        }
        String current = stripFirst(token, DERIVATIONAL_SUFFIXES);
        current = stripFirst(current, PLURAL_SUFFIXES);
        return stripFirst(current, DERIVATIONAL_SUFFIXES);
    }

    private static String stripFirst(String token, String[] suffixes) {
        for (String suffix : suffixes) {
            if (token.endsWith(suffix) && token.length() - suffix.length() >= 4) {
                return token.substring(0, token.length() - suffix.length());
            }
        }
        return token;
    }

    public static List<String> stemAll(List<String> tokens) {
        return tokens.stream().map(LightStemmer::stem).toList();
    }
}
