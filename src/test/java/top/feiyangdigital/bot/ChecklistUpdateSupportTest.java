package top.feiyangdigital.bot;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChecklistUpdateSupportTest {
    @BeforeAll
    static void enableLongPollingSupportAsAtProductionStartup() {
        ChecklistUpdateSupport.enableForLongPolling();
    }

    @ParameterizedTest
    @ValueSource(strings = {"message", "edited_message"})
    void sdkGetUpdatesRetainsChecklistPresenceForNewAndEditedMessages(String field) throws Exception {
        Update update = ChecklistFixtures.pollUpdate(field, ",\"checklist\":" + ChecklistFixtures.CHECKLIST);
        Message message = messageOf(update);

        assertTrue(ChecklistUpdateSupport.hasChecklist(message));
        assertEquals(ChecklistFixtures.MESSAGE_ID, message.getMessageId());
        assertEquals(ChecklistFixtures.CHAT_ID, message.getChatId());
        assertEquals(ChecklistFixtures.AUTHOR_ID, message.getFrom().getId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "[]", "\"sample\"", "123", "true"})
    void nonObjectChecklistValuesDoNotMarkAnSdkMessage(String value) throws Exception {
        Update update = ChecklistFixtures.pollUpdate("message", ",\"checklist\":" + value);

        assertFalse(ChecklistUpdateSupport.hasChecklist(update.getMessage()));
    }

    @Test
    void unrelatedUnknownMessageFieldsDoNotMarkAChecklistOrDiscardKnownFields() throws Exception {
        Update update = ChecklistFixtures.pollUpdate(
                "message", ",\"text\":\"A message mentioning checklist\",\"sample_future_field\":{}");

        assertFalse(ChecklistUpdateSupport.hasChecklist(update.getMessage()));
        assertEquals("A message mentioning checklist", update.getMessage().getText());
    }

    @Test
    void anyChecklistObjectIsDetectedWithoutAContentOrKeywordRequirement() throws Exception {
        Update update = ChecklistFixtures.pollUpdate("message", ",\"checklist\":{}");

        assertTrue(ChecklistUpdateSupport.hasChecklist(update.getMessage()));
    }

    @Test
    void supportCanBeEnabledRepeatedlyWithoutBreakingLaterSdkReads() throws Exception {
        ChecklistFixtures.pollUpdate("message", ",\"text\":\"Sample regular message\"");
        ChecklistUpdateSupport.enableForLongPolling();
        ChecklistUpdateSupport.enableForLongPolling();

        assertTrue(ChecklistUpdateSupport.hasChecklist(ChecklistFixtures.checklistUpdate().getMessage()));
    }

    @Test
    void aChecklistInARepliedToMessageDoesNotMarkTheOuterMessage() throws Exception {
        String nestedReply = ",\"text\":\"Sample reply\",\"reply_to_message\":{"
                + "\"message_id\":44,\"date\":1796587100,"
                + "\"chat\":{\"id\":" + ChecklistFixtures.CHAT_ID + ",\"type\":\"supergroup\"},"
                + "\"checklist\":" + ChecklistFixtures.CHECKLIST + "}";
        Message message = ChecklistFixtures.pollUpdate("message", nestedReply).getMessage();

        assertFalse(ChecklistUpdateSupport.hasChecklist(message));
    }

    @ParameterizedTest
    @ValueSource(strings = {"message", "edited_message"})
    void webhookBuilderCustomizerRetainsChecklistPresenceForBothUpdateTypes(String field) throws Exception {
        ObjectMapper mapper = customizedWebhookMapper();
        Update update = mapper.readValue(
                ChecklistFixtures.updateJson(field, ",\"checklist\":" + ChecklistFixtures.CHECKLIST), Update.class);

        assertTrue(ChecklistUpdateSupport.hasChecklist(messageOf(update)));
    }

    @Test
    void webhookCustomizerDoesNotFlagNullOrUnrelatedMessages() throws Exception {
        ObjectMapper mapper = customizedWebhookMapper();
        Update nullChecklist = mapper.readValue(
                ChecklistFixtures.updateJson("message", ",\"checklist\":null"), Update.class);
        Update ordinaryMessage = mapper.readValue(
                ChecklistFixtures.updateJson("message", ",\"text\":\"Sample text\""), Update.class);

        assertFalse(ChecklistUpdateSupport.hasChecklist(nullChecklist.getMessage()));
        assertFalse(ChecklistUpdateSupport.hasChecklist(ordinaryMessage.getMessage()));
        assertEquals("Sample text", ordinaryMessage.getMessage().getText());
    }

    @Test
    void absentMessageIsNotAChecklist() {
        assertFalse(ChecklistUpdateSupport.hasChecklist(null));
        assertFalse(ChecklistUpdateSupport.hasChecklist(new Message()));
    }

    private static Message messageOf(Update update) {
        return update.hasMessage() ? update.getMessage() : update.getEditedMessage();
    }

    private static ObjectMapper customizedWebhookMapper() {
        Jackson2ObjectMapperBuilder builder = new Jackson2ObjectMapperBuilder();
        new ChecklistUpdateSupport().webhookUpdateCustomizer().customize(builder);
        return builder.build();
    }
}
