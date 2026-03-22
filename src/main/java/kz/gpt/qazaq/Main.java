package kz.gpt.qazaq;

import lombok.extern.slf4j.Slf4j;
import org.telegram.telegrambots.meta.TelegramBotsApi;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.updatesreceivers.DefaultBotSession;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

@Slf4j
public class Main {
    private static final Path STATE_FILE = Paths.get("data", "bot-state.json");
    private static final Path WORDS_FILE = Paths.get("data", "words.json");

    public static void main(String[] args) throws TelegramApiException, IOException {
        YamlConfigReader configReader = new YamlConfigReader("application.yml");
        String botToken = configReader.getValue("telegram.bot.token");
        String botUsername = configReader.getValue("telegram.bot.username");
        Long alertChatId = Long.parseLong(configReader.getValue("telegram.alert.chat-id"));
        WordStorage wordStorage = new WordStorage(WORDS_FILE);
        Map<Long, UserState> userStateByChat = loadState();

        BotService botService = new BotService(botUsername, botToken, alertChatId, userStateByChat, wordStorage);
        TelegramBotsApi telegramBotsApi = new TelegramBotsApi(DefaultBotSession.class);
        telegramBotsApi.registerBot(botService);
        botService.registerCommands();
        log.info("service started");
    }

    private static Map<Long, UserState> loadState() {
        if (!Files.exists(STATE_FILE)) {
            return null;
        }

        try (Reader reader = Files.newBufferedReader(STATE_FILE, StandardCharsets.UTF_8)) {
            PersistedState persistedState = new com.google.gson.Gson().fromJson(reader, PersistedState.class);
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
