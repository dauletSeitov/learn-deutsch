package kz.gpt.qazaq;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

final class WordStorage {
    private static final Type WORD_LIST_TYPE = new TypeToken<List<Word>>() {
    }.getType();

    private final Gson gson = new Gson();
    private final Path wordsFile;

    WordStorage(Path wordsFile) {
        this.wordsFile = wordsFile;
    }

    List<Word> loadWords() throws IOException {
        if (Files.exists(wordsFile)) {
            try (Reader reader = Files.newBufferedReader(wordsFile, StandardCharsets.UTF_8)) {
                return parseWords(reader);
            }
        }

        try (InputStream stream = WordStorage.class.getClassLoader().getResourceAsStream("words.json")) {
            if (stream == null) {
                throw new IllegalStateException("words.json not found in resources");
            }
            try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return parseWords(reader);
            }
        }
    }

    List<Word> saveUploadedWords(String content) throws java.io.IOException {
        List<Word> uploadedWords = parseWords(new java.io.StringReader(content));

        Path parent = wordsFile.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.write(wordsFile, content.getBytes(StandardCharsets.UTF_8));
        return uploadedWords;
    }

    private List<Word> parseWords(Reader reader) {
        List<Word> parsedWords = gson.fromJson(reader, WORD_LIST_TYPE);
        if (parsedWords == null || parsedWords.isEmpty()) {
            throw new IllegalArgumentException("words.json is empty");
        }
        for (Word word : parsedWords) {
            if (word == null
                    || isBlank(word.noun)
                    || isBlank(word.gender)
                    || isBlank(word.spanish)) {
                throw new IllegalArgumentException("words.json contains invalid entries");
            }
        }
        return parsedWords;
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
