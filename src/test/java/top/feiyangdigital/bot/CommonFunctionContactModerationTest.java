package top.feiyangdigital.bot;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.telegram.telegrambots.meta.api.methods.updates.GetUpdates;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.DeleteMessage;
import org.telegram.telegrambots.meta.api.objects.Chat;
import org.telegram.telegrambots.meta.api.objects.Contact;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.bots.AbsSender;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import top.feiyangdigital.sqlService.GroupInfoService;
import top.feiyangdigital.utils.CheckUser;
import top.feiyangdigital.utils.aiMessageCheck.AiCheckMedia;
import top.feiyangdigital.utils.aiMessageCheck.AiCheckMessage;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.times;

@ExtendWith(MockitoExtension.class)
class CommonFunctionContactModerationTest {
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

    @BeforeAll
    static void enableLongPollingSupportAsAtProductionStartup() {
        ChecklistUpdateSupport.enableForLongPolling();
    }

    @Test
    void nonContactMessageContinuesThroughTheExistingPipeline() {
        Update update = contactUpdate();
        update.getMessage().setContact(null);
        update.getMessage().setText("我的电话是 123456，请看这里。");

        assertFalse(commonFunction.moderateContactMessage(sender, update));

        verifyNoInteractions(sender, checkUser);
    }

    @Test
    void regularMembersContactIsDeletedWithoutReplyingOrLookingUpContactOwner() throws Exception {
        // A contact card's embedded user is not the message author or its administrator identity.
        Update update = contactUpdate();
        update.getMessage().getContact().setUserId(111222333L);
        DeleteMessage deletion = deletion();
        when(sender.execute(deletion)).thenReturn(true);

        assertTrue(commonFunction.moderateContactMessage(sender, update));

        verify(checkUser).isGroupAdmin(sender, update);
        verify(sender).execute(deletion);
        verifyNoMoreInteractions(sender, checkUser);
    }

    @Test
    void administratorContactIsConsumedButNotDeleted() throws Exception {
        Update update = contactUpdate();
        when(checkUser.isGroupAdmin(sender, update)).thenReturn(true);

        assertTrue(commonFunction.moderateContactMessage(sender, update));

        verify(checkUser).isGroupAdmin(sender, update);
        verifyNoMoreInteractions(checkUser);
        verifyNoInteractions(sender);
    }

    @Test
    void sameGroupAnonymousAdministratorIsExemptWithoutAnAdminLookup() {
        Update update = contactUpdate();
        update.getMessage().setSenderChat(new Chat(CHAT_ID, "supergroup"));

        assertTrue(commonFunction.moderateContactMessage(sender, update));

        verifyNoInteractions(sender, checkUser);
    }

    @Test
    void externalSenderChatDoesNotReceiveAnonymousAdministratorExemption() throws Exception {
        Update update = contactUpdate();
        update.getMessage().setSenderChat(new Chat(-1009876543210L, "channel"));
        when(sender.execute(deletion())).thenReturn(true);

        assertTrue(commonFunction.moderateContactMessage(sender, update));

        verify(sender).execute(deletion());
        verifyNoMoreInteractions(sender);
        verifyNoInteractions(checkUser);
    }

    @Test
    void contactWithoutAuthorIsConsumedAndDeletedInsteadOfDereferencingNull() throws Exception {
        Update update = contactUpdate();
        update.getMessage().setFrom(null);
        when(sender.execute(deletion())).thenReturn(true);

        assertTrue(commonFunction.moderateContactMessage(sender, update));

        verify(sender).execute(deletion());
        verifyNoMoreInteractions(sender);
        verifyNoInteractions(checkUser);
    }

    @Test
    void adminLookupFailureConsumesContactWithoutDeletingIt() throws Exception {
        Update update = contactUpdate();
        when(checkUser.isGroupAdmin(sender, update)).thenThrow(new TelegramApiException("Lookup failed"));

        assertTrue(commonFunction.moderateContactMessage(sender, update));

        verify(checkUser).isGroupAdmin(sender, update);
        verifyNoMoreInteractions(checkUser);
        verifyNoInteractions(sender);
    }

    @Test
    void unconfirmedDeletionStillConsumesContactAndDoesNotSendAdditionalMessages() throws Exception {
        Update update = contactUpdate();
        when(sender.execute(deletion())).thenReturn(false);

        assertTrue(commonFunction.moderateContactMessage(sender, update));

        verify(checkUser).isGroupAdmin(sender, update);
        verify(sender).execute(deletion());
        verifyNoMoreInteractions(sender, checkUser);
    }

    @Test
    void deletionExceptionIsHandledWithoutReplyOrRetryLoop() throws Exception {
        Update update = contactUpdate();
        when(sender.execute(deletion())).thenThrow(new TelegramApiException("Delete denied"));

        assertTrue(commonFunction.moderateContactMessage(sender, update));

        verify(checkUser).isGroupAdmin(sender, update);
        verify(sender).execute(deletion());
        verifyNoMoreInteractions(sender, checkUser);
    }

    @Test
    void contactCardDecodedByCurrentSdkIsClassifiedWithoutDependingOnText() throws Exception {
        String response = "{\"ok\":true,\"result\":[{\"update_id\":1,\"message\":{" +
                "\"message_id\":" + MESSAGE_ID + ",\"date\":1795944000," +
                "\"chat\":{\"id\":" + CHAT_ID + ",\"type\":\"supergroup\"}," +
                "\"from\":{\"id\":" + AUTHOR_ID + ",\"is_bot\":false,\"first_name\":\"Member\"}," +
                "\"contact\":{\"phone_number\":\"123456789\",\"first_name\":\"Contact\"}}}]}";
        Update update = new GetUpdates().deserializeResponse(response).get(0);
        when(sender.execute(deletion())).thenReturn(true);

        assertTrue(update.getMessage().hasContact());
        assertFalse(update.getMessage().hasText());
        assertTrue(commonFunction.moderateContactMessage(sender, update));

        verify(checkUser).isGroupAdmin(sender, update);
        verify(sender).execute(deletion());
        verifyNoMoreInteractions(sender, checkUser);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void groupIngressModeratesNewAndEditedContactsBeforeExistingRulesOrAi(boolean edited) throws Exception {
        Update update = contactUpdate();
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
    void groupIngressDoesNotApplyContactRestrictionToPrivateChats() {
        Update update = contactUpdate();
        update.getMessage().setChat(new Chat(AUTHOR_ID, "private"));

        runGroupModerationTask(update);

        verifyNoInteractions(sender, checkUser, groupInfoService, aiCheckMessage, aiCheckMedia);
    }

    private void runGroupModerationTask(Update update) {
        // CommonFunction schedules moderation, membership/private-chat handling, and word-cloud work separately.
        // Run only the first task to exercise the group ingress route without background threads or external services.
        commonFunction.mainFunc(sender, update);
        ArgumentCaptor<Runnable> tasks = ArgumentCaptor.forClass(Runnable.class);
        verify(threadPoolTaskExecutor, times(3)).execute(tasks.capture());
        tasks.getAllValues().get(0).run();
    }

    private static DeleteMessage deletion() {
        return new DeleteMessage(Long.toString(CHAT_ID), MESSAGE_ID);
    }

    private static Update contactUpdate() {
        Contact contact = new Contact();
        contact.setPhoneNumber("123456789");
        contact.setFirstName("Contact");
        Message message = new Message();
        message.setMessageId(MESSAGE_ID);
        message.setFrom(new User(AUTHOR_ID, "Member", false));
        message.setChat(new Chat(CHAT_ID, "supergroup"));
        message.setContact(contact);
        Update update = new Update();
        update.setMessage(message);
        return update;
    }
}
