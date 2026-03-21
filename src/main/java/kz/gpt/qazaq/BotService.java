package kz.gpt.qazaq;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import lombok.extern.slf4j.Slf4j;
import org.telegram.telegrambots.bots.TelegramLongPollingBot;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.Chat;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

@Slf4j
public class BotService extends TelegramLongPollingBot {

    private final String botUsername;
    private final String botToken;
    private final List<Word> words;
    private final Map<String, GameState> gameByMessage = new ConcurrentHashMap<>();
    private final Map<Long, Integer> scoreByChat = new ConcurrentHashMap<>();
    private final Map<Long, Stats> statsByChat = new ConcurrentHashMap<>();
    private final Map<Long, String> nameByChat = new ConcurrentHashMap<>();

    public BotService(String botUsername, String botToken) {
        this.botUsername = botUsername;
        this.botToken = botToken;
        this.words = loadWords();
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
            sendText(chatId, buildReport(chatId));
            return;
        }

        if (isPlayCommand(text)) {
            Word word = randomWord();
            Message sentMessage = sendText(chatId, word.noun, buildGenderKeyboard(null, null));
            if (sentMessage != null) {
                gameByMessage.put(messageKey(chatId, sentMessage.getMessageId()), new GameState(word));
            }
        }
    }

    private boolean isPlayCommand(String text) {
        String lowered = text.toLowerCase(Locale.ROOT);
        return lowered.equals("/play") || lowered.equals("/start") || lowered.equals("play") || lowered.equals("start");
    }

    private boolean isReportCommand(String text) {
        String lowered = text.toLowerCase(Locale.ROOT);
        return lowered.equals("/report") || lowered.equals("report");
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

    private Message sendText(long chatId, String text, InlineKeyboardMarkup keyboard) {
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

    private static class GameState {
        private final Word word;

        private GameState(Word word) {
            this.word = word;
        }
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
        Stats stats = statsByChat.computeIfAbsent(chatId, k -> new Stats());
        stats.total++;
        if (genderOk) {
            stats.correct++;
        } else {
            stats.wrong++;
        }

        String text = state.word.gender + " " + state.word.noun + (genderOk ? " ✅" : " ❌") + suffix;

        try {
            EditMessageText edit = new EditMessageText();
            edit.setChatId(String.valueOf(chatId));
            edit.setMessageId(messageId);
            edit.setText(text);
            edit.setReplyMarkup(buildGenderKeyboard(gender, genderOk));
            execute(edit);

            if (genderOk) {
                int previous = scoreByChat.getOrDefault(chatId, 0);
                int updated = previous + 12;
                scoreByChat.put(chatId, updated);
                answerCallback(update.getCallbackQuery().getId(), "Score: " + previous + " +12 = " + updated);
            } else {
                answerCallback(update.getCallbackQuery().getId(), "");
            }
        } catch (TelegramApiException e) {
            log.error("Failed to handle callback", e);
        } finally {
            gameByMessage.remove(messageKey);
        }
    }

    private String messageKey(long chatId, int messageId) {
        return chatId + ":" + messageId;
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
        Stats stats = statsByChat.get(chatId);
        int total = stats == null ? 0 : stats.total;
        int correct = stats == null ? 0 : stats.correct;
        int wrong = stats == null ? 0 : stats.wrong;
        int score = scoreByChat.getOrDefault(chatId, 0);
        Ranking ranking = buildRanking(chatId);
        return "Report\nTotal: " + total
                + "\nCorrect: " + correct
                + "\nWrong: " + wrong
                + "\nScore: " + score
                + "\nPlace: " + ranking.place + "/" + ranking.totalUsers
                + buildTopTen(chatId);
    }

    private Ranking buildRanking(long chatId) {
        Set<Long> users = new HashSet<>();
        users.add(chatId);
        users.addAll(scoreByChat.keySet());
        users.addAll(statsByChat.keySet());

        int score = scoreByChat.getOrDefault(chatId, 0);
        int place = 1;
        for (Long userChatId : users) {
            if (scoreByChat.getOrDefault(userChatId, 0) > score) {
                place++;
            }
        }
        return new Ranking(place, users.size());
    }

    private String buildTopTen(long chatId) {
        Set<Long> users = new HashSet<>();
        users.add(chatId);
        users.addAll(scoreByChat.keySet());
        users.addAll(statsByChat.keySet());

        List<Long> leaderboard = new ArrayList<>(users);
        leaderboard.sort(Comparator
                .comparingInt((Long userChatId) -> scoreByChat.getOrDefault(userChatId, 0))
                .reversed()
                .thenComparingLong(Long::longValue));

        StringBuilder builder = new StringBuilder("\nTop 10:");
        int limit = Math.min(10, leaderboard.size());
        for (int i = 0; i < limit; i++) {
            long userChatId = leaderboard.get(i);
            builder.append("\n")
                    .append(i + 1)
                    .append(". ")
                    .append(userChatId == chatId ? "You" : nameByChat.getOrDefault(userChatId, String.valueOf(userChatId)))
                    .append(" - ")
                    .append(scoreByChat.getOrDefault(userChatId, 0));
        }
        return builder.toString();
    }

    private void rememberDisplayName(long chatId, String displayName) {
        if (blankToNull(displayName) != null) {
            nameByChat.put(chatId, displayName);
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

    private static class Stats {
        private int total;
        private int correct;
        private int wrong;
    }

    private static class Ranking {
        private final int place;
        private final int totalUsers;

        private Ranking(int place, int totalUsers) {
            this.place = place;
            this.totalUsers = totalUsers;
        }
    }
}
