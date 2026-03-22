package kz.gpt.qazaq;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import lombok.extern.slf4j.Slf4j;
import org.telegram.telegrambots.bots.TelegramLongPollingBot;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.GetFile;
import org.telegram.telegrambots.meta.api.methods.commands.SetMyCommands;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.Document;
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

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Writer;
import java.net.URL;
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
    private static final String UPLOAD_WORDS_COMMAND = "/uploadwords";
    private static final int TELEGRAM_MESSAGE_LIMIT = 4000;

    private final String botUsername;
    private final String botToken;
    private final Long alertChatId;
    private final WordStorage wordStorage;
    private volatile List<Word> words;
    private final Map<String, GameState> gameByMessage = new ConcurrentHashMap<>();
    private final Map<Long, UserState> userStateByChat = new ConcurrentHashMap<>();
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final Path stateFile = Paths.get("data", "bot-state.json");
    private final Object stateLock = new Object();

    public BotService(String botUsername, String botToken, Long alertChatId, Map<Long, UserState> userStateByChat, WordStorage wordStorage) throws IOException {
        this.botUsername = botUsername;
        this.botToken = botToken;
        this.alertChatId = alertChatId;
        this.words = wordStorage.loadWords();
        this.wordStorage = wordStorage;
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

            if (isCallbackUpdate(update)) {
                handleCallbackUpdate(update);
                return;
            }

            if (!isMessageUpdate(update)) {
                return;
            }

            Message message = update.getMessage();
            long chatId = message.getChatId();
            User fromUser = message.getFrom();
            rememberDisplayName(chatId, BotServiceUtils.resolveDisplayName(message.getFrom(), message.getChat()));

            if (isUploadWordsMessage(message, fromUser)) {
                handleUploadWords(message, chatId);
                return;
            }

            if (!hasTextMessage(message)) {
                return;
            }

            if (isChatIdCommand(message)) {
                handleChatIdCommand(chatId, fromUser);
                return;
            }

            if (isReportCommand(message)) {
                handleReportCommand(chatId);
                return;
            }

            if (isStartRoundCommand(message)) {
                handleStartRoundCommand(chatId);
                return;
            }

            handleUnknownMessage(chatId);
        } catch (Exception e) {
            log.error("exception occurred. user: {} chatId: {}", BotServiceUtils.resolveUser(update), BotServiceUtils.resolveChatId(update), e);
            try {
                notifyError("onUpdateReceived failed", e, BotServiceUtils.resolveUser(update), BotServiceUtils.resolveChatId(update));
            } catch (TelegramApiException ex) {
                log.error("on sending exception report to alert chat happened error. user: {} chatId: {}", BotServiceUtils.resolveUser(update), BotServiceUtils.resolveChatId(update), e);
            }
        }
    }

    private boolean isCallbackUpdate(Update update) {
        return update.getCallbackQuery() != null;
    }

    private void handleCallbackUpdate(Update update) throws Exception {
        handleCallback(update);
    }

    private boolean isMessageUpdate(Update update) {
        return update.getMessage() != null;
    }

    private boolean hasTextMessage(Message message) {
        return message.getText() != null;
    }

    private boolean isPlayCommand(String text) {
        String lowered = text.toLowerCase(Locale.ROOT);
        return lowered.equals(PLAY_COMMAND) || lowered.equals("play");
    }

    private boolean isPlayCommand(Message message) {
        return isPlayCommand(message.getText().trim());
    }

    private boolean isReportCommand(String text) {
        String lowered = text.toLowerCase(Locale.ROOT);
        return lowered.equals(REPORT_COMMAND) || lowered.equals("report");
    }

    private boolean isReportCommand(Message message) {
        return isReportCommand(message.getText().trim());
    }

    private boolean isStartCommand(String text) {
        String lowered = text.toLowerCase(Locale.ROOT);
        return lowered.equals(START_COMMAND) || lowered.equals("start");
    }

    private boolean isStartCommand(Message message) {
        return isStartCommand(message.getText().trim());
    }

    private boolean isStartRoundCommand(Message message) {
        return isPlayCommand(message) || isStartCommand(message);
    }

    private boolean isChatIdCommand(String text) {
        String lowered = text.toLowerCase(Locale.ROOT);
        return lowered.equals(CHAT_ID_COMMAND) || lowered.equals("chatid");
    }

    private boolean isChatIdCommand(Message message) {
        return isChatIdCommand(message.getText().trim());
    }

    private boolean isUploadWordsCommand(String text) {
        if (text == null) {
            return false;
        }
        String lowered = text.toLowerCase(Locale.ROOT);
        return lowered.equals(UPLOAD_WORDS_COMMAND) || lowered.equals("uploadwords");
    }

    private String resolveUploadCommandText(Message message) {
        if (message.getCaption() != null) {
            return message.getCaption().trim();
        }
        if (message.getText() != null) {
            return message.getText().trim();
        }
        return null;
    }

    private boolean isUploadWordsMessage(Message message, User user) {
        Document document = message.getDocument();
        return document != null
                && isWordsAdmin(user)
                && isUploadWordsCommand(resolveUploadCommandText(message));
    }

    private void handleUploadWords(Message message, long chatId) throws Exception {
        String content = downloadTelegramFileContent(message.getDocument().getFileId());
        List<Word> refreshedWords = wordStorage.saveUploadedWords(content);
        this.words = refreshedWords;
        sendText(chatId, "Words file uploaded. Loaded words: " + words.size(), buildCommandKeyboard());
    }

    private String downloadTelegramFileContent(String fileId) throws Exception {
        GetFile getFileRequest = new GetFile();
        getFileRequest.setFileId(fileId);
        org.telegram.telegrambots.meta.api.objects.File telegramFile = execute(getFileRequest);

        String downloadLink = "https://api.telegram.org/file/bot" + getBotToken() + "/" + telegramFile.getFilePath();
        URL url = new URL(downloadLink);
        StringBuilder content = new StringBuilder();
        char[] buffer = new char[4096];
        int read;
        try (InputStream inputStream = url.openStream();
             InputStreamReader reader = new InputStreamReader(inputStream, StandardCharsets.UTF_8)) {
            while ((read = reader.read(buffer)) != -1) {
                content.append(buffer, 0, read);
            }
        }
        return content.toString();
    }

    private boolean isWordsAdmin(User user) {
        return alertChatId != null
                && user != null
                && user.getId() != null
                && alertChatId.equals(user.getId().longValue());
    }

    private Word randomWord() {
        return words.get(ThreadLocalRandom.current().nextInt(words.size()));
    }

    private void handleChatIdCommand(long chatId, User fromUser) throws TelegramApiException {
        sendText(chatId, BotServiceUtils.buildChatDebugMessage(chatId, fromUser), buildCommandKeyboard());
    }

    private void handleReportCommand(long chatId) throws TelegramApiException {
        sendText(chatId, buildReport(chatId), buildCommandKeyboard());
    }

    private void handleStartRoundCommand(long chatId) throws TelegramApiException {
        startRound(chatId);
    }

    private void handleUnknownMessage(long chatId) throws TelegramApiException {
        sendText(chatId, "Use the buttons below or type /play to start.", buildCommandKeyboard());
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
        rememberDisplayName(chatId, BotServiceUtils.resolveDisplayName(update.getCallbackQuery().getFrom(), null));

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
            header.append("\nusername: ").append(BotServiceUtils.formatUsername(user));
        }
        messages.add(header.toString());

        String stackTrace = BotServiceUtils.stackTraceOf(throwable);
        if (stackTrace == null || stackTrace.trim().isEmpty()) {
            return messages;
        }

        for (int start = 0; start < stackTrace.length(); start += TELEGRAM_MESSAGE_LIMIT) {
            int end = Math.min(stackTrace.length(), start + TELEGRAM_MESSAGE_LIMIT);
            messages.add(stackTrace.substring(start, end));
        }
        return messages;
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
        String normalizedName = BotServiceUtils.blankToNull(displayName);
        if (normalizedName == null) {
            return;
        }

        UserState state = getOrCreateUserState(chatId);
        if (!normalizedName.equals(state.getName())) {
            state.setName(normalizedName);
            saveState();
        }
    }

    private UserState getOrCreateUserState(long chatId) {
        return userStateByChat.computeIfAbsent(chatId, ignored -> new UserState());
    }

    private String displayName(long chatId, UserState state) {
        String name = state == null ? null : BotServiceUtils.blankToNull(state.getName());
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
