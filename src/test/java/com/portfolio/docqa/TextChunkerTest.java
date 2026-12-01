package com.portfolio.docqa;

import com.portfolio.docqa.retrieval.TextChunker;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TextChunkerTest {

    @Test
    void splitsLongTextWithOverlapAndValidOffsets() {
        TextChunker chunker = new TextChunker(120, 30);
        String text = "First sentence explains backup retention for production databases. "
                + "Second sentence details daily snapshots stored in encrypted cold storage. "
                + "Third sentence defines the quarterly restore drill verified by operations. "
                + "Fourth sentence states recovery point objective is fifteen minutes.";

        List<TextChunker.ChunkSlice> chunks = chunker.split(text);
        assertThat(chunks.size()).isGreaterThanOrEqualTo(3);
        for (int i = 0; i < chunks.size(); i++) {
            assertThat(chunks.get(i).index()).isEqualTo(i);
            assertThat(chunks.get(i).content()).isNotBlank();
            assertThat(chunks.get(i).endOffset()).isGreaterThan(chunks.get(i).startOffset());
        }
    }

    @Test
    void returnsEmptyListForBlankText() {
        TextChunker chunker = new TextChunker(200, 40);
        assertThat(chunker.split("   \n\t  ")).isEmpty();
    }
}
