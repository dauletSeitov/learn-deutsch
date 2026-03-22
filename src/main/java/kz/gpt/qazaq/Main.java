package kz.gpt.qazaq;


import lombok.extern.slf4j.Slf4j;
import org.telegram.telegrambots.meta.TelegramBotsApi;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.updatesreceivers.DefaultBotSession;

@Slf4j
public class Main {
    public static void main(String[] args) throws TelegramApiException {
        YamlConfigReader configReader = new YamlConfigReader("application.yml");
        String botToken = configReader.getValue("telegram.bot.token");
        String botUsername = configReader.getValue("telegram.bot.username");


        BotService botService = new BotService(botUsername, botToken);
        TelegramBotsApi telegramBotsApi = new TelegramBotsApi(DefaultBotSession.class);
        telegramBotsApi.registerBot(botService);
        botService.registerCommands();
        log.info("service started");
    }
}
