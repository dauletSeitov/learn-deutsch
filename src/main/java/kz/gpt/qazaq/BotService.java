package kz.gpt.qazaq;


import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.theokanning.openai.completion.chat.ChatCompletionRequest;
import com.theokanning.openai.completion.chat.ChatCompletionResult;
import com.theokanning.openai.completion.chat.ChatMessage;
import com.theokanning.openai.completion.chat.ChatMessageRole;
import com.theokanning.openai.service.OpenAiService;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.io.IOUtils;
import org.telegram.telegrambots.bots.TelegramLongPollingBot;
import org.telegram.telegrambots.meta.api.methods.GetFile;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.DeleteMessage;
import org.telegram.telegrambots.meta.api.objects.*;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;

import java.lang.reflect.Type;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
public class BotService extends TelegramLongPollingBot {

    private final String botUsername;
    private final String botToken;
    private final OpenAiService serviceWithoutTimeout;
    private final Gson gson;
    private static final String PATH = "data/users.json";

    private Map<Long, List<ChatMessage>> history = new ConcurrentHashMap<>();
    private Map<Long, String> userDocumentMap = new ConcurrentHashMap<>();
    private Map<String, Long> authorizedUsers = new HashMap<>();
    private final Long adminChatId;

    public BotService(String botUsername, String botToken, OpenAiService serviceWithoutTimeout, Gson gson, Long adminChatId, String adminLogin, Map<String, Long> users) {
        this.botUsername = botUsername;
        this.botToken = botToken;
        this.serviceWithoutTimeout = serviceWithoutTimeout;
        this.gson = gson;
        this.adminChatId = adminChatId;

        load();
        authorizedUsers.put(adminLogin, adminChatId);
        authorizedUsers.putAll(users);
    }

    @Override
    public String getBotUsername() {
        return botUsername;
    }

    @Override
    public String getBotToken() {
        return botToken;
    }


    @SneakyThrows
    @Override
    public void onUpdateReceived(Update update) {
        try {
            if (update.hasMessage()) {
                if (update.getMessage().hasDocument()) {
                    onDocumentReceived(update.getMessage());
                } else {
                    onMessageReceived(update.getMessage());
                }
            } else if (update.hasEditedMessage()) {
                onMessageEdited(update);
            } else if (update.hasCallbackQuery()) {
                onCallback(update.getCallbackQuery());
            }
        } catch (Exception ex) {
            SendMessage sendMessage = new SendMessage();
            sendMessage.setChatId(update.getMessage().getFrom().getId());
            sendMessage.setText("ERROR: " + ex.getMessage());
            execute(sendMessage);
            log.error(ex.getMessage(), ex);
        }
    }

    private void onDocumentReceived(Message message) {
        log.info("document query from {} text: {}", message.getFrom().getUserName(), message.getCaption());
        String caption = message.getCaption();
        if (caption != null && caption.equals("/add")) {
            Document doc = message.getDocument();
            if (doc.getMimeType().equals("text/plain")) {
                String download = download(doc.getFileId());
                userDocumentMap.put(message.getFrom().getId(), download);
            } else {
                throw new RuntimeException("Incorrect image format. Only PNG is supported.");
            }
        }
    }


    @SneakyThrows
    public String download(String fileId) {
        GetFile getFileRequest = new GetFile();
        getFileRequest.setFileId(fileId);
        File telegramFile = execute(getFileRequest);

        String downloadLink = "https://api.telegram.org/file/bot" + getBotToken() + "/" + telegramFile.getFilePath();

        URL url = new URL(downloadLink);
        String content = IOUtils.toString(url, Charset.defaultCharset());
        return content;
    }

    private void onCallback(CallbackQuery callbackQuery) throws TelegramApiException {
        String[] split = callbackQuery.getData().split("=");
        Long userId = Long.parseLong(split[1]);
        authorizedUsers.put(split[0], userId);
        save();
        SendMessage sendMessage = new SendMessage();
        sendMessage.setChatId(callbackQuery.getFrom().getId());
        sendMessage.setText("User successfully registered");
        execute(sendMessage);

        SendMessage sendMessage2 = new SendMessage();
        sendMessage2.setChatId(userId);
        sendMessage2.setText("You successfully registered");
        execute(sendMessage2);
    }

    private void validate(Message message) throws TelegramApiException {
        String userName = message.getFrom().getUserName();
        if (!authorizedUsers.containsKey(userName)) {
            SendMessage sendMessage = new SendMessage();
            sendMessage.setChatId(message.getChatId());
            sendMessage.setText("User not authorized!");
            execute(sendMessage);
            throw new RuntimeException("User not authorized!");
        }
    }

    private void onMessageReceived(Message message) throws TelegramApiException {
        String text = message.getText();
        log.info("got message: {}", text);

        if (text.equalsIgnoreCase("/start")) {
            SendMessage sendMessage = new SendMessage();
            sendMessage.setChatId(message.getChatId());
            sendMessage.setText("""
                    Type "/c" to clean.
                    Type "/doc query" to search in document.
                    Upload text file with caption "/add query" to add document.
                    """);
            execute(sendMessage);
            return;
        }

        if (text.equalsIgnoreCase("/r")) {

            InlineKeyboardMarkup markupInline = new InlineKeyboardMarkup();
            List<InlineKeyboardButton> rowInline = new ArrayList<>();

            InlineKeyboardButton acceptButton = new InlineKeyboardButton();
            acceptButton.setText("accept");
            acceptButton.setCallbackData(message.getFrom().getUserName() + "=" + message.getChatId());
            rowInline.add(acceptButton);

            markupInline.setKeyboard(List.of(rowInline));

            SendMessage sendMessage = new SendMessage();
            sendMessage.setChatId(adminChatId);
            sendMessage.setText(String.format("user @%s asks for registration", message.getFrom().getUserName()));
            sendMessage.setReplyMarkup(markupInline);

            execute(sendMessage);
            return;
        }

        if (text.equalsIgnoreCase("/c")) {
            history.remove(message.getFrom().getId());
            userDocumentMap.remove(message.getFrom().getId());
            SendMessage sendMessage = new SendMessage();
            sendMessage.setChatId(message.getChatId());
            sendMessage.setText("----MY MIND IS CLEAN NOW----");
            execute(sendMessage);
            return;
        }

        validate(message);

        if (text.startsWith("/doc")) {
            String response = searchFromDoc(message);
            SendMessage sendMessage = new SendMessage();
            sendMessage.setChatId(message.getChatId());
            sendMessage.setText(response);
            execute(sendMessage);
            return;
        }

        process(message);
    }

    private String searchFromDoc(Message message) {

        String context = userDocumentMap.get(message.getFrom().getId());
        if (context == null || context.isBlank()) {
            throw new RuntimeException("The document is empty upload a document!");
        }

        ChatCompletionRequest chatCompletionRequest = ChatCompletionRequest
                .builder()
                .model("gpt-4")
                .messages(List.of(
                        new ChatMessage("system", "Answer to question of user using context: " + context),
                        new ChatMessage("user", message.getText().replace("/doc ", ""))))
                .build();

        ChatCompletionResult chatCompletion = serviceWithoutTimeout.createChatCompletion(chatCompletionRequest);
        return chatCompletion.getChoices().get(0).getMessage().getContent() + " " + "gpt-4, doc";
    }

    private void process(Message message) throws TelegramApiException {
        Long userId = message.getFrom().getId();
        Integer messageId = message.getMessageId();
        Long chatId = message.getChatId();

        long start = System.currentTimeMillis();
        ChatMessage process = openApiCall(userId, messageId, message.getText());
        long end = System.currentTimeMillis();

        process.setContent(process.getContent() + " " + (end - start) / 1000 + "s.");
        SendMessage sendMessage = new SendMessage();
        sendMessage.setChatId(chatId);
        sendMessage.setText(process.getContent());
        Message execute = execute(sendMessage);

        addToHistory(userId, execute.getMessageId(), process);
    }

    private ChatMessage openApiCall(Long userId, Integer messageId, String query) {
        List<ChatMessage> messages = history.getOrDefault(userId, new ArrayList<>());

        CustomChatMessage userMessage = new CustomChatMessage(ChatMessageRole.USER.value(), query, messageId);
        messages.add(userMessage);
        ChatCompletionRequest chatCompletionRequest = ChatCompletionRequest
                .builder()
                .model("gpt-4")
                .messages(messages)
                .build();

        ChatCompletionResult chatCompletion = serviceWithoutTimeout.createChatCompletion(chatCompletionRequest);
        ChatMessage message = chatCompletion.getChoices().get(0).getMessage();
        message.setContent(message.getContent() + " " + "gpt-4");
        return message;
    }

    private void addToHistory(Long userId, Integer messageId, ChatMessage process) {
        List<ChatMessage> chatMessages = history.getOrDefault(userId, new ArrayList<>());
        CustomChatMessage message = new CustomChatMessage(process.getRole(), process.getContent(), messageId);
        chatMessages.add(message);
        history.put(userId, chatMessages);
    }


    private void onMessageEdited(Update update) throws TelegramApiException {

        Message editedMessage = update.getEditedMessage();
        Long userId = editedMessage.getFrom().getId();
        Integer messageId = editedMessage.getMessageId();
        Long chatId = editedMessage.getChatId();

        List<ChatMessage> toDelete = clearHistory(userId, messageId);
        deleteMessages(chatId, toDelete);
        process(editedMessage);
    }

    private void deleteMessages(Long chatId, List<ChatMessage> toDelete) throws TelegramApiException {
        for (ChatMessage chatMessage : toDelete) {
            DeleteMessage deleteMessage = new DeleteMessage();
            deleteMessage.setMessageId(((CustomChatMessage) chatMessage).getId());
            deleteMessage.setChatId(chatId);
            execute(deleteMessage);
        }
    }

    private List<ChatMessage> clearHistory(Long userId, Integer messageId) {

        List<ChatMessage> before = new ArrayList<>();
        List<ChatMessage> toDelete = new ArrayList<>();

        List<ChatMessage> messages = history.getOrDefault(userId, new ArrayList<>());

        boolean found = false;
        for (ChatMessage message : messages) {

            if (found) {
                toDelete.add(message);
            } else {
                before.add(message);
            }

            if (message instanceof CustomChatMessage cm && cm.getId().equals(messageId)) {
                found = true;
            }
        }

        history.put(userId, before);
        return toDelete;
    }


    @SneakyThrows
    private void save() {
        String json = gson.toJson(authorizedUsers);
        Files.writeString(Path.of(PATH), json);
    }

    @SneakyThrows
    private void load() {
        if (Files.exists(Path.of(PATH))) {
            String json = Files.readString(Path.of(PATH));
            Type mapType = new TypeToken<Map<String, Long>>() {
            }.getType();
            authorizedUsers = gson.fromJson(json, mapType);
        }
    }
}
