package kz.gpt.qazaq;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import lombok.extern.slf4j.Slf4j;
import org.telegram.telegrambots.bots.TelegramLongPollingBot;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.commands.SetMyCommands;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.commands.BotCommand;
import org.telegram.telegrambots.meta.api.objects.Chat;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboard;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;

import java.io.InputStreamReader;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

@Slf4j
public class BotService extends TelegramLongPollingBot {
    private static final String PLAY_COMMAND = "/play";
    private static final String REPORT_COMMAND = "/report";
    private static final String START_COMMAND = "/start";

    private final String botUsername;
    private final String botToken;
    private final List<Word> words;
    private final Map<String, GameState> gameByMessage = new ConcurrentHashMap<>();
    private final Map<Long, UserState> userStateByChat = new ConcurrentHashMap<>();
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final Path stateFile = Paths.get("data", "bot-state.json");
    private final Object stateLock = new Object();

    public BotService(String botUsername, String botToken) {
        this.botUsername = botUsername;
        this.botToken = botToken;
        this.words = loadWords();
        loadState();
    }

    @Override
    public String getBotUsername() {
        return botUsername;
    }

    @Override
    public String getBotToken() {
        return botToken;
    }

    @Override
    public void onUpdateReceived(Update update) {
        if (update == null) {
            return;
        }

        if (update.getCallbackQuery() != null) {
            handleCallback(update);
            return;
        }

        if (update.getMessage() == null || update.getMessage().getText() == null) {
            return;
        }

        String text = update.getMessage().getText().trim();
        long chatId = update.getMessage().getChatId();
        rememberDisplayName(chatId, resolveDisplayName(update.getMessage().getFrom(), update.getMessage().getChat()));

        if (isReportCommand(text)) {
            sendText(chatId, buildReport(chatId), buildCommandKeyboard());
            return;
        }

        if (isPlayCommand(text) || isStartCommand(text)) {
            startRound(chatId);
            return;
        }

        sendText(chatId, "Use the buttons below or type /play to start.", buildCommandKeyboard());
    }

    private boolean isPlayCommand(String text) {
        String lowered = text.toLowerCase(Locale.ROOT);
        return lowered.equals(PLAY_COMMAND) || lowered.equals("play");
    }

    private boolean isReportCommand(String text) {
        String lowered = text.toLowerCase(Locale.ROOT);
        return lowered.equals(REPORT_COMMAND) || lowered.equals("report");
    }

    private boolean isStartCommand(String text) {
        String lowered = text.toLowerCase(Locale.ROOT);
        return lowered.equals(START_COMMAND) || lowered.equals("start");
    }

    private Word randomWord() {
        return words.get(ThreadLocalRandom.current().nextInt(words.size()));
    }

    private List<Word> loadWords() {
        try {
            java.io.InputStream stream = this.getClass().getClassLoader().getResourceAsStream("words.json");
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

    private Message sendText(long chatId, String text, ReplyKeyboard keyboard) {
        SendMessage message = new SendMessage(String.valueOf(chatId), text);
        message.setReplyMarkup(keyboard);
        try {
            return execute(message);
        } catch (TelegramApiException e) {
            log.error("Failed to send message", e);
            return null;
        }
    }

    private void sendText(long chatId, String text) {
        sendText(chatId, text, null);
    }

    private void startRound(long chatId) {
        Word word = randomWord();
        Message sentMessage = sendText(chatId, word.noun, buildGenderKeyboard(null, null));
        if (sentMessage != null) {
            gameByMessage.put(messageKey(chatId, sentMessage.getMessageId()), new GameState(word));
        }
    }

    public void registerCommands() {
        List<BotCommand> commands = new ArrayList<>();
        commands.add(new BotCommand(PLAY_COMMAND, "Start a new game"));
        commands.add(new BotCommand(REPORT_COMMAND, "Show your score"));

        try {
            execute(new SetMyCommands(commands, null, null));
        } catch (TelegramApiException e) {
            log.error("Failed to register bot commands", e);
        }
    }

    private ReplyKeyboardMarkup buildCommandKeyboard() {
        KeyboardRow row = new KeyboardRow();
        row.add(PLAY_COMMAND);
        row.add(REPORT_COMMAND);

        ReplyKeyboardMarkup keyboard = new ReplyKeyboardMarkup();
        List<KeyboardRow> rows = new ArrayList<>();
        rows.add(row);
        keyboard.setKeyboard(rows);
        keyboard.setResizeKeyboard(true);
        keyboard.setSelective(true);
        keyboard.setIsPersistent(true);
        keyboard.setOneTimeKeyboard(false);
        return keyboard;
    }

    private InlineKeyboardMarkup buildGenderKeyboard(String selected, Boolean correct) {
        InlineKeyboardButton der = new InlineKeyboardButton(labelFor("der", selected, correct));
        der.setCallbackData("gender:der");
        InlineKeyboardButton die = new InlineKeyboardButton(labelFor("die", selected, correct));
        die.setCallbackData("gender:die");
        InlineKeyboardButton das = new InlineKeyboardButton(labelFor("das", selected, correct));
        das.setCallbackData("gender:das");

        List<InlineKeyboardButton> row = new ArrayList<>();
        row.add(der);
        row.add(die);
        row.add(das);
        List<List<InlineKeyboardButton>> rows = new ArrayList<>();
        rows.add(row);

        InlineKeyboardMarkup markup = new InlineKeyboardMarkup();
        markup.setKeyboard(rows);
        return markup;
    }

    private String labelFor(String value, String selected, Boolean correct) {
        if (selected == null || correct == null) {
            return value;
        }
        if (value.equalsIgnoreCase(selected)) {
            return (correct ? "✅ " : "❌ ") + value;
        }
        return value;
    }

    private void handleCallback(Update update) {
        String data = update.getCallbackQuery().getData();
        if (data == null || !data.startsWith("gender:")) {
            return;
        }

        String gender = data.substring("gender:".length()).toLowerCase(Locale.ROOT);
        long chatId = update.getCallbackQuery().getMessage().getChatId();
        Integer messageId = update.getCallbackQuery().getMessage().getMessageId();
        rememberDisplayName(chatId, resolveDisplayName(update.getCallbackQuery().getFrom(), null));

        String messageKey = messageKey(chatId, messageId);
        GameState state = gameByMessage.get(messageKey);
        if (state == null) {
            answerCallback(update.getCallbackQuery().getId(), "Already answered");
            return;
        }

        boolean genderOk = gender.equalsIgnoreCase(state.word.gender);
        String translation = state.word.spanish;
        String suffix = (translation != null && !translation.trim().isEmpty()) ? " (" + translation + ")" : "";
        UserState userState = getOrCreateUserState(chatId);
        int previousScore = userState.score;
        userState.total++;
        if (genderOk) {
            userState.correct++;
            userState.score = previousScore + 12;
        } else {
            userState.wrong++;
        }

        String text = state.word.gender + " " + state.word.noun + suffix;

        try {
            EditMessageText edit = new EditMessageText();
            edit.setChatId(String.valueOf(chatId));
            edit.setMessageId(messageId);
            edit.setText(text);
            edit.setReplyMarkup(buildGenderKeyboard(gender, genderOk));
            execute(edit);
            saveState();

            if (genderOk) {
                answerCallback(update.getCallbackQuery().getId(), "Score: " + previousScore + " +12 = " + userState.score);
            } else {
                answerCallback(update.getCallbackQuery().getId(), "");
            }
        } catch (TelegramApiException e) {
            log.error("Failed to handle callback", e);
        } finally {
            gameByMessage.remove(messageKey);
        }

        startRound(chatId);
    }

    private void answerCallback(String callbackQueryId, String text) {
        AnswerCallbackQuery answer = new AnswerCallbackQuery();
        answer.setCallbackQueryId(callbackQueryId);
        if (text != null && !text.trim().isEmpty()) {
            answer.setText(text);
            answer.setShowAlert(false);
        }
        try {
            execute(answer);
        } catch (TelegramApiException e) {
            log.error("Failed to answer callback", e);
        }
    }

    private String buildReport(long chatId) {
        UserState state = getOrCreateUserState(chatId);
        Ranking ranking = buildRanking(chatId);
        return "Report\nTotal: " + state.total
                + "\nCorrect: " + state.correct
                + "\nWrong: " + state.wrong
                + "\nScore: " + state.score
                + "\nPlace: " + ranking.place + "/" + ranking.totalUsers
                + buildTopTen();
    }

    private Ranking buildRanking(long chatId) {
        UserState current = getOrCreateUserState(chatId);
        int place = 1;
        for (UserState userState : userStateByChat.values()) {
            if (userState.score > current.score) {
                place++;
            }
        }
        return new Ranking(place, userStateByChat.size());
    }

    private String buildTopTen() {
        List<Map.Entry<Long, UserState>> leaderboard = new ArrayList<>(userStateByChat.entrySet());
        leaderboard.sort(Comparator
                .comparingInt((Map.Entry<Long, UserState> entry) -> entry.getValue().score)
                .reversed()
                .thenComparingLong(Map.Entry::getKey));

        StringBuilder builder = new StringBuilder("\nTop 10:");
        int limit = Math.min(10, leaderboard.size());
        for (int i = 0; i < limit; i++) {
            Map.Entry<Long, UserState> entry = leaderboard.get(i);
            builder.append("\n")
                    .append(i + 1)
                    .append(". ")
                    .append(displayName(entry.getKey(), entry.getValue()))
                    .append(" - ")
                    .append(entry.getValue().score);
        }
        return builder.toString();
    }

    private void rememberDisplayName(long chatId, String displayName) {
        String normalizedName = blankToNull(displayName);
        if (normalizedName == null) {
            return;
        }

        UserState state = getOrCreateUserState(chatId);
        if (!normalizedName.equals(state.name)) {
            state.name = normalizedName;
            saveState();
        }
    }

    private String resolveDisplayName(User user, Chat chat) {
        String fromUser = formatUserName(user);
        if (fromUser != null) {
            return fromUser;
        }
        if (chat == null) {
            return null;
        }

        String title = blankToNull(chat.getTitle());
        if (title != null) {
            return title;
        }

        String userName = blankToNull(chat.getUserName());
        if (userName != null) {
            return "@" + userName;
        }

        String firstName = blankToNull(chat.getFirstName());
        String lastName = blankToNull(chat.getLastName());
        if (firstName != null && lastName != null) {
            return firstName + " " + lastName;
        }
        return firstName != null ? firstName : lastName;
    }

    private String formatUserName(User user) {
        if (user == null) {
            return null;
        }

        String firstName = blankToNull(user.getFirstName());
        String lastName = blankToNull(user.getLastName());
        if (firstName != null && lastName != null) {
            return firstName + " " + lastName;
        }
        if (firstName != null) {
            return firstName;
        }
        if (lastName != null) {
            return lastName;
        }

        String userName = blankToNull(user.getUserName());
        return userName == null ? null : "@" + userName;
    }

    private String blankToNull(String value) {
        return value == null || value.trim().isEmpty() ? null : value;
    }

    private UserState getOrCreateUserState(long chatId) {
        return userStateByChat.computeIfAbsent(chatId, ignored -> new UserState());
    }

    private String displayName(long chatId, UserState state) {
        String name = state == null ? null : blankToNull(state.name);
        return name != null ? name : "Chat " + chatId;
    }

    private String messageKey(long chatId, int messageId) {
        return chatId + ":" + messageId;
    }

    private void loadState() {
        synchronized (stateLock) {
            if (!Files.exists(stateFile)) {
                return;
            }

            try (Reader reader = Files.newBufferedReader(stateFile, StandardCharsets.UTF_8)) {
                PersistedState persistedState = gson.fromJson(reader, PersistedState.class);
                if (persistedState != null && persistedState.users != null) {
                    userStateByChat.clear();
                    userStateByChat.putAll(persistedState.users);
                }
            } catch (Exception e) {
                log.error("Failed to load bot state from {}", stateFile.toAbsolutePath(), e);
            }
        }
    }

    private void saveState() {
        synchronized (stateLock) {
            PersistedState persistedState = new PersistedState();
            persistedState.users = new ConcurrentHashMap<>(userStateByChat);

            try {
                Path parent = stateFile.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }

                Path tempFile = stateFile.resolveSibling(stateFile.getFileName() + ".tmp");
                try (Writer writer = Files.newBufferedWriter(tempFile, StandardCharsets.UTF_8)) {
                    gson.toJson(persistedState, writer);
                }

                moveStateFile(tempFile, stateFile);
            } catch (Exception e) {
                log.error("Failed to save bot state to {}", stateFile.toAbsolutePath(), e);
            }
        }
    }

    private void moveStateFile(Path source, Path target) throws Exception {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static class GameState {
        private final Word word;

        private GameState(Word word) {
            this.word = word;
        }
    }

    private static class Ranking {
        private final int place;
        private final int totalUsers;

        private Ranking(int place, int totalUsers) {
            this.place = place;
            this.totalUsers = totalUsers;
        }
    }

    private static class UserState {
        private String name;
        private int score;
        private int total;
        private int correct;
        private int wrong;
    }

    private static class PersistedState {
        private Map<Long, UserState> users = new ConcurrentHashMap<>();
    }
}
