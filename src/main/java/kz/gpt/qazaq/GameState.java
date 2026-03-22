package kz.gpt.qazaq;

import lombok.Data;

@Data
public class GameState {
    private final Word word;

    public GameState(Word word) {
        this.word = word;
    }
}
