package top.feiyangdigital.bot;

import org.telegram.telegrambots.meta.api.methods.updates.GetUpdates;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException;

final class ChecklistFixtures {
    static final long CHAT_ID = -1001234567890L;
    static final long AUTHOR_ID = 9000000123L;
    static final int MESSAGE_ID = 45;
    static final String CHECKLIST = "{\"title\":\"Sample list\",\"tasks\":[{\"id\":1,\"text\":\"Sample task\"}]}";

    private ChecklistFixtures() {
    }

    static String updateJson(String updateField, String fields) {
        return "{\"update_id\":1,\"" + updateField + "\":{"
                + "\"message_id\":" + MESSAGE_ID + ",\"date\":1796587200,"
                + "\"chat\":{\"id\":" + CHAT_ID + ",\"type\":\"supergroup\"},"
                + "\"from\":{\"id\":" + AUTHOR_ID + ",\"is_bot\":false,\"first_name\":\"Sample member\"}"
                + fields + "}}";
    }

    static Update pollUpdate(String updateField, String fields) throws TelegramApiRequestException {
        return new GetUpdates().deserializeResponse(
                "{\"ok\":true,\"result\":[" + updateJson(updateField, fields) + "]}").get(0);
    }

    static Update checklistUpdate() throws TelegramApiRequestException {
        return pollUpdate("message", ",\"checklist\":" + CHECKLIST);
    }
}
