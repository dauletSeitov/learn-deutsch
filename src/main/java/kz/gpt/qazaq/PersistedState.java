package kz.gpt.qazaq;

import lombok.Data;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Data
public class PersistedState {
    private Map<Long, UserState> users = new ConcurrentHashMap<>();
}
