package kz.gpt.qazaq;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import lombok.extern.slf4j.Slf4j;
import org.telegram.telegrambots.bots.TelegramLongPollingBot;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.commands.SetMyCommands;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.Chat;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.commands.BotCommand;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboard;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ReplyKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.KeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

@Slf4j
public class BotService extends TelegramLongPollingBot {
    private static final String PLAY_COMMAND = "/play";
    private static final String REPORT_COMMAND = "/report";
    private static final String START_COMMAND = "/start";
    private static final String CHAT_ID_COMMAND = "/chatid";
    private static final int TELEGRAM_MESSAGE_LIMIT = 4000;

    private final String botUsername;
    private final String botToken;
    private final Long alertChatId;
    private final List<Word> words;
    private final Map<String, GameState> gameByMessage = new ConcurrentHashMap<>();
    private final Map<Long, UserState> userStateByChat = new ConcurrentHashMap<>();
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final Path stateFile = Paths.get("data", "bot-state.json");
    private final Object stateLock = new Object();

    public BotService(String botUsername, String botToken, Long alertChatId, List<Word> words, Map<Long, UserState> userStateByChat) {
        this.botUsername = botUsername;
        this.botToken = botToken;
        this.alertChatId = alertChatId;
        this.words = words;
        if (userStateByChat != null) {
            this.userStateByChat.putAll(userStateByChat);
        }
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
        try {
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
            User fromUser = update.getMessage().getFrom();
            rememberDisplayName(chatId, resolveDisplayName(update.getMessage().getFrom(), update.getMessage().getChat()));

            if (isChatIdCommand(text)) {
                sendText(chatId, buildChatDebugMessage(chatId, fromUser), buildCommandKeyboard());
                return;
            }

            if (isReportCommand(text)) {
                sendText(chatId, buildReport(chatId), buildCommandKeyboard());
                return;
            }

            if (isPlayCommand(text) || isStartCommand(text)) {
                startRound(chatId);
                return;
            }

            sendText(chatId, "Use the buttons below or type /play to start.", buildCommandKeyboard());
        } catch (Exception e) {
            try {
                notifyError("onUpdateReceived failed", e, resolveUser(update), resolveChatId(update));
            } catch (TelegramApiException ex) {
                log.error("on sending exception report to alert chat happened error. user: {} chatId: {}", resolveUser(update), resolveChatId(update), e);
            }
        }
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

    private boolean isChatIdCommand(String text) {
        String lowered = text.toLowerCase(Locale.ROOT);
        return lowered.equals(CHAT_ID_COMMAND) || lowered.equals("chatid");
    }

    private String buildChatDebugMessage(long chatId, User user) {
        String username = user == null || user.getUserName() == null || user.getUserName().trim().isEmpty()
                ? "(none)"
                : "@" + user.getUserName();
        String userId = user == null || user.getId() == null ? "(none)" : String.valueOf(user.getId());

        return "chatId: " + chatId
                + "\nuserId: " + userId
                + "\nusername: " + username;
    }

    private Word randomWord() {
        return words.get(ThreadLocalRandom.current().nextInt(words.size()));
    }

    private Message sendText(long chatId, String text, ReplyKeyboard keyboard) throws TelegramApiException {
        SendMessage message = new SendMessage(String.valueOf(chatId), text);
        message.setReplyMarkup(keyboard);

        return execute(message);

    }


    private void startRound(long chatId) throws TelegramApiException {
        Word word = randomWord();
        Message sentMessage = sendText(chatId, word.noun, buildGenderKeyboard(null, null));
        if (sentMessage != null) {
            gameByMessage.put(messageKey(chatId, sentMessage.getMessageId()), new GameState(word));
        }
    }

    public void registerCommands() throws TelegramApiException {
        List<BotCommand> commands = new ArrayList<>();
        commands.add(new BotCommand(PLAY_COMMAND, "Start a new game"));
        commands.add(new BotCommand(REPORT_COMMAND, "Show your score"));
        execute(new SetMyCommands(commands, null, null));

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

    private void handleCallback(Update update) throws Exception {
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

        Word word = state.getWord();
        boolean genderOk = gender.equalsIgnoreCase(word.gender);
        String translation = word.spanish;
        String suffix = (translation != null && !translation.trim().isEmpty()) ? " (" + translation + ")" : "";
        UserState userState = getOrCreateUserState(chatId);
        int previousScore = userState.getScore();
        userState.setTotal(userState.getTotal() + 1);
        if (genderOk) {
            userState.setCorrect(userState.getCorrect() + 1);
            userState.setScore(previousScore + 12);
        } else {
            userState.setWrong(userState.getWrong() + 1);
        }

        String text = word.gender + " " + word.noun + suffix;

        try {
            EditMessageText edit = new EditMessageText();
            edit.setChatId(String.valueOf(chatId));
            edit.setMessageId(messageId);
            edit.setText(text);
            edit.setReplyMarkup(buildGenderKeyboard(gender, genderOk));
            execute(edit);
            saveState();

            if (genderOk) {
                answerCallback(update.getCallbackQuery().getId(), "Score: " + previousScore + " +12 = " + userState.getScore());
            } else {
                answerCallback(update.getCallbackQuery().getId(), "");
            }
        } finally {
            gameByMessage.remove(messageKey);
        }

        startRound(chatId);
    }

    private void answerCallback(String callbackQueryId, String text) throws TelegramApiException {
        AnswerCallbackQuery answer = new AnswerCallbackQuery();
        answer.setCallbackQueryId(callbackQueryId);
        if (text != null && !text.trim().isEmpty()) {
            answer.setText(text);
            answer.setShowAlert(false);
        }
        execute(answer);
    }


    private void notifyError(String context, Throwable throwable, User user, Long chatId) throws TelegramApiException {
        if (alertChatId == null) {
            return;
        }
        for (String message : buildErrorMessages(context, throwable, user, chatId)) {
            execute(new SendMessage(String.valueOf(alertChatId), message));
        }
    }

    private List<String> buildErrorMessages(String context, Throwable throwable, User user, Long chatId) {
        List<String> messages = new ArrayList<>();
        StringBuilder header = new StringBuilder("BotService error\n").append(context);
        if (chatId != null) {
            header.append("\nchatId: ").append(chatId);
        }
        if (user != null) {
            if (user.getId() != null) {
                header.append("\nuserId: ").append(user.getId());
            }
            header.append("\nusername: ").append(formatUsername(user));
        }
        messages.add(header.toString());

        String stackTrace = stackTraceOf(throwable);
        if (stackTrace == null || stackTrace.trim().isEmpty()) {
            return messages;
        }

        for (int start = 0; start < stackTrace.length(); start += TELEGRAM_MESSAGE_LIMIT) {
            int end = Math.min(stackTrace.length(), start + TELEGRAM_MESSAGE_LIMIT);
            messages.add(stackTrace.substring(start, end));
        }
        return messages;
    }

    private String stackTraceOf(Throwable throwable) {
        if (throwable == null) {
            return "";
        }

        StringWriter stringWriter = new StringWriter();
        PrintWriter printWriter = new PrintWriter(stringWriter);
        throwable.printStackTrace(printWriter);
        printWriter.flush();
        return stringWriter.toString();
    }

    private User resolveUser(Update update) {
        if (update == null) {
            return null;
        }
        if (update.getMessage() != null) {
            return update.getMessage().getFrom();
        }
        if (update.getCallbackQuery() != null) {
            return update.getCallbackQuery().getFrom();
        }
        return null;
    }

    private Long resolveChatId(Update update) {
        if (update == null) {
            return null;
        }
        if (update.getMessage() != null) {
            return update.getMessage().getChatId();
        }
        if (update.getCallbackQuery() != null && update.getCallbackQuery().getMessage() != null) {
            return update.getCallbackQuery().getMessage().getChatId();
        }
        return null;
    }

    private String formatUsername(User user) {
        if (user == null || user.getUserName() == null || user.getUserName().trim().isEmpty()) {
            return "(none)";
        }
        return "@" + user.getUserName();
    }

    private String buildReport(long chatId) {
        UserState state = getOrCreateUserState(chatId);
        Ranking ranking = buildRanking(chatId);
        return "Report\nTotal: " + state.getTotal()
                + "\nCorrect: " + state.getCorrect()
                + "\nWrong: " + state.getWrong()
                + "\nScore: " + state.getScore()
                + "\nPlace: " + ranking.getPlace() + "/" + ranking.getTotalUsers()
                + buildTopTen();
    }

    private Ranking buildRanking(long chatId) {
        UserState current = getOrCreateUserState(chatId);
        int place = 1;
        for (UserState userState : userStateByChat.values()) {
            if (userState.getScore() > current.getScore()) {
                place++;
            }
        }
        return new Ranking(place, userStateByChat.size());
    }

    private String buildTopTen() {
        List<Map.Entry<Long, UserState>> leaderboard = new ArrayList<>(userStateByChat.entrySet());
        leaderboard.sort(Comparator
                .comparingInt((Map.Entry<Long, UserState> entry) -> entry.getValue().getScore())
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
                    .append(entry.getValue().getScore());
        }
        return builder.toString();
    }

    private void rememberDisplayName(long chatId, String displayName) throws Exception {
        String normalizedName = blankToNull(displayName);
        if (normalizedName == null) {
            return;
        }

        UserState state = getOrCreateUserState(chatId);
        if (!normalizedName.equals(state.getName())) {
            state.setName(normalizedName);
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
        String name = state == null ? null : blankToNull(state.getName());
        return name != null ? name : "Chat " + chatId;
    }

    private String messageKey(long chatId, int messageId) {
        return chatId + ":" + messageId;
    }

    private void saveState() throws Exception {
        synchronized (stateLock) {
            PersistedState persistedState = new PersistedState();
            persistedState.setUsers(new ConcurrentHashMap<>(userStateByChat));


            Path parent = stateFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }

            Path tempFile = stateFile.resolveSibling(stateFile.getFileName() + ".tmp");
            try (Writer writer = Files.newBufferedWriter(tempFile, StandardCharsets.UTF_8)) {
                gson.toJson(persistedState, writer);
            }

            moveStateFile(tempFile, stateFile);

        }
    }

    private void moveStateFile(Path source, Path target) throws Exception {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

}
