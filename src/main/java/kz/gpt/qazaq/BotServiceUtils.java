package kz.gpt.qazaq;

import org.telegram.telegrambots.meta.api.objects.Chat;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;

import java.io.PrintWriter;
import java.io.StringWriter;

final class BotServiceUtils {
    private BotServiceUtils() {
    }

    static String buildChatDebugMessage(long chatId, User user) {
        String username = formatUsername(user);
        String userId = user == null || user.getId() == null ? "(none)" : String.valueOf(user.getId());

        return "chatId: " + chatId
                + "\nuserId: " + userId
                + "\nusername: " + username;
    }

    static User resolveUser(Update update) {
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

    static Long resolveChatId(Update update) {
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

    static String formatUsername(User user) {
        if (user == null || user.getUserName() == null || user.getUserName().trim().isEmpty()) {
            return "(none)";
        }
        return "@" + user.getUserName();
    }

    static String resolveDisplayName(User user, Chat chat) {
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

    static String stackTraceOf(Throwable throwable) {
        if (throwable == null) {
            return "";
        }

        StringWriter stringWriter = new StringWriter();
        PrintWriter printWriter = new PrintWriter(stringWriter);
        throwable.printStackTrace(printWriter);
        printWriter.flush();
        return stringWriter.toString();
    }

    static String blankToNull(String value) {
        return value == null || value.trim().isEmpty() ? null : value;
    }

    private static String formatUserName(User user) {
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
}
