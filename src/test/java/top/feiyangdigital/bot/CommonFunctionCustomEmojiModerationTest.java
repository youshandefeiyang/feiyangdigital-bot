package top.feiyangdigital.bot;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.DeleteMessage;
import org.telegram.telegrambots.meta.api.objects.Chat;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.MessageEntity;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.bots.AbsSender;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import top.feiyangdigital.sqlService.GroupInfoService;
import top.feiyangdigital.utils.CheckUser;
import top.feiyangdigital.utils.aiMessageCheck.AiCheckMedia;
import top.feiyangdigital.utils.aiMessageCheck.AiCheckMessage;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CommonFunctionCustomEmojiModerationTest {
    private static final long CHAT_ID = -1001234567890L;
    private static final long AUTHOR_ID = 9000000123L;
    private static final int MESSAGE_ID = 45;

    @Mock private AbsSender sender;
    @Mock private CheckUser checkUser;
    @Mock private ThreadPoolTaskExecutor threadPoolTaskExecutor;
    @Mock private GroupInfoService groupInfoService;
    @Mock private AiCheckMessage aiCheckMessage;
    @Mock private AiCheckMedia aiCheckMedia;
    @InjectMocks private CommonFunction commonFunction;

    @Test
    void doesNotConsumeOrdinaryEmojiOrCheckTheirAuthorsAdminStatus() {
        Update update = spamUpdate();
        update.getMessage().setEntities(null);

        assertFalse(commonFunction.moderateCustomEmojiMessage(sender, update));

        verifyNoInteractions(sender, checkUser);
    }

    @Test
    void consumesAndDeletesMatchedMemberMessageWithoutAReply() throws Exception {
        Update update = spamUpdate();
        when(sender.execute(deletion())).thenReturn(true);

        assertTrue(commonFunction.moderateCustomEmojiMessage(sender, update));

        verify(checkUser).isGroupAdmin(sender, update);
        verify(sender).execute(deletion());
        verifyNoMoreInteractions(sender, checkUser);
    }

    @Test
    void consumesButDoesNotDeleteAdministratorMessage() throws Exception {
        Update update = spamUpdate();
        when(checkUser.isGroupAdmin(sender, update)).thenReturn(true);

        assertTrue(commonFunction.moderateCustomEmojiMessage(sender, update));

        verify(checkUser).isGroupAdmin(sender, update);
        verifyNoMoreInteractions(checkUser);
        verifyNoInteractions(sender);
    }

    @Test
    void exemptsSameGroupAnonymousAdministratorWithoutAdminLookup() {
        Update update = spamUpdate();
        update.getMessage().setSenderChat(new Chat(CHAT_ID, "supergroup"));

        assertTrue(commonFunction.moderateCustomEmojiMessage(sender, update));

        verifyNoInteractions(sender, checkUser);
    }

    @Test
    void externalChannelSenderDoesNotGetAnonymousAdministratorExemption() throws Exception {
        Update update = spamUpdate();
        update.getMessage().setSenderChat(new Chat(-1009876543210L, "channel"));
        when(sender.execute(deletion())).thenReturn(true);

        assertTrue(commonFunction.moderateCustomEmojiMessage(sender, update));

        verify(sender).execute(deletion());
        verifyNoMoreInteractions(sender);
        verifyNoInteractions(checkUser);
    }

    @Test
    void consumesWithoutDeletingWhenAdministratorLookupFails() throws Exception {
        Update update = spamUpdate();
        when(checkUser.isGroupAdmin(sender, update)).thenThrow(new TelegramApiException("Lookup failed"));

        assertTrue(commonFunction.moderateCustomEmojiMessage(sender, update));

        verify(checkUser).isGroupAdmin(sender, update);
        verifyNoMoreInteractions(checkUser);
        verifyNoInteractions(sender);
    }

    @Test
    void handlesUnconfirmedDeletionWithoutReplyOrAdditionalAction() throws Exception {
        Update update = spamUpdate();
        when(sender.execute(deletion())).thenReturn(false);

        assertTrue(commonFunction.moderateCustomEmojiMessage(sender, update));

        verify(checkUser).isGroupAdmin(sender, update);
        verify(sender).execute(deletion());
        verifyNoMoreInteractions(sender, checkUser);
    }

    @Test
    void handlesTelegramDeletionFailureWithoutRetryOrReplyLoop() throws Exception {
        Update update = spamUpdate();
        when(sender.execute(deletion())).thenThrow(new TelegramApiException("Delete denied"));

        assertTrue(commonFunction.moderateCustomEmojiMessage(sender, update));

        verify(checkUser).isGroupAdmin(sender, update);
        verify(sender).execute(deletion());
        verifyNoMoreInteractions(sender, checkUser);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void groupIngressModeratesNewAndEditedMatchingMessagesBeforeOtherRulesOrAi(boolean edited) throws Exception {
        Update update = spamUpdate();
        if (edited) {
            update.setEditedMessage(update.getMessage());
            update.setMessage(null);
        }
        when(sender.execute(deletion())).thenReturn(true);

        runGroupModerationTask(update);

        verify(checkUser).isGroupAdmin(sender, update);
        verify(sender).execute(deletion());
        verifyNoMoreInteractions(sender, checkUser);
        verifyNoInteractions(groupInfoService, aiCheckMessage, aiCheckMedia);
    }

    @Test
    void groupIngressModeratesMediaCaptionBeforeAiMediaHandling() throws Exception {
        Update update = spamUpdate();
        Message message = update.getMessage();
        message.setCaption(message.getText());
        message.setCaptionEntities(message.getEntities());
        message.setText(null);
        message.setEntities(null);
        when(sender.execute(deletion())).thenReturn(true);

        runGroupModerationTask(update);

        verify(checkUser).isGroupAdmin(sender, update);
        verify(sender).execute(deletion());
        verifyNoMoreInteractions(sender, checkUser);
        verifyNoInteractions(groupInfoService, aiCheckMessage, aiCheckMedia);
    }

    @Test
    void groupIngressDoesNotApplyTheRestrictionToPrivateChats() {
        Update update = spamUpdate();
        update.getMessage().setChat(new Chat(AUTHOR_ID, "private"));

        runGroupModerationTask(update);

        verifyNoInteractions(sender, checkUser, groupInfoService, aiCheckMessage, aiCheckMedia);
    }

    private void runGroupModerationTask(Update update) {
        // Execute just the group moderation task, leaving unrelated async tasks unstarted.
        commonFunction.mainFunc(sender, update);
        ArgumentCaptor<Runnable> tasks = ArgumentCaptor.forClass(Runnable.class);
        verify(threadPoolTaskExecutor, times(3)).execute(tasks.capture());
        tasks.getAllValues().get(0).run();
    }

    private static DeleteMessage deletion() {
        return new DeleteMessage(Long.toString(CHAT_ID), MESSAGE_ID);
    }

    private static Update spamUpdate() {
        Message message = new Message();
        message.setMessageId(MESSAGE_ID);
        message.setFrom(new User(AUTHOR_ID, "Sample member", false));
        message.setChat(new Chat(CHAT_ID, "supergroup"));
        message.setText("🔥".repeat(10));
        List<MessageEntity> entities = new ArrayList<>();
        for (int index = 0; index < 10; index++) {
            MessageEntity entity = new MessageEntity();
            entity.setType("custom_emoji");
            entity.setOffset(index * 2);
            entity.setLength(2);
            entity.setCustomEmojiId("sample-custom-emoji-" + index % 8);
            entities.add(entity);
        }
        message.setEntities(entities);
        Update update = new Update();
        update.setMessage(message);
        return update;
    }
}
