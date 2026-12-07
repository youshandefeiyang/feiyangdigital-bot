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
import org.telegram.telegrambots.meta.api.methods.updatingmessages.DeleteMessage;
import org.telegram.telegrambots.meta.api.objects.Chat;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.bots.AbsSender;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import top.feiyangdigital.sqlService.GroupInfoService;
import top.feiyangdigital.utils.CheckUser;
import top.feiyangdigital.utils.aiMessageCheck.AiCheckMedia;
import top.feiyangdigital.utils.aiMessageCheck.AiCheckMessage;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CommonFunctionChecklistModerationTest {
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
    void unrelatedMessageContinuesWithoutAdminLookup() throws Exception {
        Update update = ChecklistFixtures.pollUpdate("message", ",\"text\":\"Sample ordinary message\"");

        assertFalse(commonFunction.moderateChecklistMessage(sender, update));

        verifyNoInteractions(sender, checkUser);
    }

    @Test
    void nullChecklistDoesNotTriggerDeletion() throws Exception {
        Update update = ChecklistFixtures.pollUpdate("message", ",\"checklist\":null");

        assertFalse(commonFunction.moderateChecklistMessage(sender, update));

        verifyNoInteractions(sender, checkUser);
    }

    @Test
    void consumesAndDeletesAMembersChecklistWithoutReplyingOrCallingAi() throws Exception {
        Update update = ChecklistFixtures.checklistUpdate();
        when(sender.execute(deletion())).thenReturn(true);

        assertTrue(commonFunction.moderateChecklistMessage(sender, update));

        verify(checkUser).isGroupAdmin(sender, update);
        verify(sender).execute(deletion());
        verifyNoMoreInteractions(sender, checkUser);
        verifyNoInteractions(aiCheckMessage, aiCheckMedia, groupInfoService);
    }

    @Test
    void administratorChecklistIsConsumedButNotDeleted() throws Exception {
        Update update = ChecklistFixtures.checklistUpdate();
        when(checkUser.isGroupAdmin(sender, update)).thenReturn(true);

        assertTrue(commonFunction.moderateChecklistMessage(sender, update));

        verify(checkUser).isGroupAdmin(sender, update);
        verifyNoMoreInteractions(checkUser);
        verifyNoInteractions(sender);
    }

    @Test
    void sameGroupAnonymousAdministratorChecklistIsExemptWithoutAdminLookup() throws Exception {
        Update update = ChecklistFixtures.checklistUpdate();
        update.getMessage().setSenderChat(new Chat(ChecklistFixtures.CHAT_ID, "supergroup"));

        assertTrue(commonFunction.moderateChecklistMessage(sender, update));

        verifyNoInteractions(sender, checkUser);
    }

    @Test
    void externalSenderChatDoesNotReceiveAnonymousAdministratorExemption() throws Exception {
        Update update = ChecklistFixtures.checklistUpdate();
        update.getMessage().setSenderChat(new Chat(-1009876543210L, "channel"));
        when(sender.execute(deletion())).thenReturn(true);

        assertTrue(commonFunction.moderateChecklistMessage(sender, update));

        verify(sender).execute(deletion());
        verifyNoMoreInteractions(sender);
        verifyNoInteractions(checkUser);
    }

    @Test
    void adminLookupFailureConsumesTheChecklistWithoutDeletingIt() throws Exception {
        Update update = ChecklistFixtures.checklistUpdate();
        when(checkUser.isGroupAdmin(sender, update)).thenThrow(new TelegramApiException("Lookup failed"));

        assertTrue(commonFunction.moderateChecklistMessage(sender, update));

        verify(checkUser).isGroupAdmin(sender, update);
        verifyNoMoreInteractions(checkUser);
        verifyNoInteractions(sender);
    }

    @Test
    void unconfirmedDeletionDoesNotCauseExtraActions() throws Exception {
        Update update = ChecklistFixtures.checklistUpdate();
        when(sender.execute(deletion())).thenReturn(false);

        assertTrue(commonFunction.moderateChecklistMessage(sender, update));

        verify(checkUser).isGroupAdmin(sender, update);
        verify(sender).execute(deletion());
        verifyNoMoreInteractions(sender, checkUser);
    }

    @Test
    void handlesTelegramDeletionFailureWithoutARetryOrReplyLoop() throws Exception {
        Update update = ChecklistFixtures.checklistUpdate();
        when(sender.execute(deletion())).thenThrow(new TelegramApiException("Delete denied"));

        assertTrue(commonFunction.moderateChecklistMessage(sender, update));

        verify(checkUser).isGroupAdmin(sender, update);
        verify(sender).execute(deletion());
        verifyNoMoreInteractions(sender, checkUser);
    }

    @ParameterizedTest
    @ValueSource(strings = {"message", "edited_message"})
    void groupIngressModeratesNewAndEditedChecklistsBeforeOtherRulesOrAi(String field) throws Exception {
        Update update = ChecklistFixtures.pollUpdate(field, ",\"checklist\":" + ChecklistFixtures.CHECKLIST);
        when(sender.execute(deletion())).thenReturn(true);

        runGroupModerationTask(update);

        verify(checkUser).isGroupAdmin(sender, update);
        verify(sender).execute(deletion());
        verifyNoMoreInteractions(sender, checkUser);
        verifyNoInteractions(groupInfoService, aiCheckMessage, aiCheckMedia);
    }

    @Test
    void groupIngressLeavesPrivateChatChecklistsUntouched() throws Exception {
        Update update = ChecklistFixtures.checklistUpdate();
        update.getMessage().setChat(new Chat(ChecklistFixtures.AUTHOR_ID, "private"));

        runGroupModerationTask(update);

        verifyNoInteractions(sender, checkUser, groupInfoService, aiCheckMessage, aiCheckMedia);
    }

    private void runGroupModerationTask(Update update) {
        commonFunction.mainFunc(sender, update);
        ArgumentCaptor<Runnable> tasks = ArgumentCaptor.forClass(Runnable.class);
        verify(threadPoolTaskExecutor, times(3)).execute(tasks.capture());
        tasks.getAllValues().get(0).run();
    }

    private static DeleteMessage deletion() {
        return new DeleteMessage(Long.toString(ChecklistFixtures.CHAT_ID), ChecklistFixtures.MESSAGE_ID);
    }
}
