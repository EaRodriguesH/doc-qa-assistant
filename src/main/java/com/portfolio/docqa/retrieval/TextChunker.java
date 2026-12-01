package com.portfolio.docqa.retrieval;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class TextChunker {

    private final int maxChars;
    private final int overlapChars;

    public TextChunker(@Value("${app.chunking.max-chars:420}") int maxChars,
                       @Value("${app.chunking.overlap-chars:80}") int overlapChars) {
        if (maxChars < 50) {
            throw new IllegalArgumentException("maxChars must be at least 50");
        }
        if (overlapChars < 0 || overlapChars >= maxChars) {
            throw new IllegalArgumentException("overlapChars must be >= 0 and < maxChars");
        }
        this.maxChars = maxChars;
        this.overlapChars = overlapChars;
    }

    public record ChunkSlice(int index, int startOffset, int endOffset, String content) {
    }

    public List<ChunkSlice> split(String rawText) {
        String normalized = rawText.replace("\r\n", "\n").trim();
        if (normalized.isEmpty()) {
            return List.of();
        }
        List<ChunkSlice> slices = new ArrayList<>();
        int len = normalized.length();
        int start = 0;
        int idx = 0;

        while (start < len) {
            int end = Math.min(start + maxChars, len);
            if (end < len) {
                int breakPos = findNaturalBreak(normalized, start, end);
                if (breakPos > start + (maxChars / 2)) {
                    end = breakPos;
                }
            }
            String piece = normalized.substring(start, end).trim();
            if (!piece.isEmpty()) {
                slices.add(new ChunkSlice(idx++, start, end, piece));
            }
            if (end >= len) {
                break;
            }
            int nextStart = Math.max(end - overlapChars, start + 1);
            // Advance to word boundary when possible
            while (nextStart < end && !Character.isWhitespace(normalized.charAt(nextStart - 1)) && nextStart > 0) {
                nextStart++;
            }
            start = nextStart < end ? nextStart : end;
        }
        return slices;
    }

    private int findNaturalBreak(String text, int start, int end) {
        for (int i = end; i > start; i--) {
            char c = text.charAt(i - 1);
            if (c == '\n' || c == '.' || c == '!' || c == '?') {
                return i;
            }
        }
        for (int i = end; i > start; i--) {
            if (Character.isWhitespace(text.charAt(i - 1))) {
                return i;
            }
        }
        return end;
    }
}
