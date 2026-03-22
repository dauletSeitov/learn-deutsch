package kz.gpt.qazaq;

import lombok.Data;

@Data
public class Ranking {
    private final int place;
    private final int totalUsers;

    public Ranking(int place, int totalUsers) {
        this.place = place;
        this.totalUsers = totalUsers;
    }
}
