package kz.gpt.qazaq;

import lombok.Data;

@Data
public class UserState {
    private String name;
    private int score;
    private int total;
    private int correct;
    private int wrong;
}
