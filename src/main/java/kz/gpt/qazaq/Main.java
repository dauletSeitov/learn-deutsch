package kz.gpt.qazaq;


import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import lombok.extern.slf4j.Slf4j;
import org.telegram.telegrambots.meta.TelegramBotsApi;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.updatesreceivers.DefaultBotSession;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

@Slf4j
public class Main {
    private static final Path STATE_FILE = Paths.get("data", "bot-state.json");

    public static void main(String[] args) throws TelegramApiException {
        YamlConfigReader configReader = new YamlConfigReader("application.yml");
        String botToken = configReader.getValue("telegram.bot.token");
        String botUsername = configReader.getValue("telegram.bot.username");
        Long alertChatId = Long.parseLong(configReader.getValue("telegram.alert.chat-id"));
        List<Word> words = loadWords();
        Map<Long, UserState> userStateByChat = loadState();

        BotService botService = new BotService(botUsername, botToken, alertChatId, words, userStateByChat);
        TelegramBotsApi telegramBotsApi = new TelegramBotsApi(DefaultBotSession.class);
        telegramBotsApi.registerBot(botService);
        botService.registerCommands();
        log.info("service started");
    }

    private static List<Word> loadWords() {
        try {
            InputStream stream = Main.class.getClassLoader().getResourceAsStream("words.json");
            if (stream == null) {
                throw new IllegalStateException("words.json not found in resources");
            }
            try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return new Gson().fromJson(reader, new TypeToken<List<Word>>() {
                }.getType());
            }
        } catch (Exception e) {
            throw new RuntimeException("Failed to load words.json", e);
        }
    }

    private static Map<Long, UserState> loadState() {
        if (!Files.exists(STATE_FILE)) {
            return null;
        }

        try (Reader reader = Files.newBufferedReader(STATE_FILE, StandardCharsets.UTF_8)) {
            PersistedState persistedState = new Gson().fromJson(reader, PersistedState.class);
            if (persistedState == null || persistedState.getUsers() == null) {
                return null;
            }
            return persistedState.getUsers();
        } catch (Exception e) {
            log.error("Failed to load bot state from {}", STATE_FILE.toAbsolutePath(), e);
            return null;
        }
    }
}
