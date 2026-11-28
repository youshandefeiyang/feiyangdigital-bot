package top.feiyangdigital.bot;

import cn.hutool.core.util.StrUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.messageorigin.MessageOriginUser;
import lombok.extern.slf4j.Slf4j;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.DeleteMessage;
import org.telegram.telegrambots.meta.api.objects.ExternalReplyInfo;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.messageorigin.MessageOrigin;
import org.telegram.telegrambots.meta.api.objects.messageorigin.MessageOriginChannel;
import org.telegram.telegrambots.meta.api.objects.messageorigin.MessageOriginChat;
import org.telegram.telegrambots.meta.bots.AbsSender;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import top.feiyangdigital.callBack.deleteRuleCallBack.DeleteSingleRuleByKeyWord;
import top.feiyangdigital.callBack.replyRuleCallBack.AddAutoReplyRule;
import top.feiyangdigital.entity.BaseInfo;
import top.feiyangdigital.entity.GroupInfoWithBLOBs;
import top.feiyangdigital.entity.KeywordsFormat;
import top.feiyangdigital.handleService.*;
import top.feiyangdigital.scheduledTasks.HandleOption;
import top.feiyangdigital.sqlService.GroupInfoService;
import top.feiyangdigital.utils.CheckUser;
import top.feiyangdigital.utils.SendContent;
import top.feiyangdigital.utils.aiMessageCheck.AiCheckMedia;
import top.feiyangdigital.utils.aiMessageCheck.AiCheckMessage;
import top.feiyangdigital.utils.groupCaptch.*;
import top.feiyangdigital.utils.ruleCacheMap.AddRuleCacheMap;
import top.feiyangdigital.utils.ruleCacheMap.DeleteRuleCacheMap;
import top.feiyangdigital.wordCloud.MessageService;
import top.feiyangdigital.wordCloud.WordCloudGenerator;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
public class CommonFunction {
    private final Map<Long, Boolean> groupFlags = new ConcurrentHashMap<>();

    @Autowired
    private CheckUser checkUser;

    @Autowired
    private ClearOtherInfo clearOtherInfo;

    @Autowired
    private AiCheckMessage aiCheckMessage;

    @Autowired
    private AiCheckMedia aiCheckMedia;

    @Autowired
    private NewMemberIntoGroup newMemberIntoGroup;

    @Autowired
    private BotHelper botHelper;

    @Autowired
    private GroupInfoService groupInfoService;

    @Autowired
    private SendContent sendContent;

    @Autowired
    private AddRuleCacheMap addRuleCacheMap;

    @Autowired
    private DeleteRuleCacheMap deleteRuleCacheMap;

    @Autowired
    private AddAutoReplyRule addAutoReplyRule;

    @Autowired
    private MessageService messageService;

    @Autowired
    private WordCloudGenerator wordCloudGenerator;

    @Autowired
    private DeleteSingleRuleByKeyWord deleteSingleRuleByKeyWord;

    @Autowired
    private CaptchaGenerator captchaGenerator;

    @Autowired
    private CaptchaManager captchaManager;

    @Autowired
    private BotFirstIntoGroup botFirstIntoGroup;

    @Autowired
    private BanOrUnBan banOrUnBan;

    @Autowired
    private RestrictOrUnrestrictUser restrictOrUnrestrictUser;

    @Autowired
    private SetBot setBot;

    @Autowired
    private HandleOption handleOption;

    @Autowired
    private NightMode nightMode;

    @Autowired
    private ReportToOwner reportToOwner;

    @Autowired
    private AntiFloodService antiFloodService;

    @Autowired
    private SpamChannelBotService spamChannelBotService;

    @Autowired
    private FollowChannelVerification followChannelVerification;

    @Autowired
    private ThreadPoolTaskExecutor threadPoolTaskExecutor;

    private boolean checkTextMessage(AbsSender sender, Update update) throws TelegramApiException {
        if (setBot.adminSetBot(sender, update, update.getMessage().getChatId().toString())) {
            return true;
        } else if (banOrUnBan.banOption(sender, update)) {
            return true;
        } else if (banOrUnBan.dbanOption(sender, update)) {
            return true;
        } else if (banOrUnBan.unBanOption(sender, update)) {
            return true;
        } else if (restrictOrUnrestrictUser.muteOption(sender, update)) {
            return true;
        } else return restrictOrUnrestrictUser.unMuteOption(sender, update);
    }

    /**
     * 私有拦截函数：若消息引用了“外部群/频道”的内容，且其 chatId ≠ 当前群的 chatId，则静默删除并返回 true。
     * 兼容：
     * 1) ExternalReplyInfo.getChat() 直接给出被引消息所在 chat；
     * 2) ExternalReplyInfo.getOrigin() 为 MessageOriginChannel/MessageOriginChat 时的兜底提取。
     */
    private boolean deleteIfExternalQuote(AbsSender sender, Update update) throws TelegramApiException {
        if (update == null) return false;
        Message msg = update.getMessage();
        if (msg == null) return false;

        ExternalReplyInfo ext = msg.getExternalReplyInfo();
        if (ext == null) return false;

        Long currentChatId = msg.getChatId();
        Long externalChatId = null;

        // 1) 首选：ExternalReplyInfo.chat
        if (ext.getChat() != null) {
            externalChatId = ext.getChat().getId();
        }

        // 2) 兜底：从 origin 中提取
        if (externalChatId == null && ext.getOrigin() != null) {
            MessageOrigin origin = ext.getOrigin();
            if (origin instanceof MessageOriginChannel) {
                // Channel 场景使用 getChat()
                if (((MessageOriginChannel) origin).getChat() != null) {
                    externalChatId = ((MessageOriginChannel) origin).getChat().getId();
                }
            } else if (origin instanceof MessageOriginChat) {
                // Chat 场景使用 getSenderChat()（没有 getChat()）
                if (((MessageOriginChat) origin).getSenderChat() != null) {
                    externalChatId = ((MessageOriginChat) origin).getSenderChat().getId();
                }
            }
            // 其他类型（User/HiddenUser/Bot）通常无法拿到 chatId，忽略
        }

        if (externalChatId != null && !externalChatId.equals(currentChatId)) {
            // 静默删除，不进行任何提示
            sender.execute(new DeleteMessage(currentChatId.toString(), msg.getMessageId()));
            return true;
        }
        return false;
    }

    // 临时诊断：只跟踪出现漏删的群，避免其他群刷屏。
    private static final long MODERATION_TRACE_CHAT_ID = -1001630231030L;

    private boolean tracesModeration(Message message) {
        return message != null && message.getChatId() != null
                && message.getChatId() == MODERATION_TRACE_CHAT_ID;
    }

    private void traceModerationResult(Update update, String result) {
        Message message = update.getMessage();
        if (tracesModeration(message)) {
            log.warn("bot_moderation_trace stage=result updateId={} chatId={} messageId={} result={}",
                    update.getUpdateId(), message.getChatId(), message.getMessageId(), result);
        }
    }

    private void traceModerationIngress(Update update) {
        Message message = update.hasMessage() ? update.getMessage() : update.getEditedMessage();
        if (!tracesModeration(message)) {
            return;
        }
        User author = message.getFrom();
        log.warn("bot_moderation_trace stage=received updateId={} chatId={} messageId={} edited={} fromId={} fromBot={} senderChatId={} viaBotId={} forwardOriginType={} legacyForwardBot={} hasText={} hasPhoto={} hasButtons={} hasContact={}",
                update.getUpdateId(), message.getChatId(), message.getMessageId(), !update.hasMessage(),
                author == null ? null : author.getId(), author == null ? null : author.getIsBot(),
                message.getSenderChat() == null ? null : message.getSenderChat().getId(),
                message.getViaBot() == null ? null : message.getViaBot().getId(),
                message.getForwardOrigin() == null ? null : message.getForwardOrigin().getClass().getSimpleName(),
                isBot(message.getForwardFrom()), message.hasText(), message.hasPhoto(), message.getReplyMarkup() != null,
                message.hasContact());
    }

    private boolean moderateBotMessage(AbsSender sender, Update update) {
        Message message = update.getMessage();
        // Bot 来源与正文、图片、按钮等内容类型无关。
        User author = message.getFrom();
        boolean directBot = message.getSenderChat() == null && isBot(author);
        boolean forwardedBot = isBot(message.getForwardFrom())
                || (message.getForwardOrigin() instanceof MessageOriginUser
                    && isBot(((MessageOriginUser) message.getForwardOrigin()).getSenderUser()));
        if (!directBot && !forwardedBot && !isBot(message.getViaBot())) {
            traceModerationResult(update, "source_not_bot");
            return false;
        }
        deleteUnlessGroupAdmin(sender, update, "", "Bot消息");
        return true;
    }

    boolean moderateContactMessage(AbsSender sender, Update update) {
        if (!update.getMessage().hasContact()) {
            return false;
        }
        // 群内普通成员发送或转发的联系人卡片直接删除，不读取卡片内容。
        deleteUnlessGroupAdmin(sender, update, "contact_", "联系人卡片");
        return true;
    }

    private void deleteUnlessGroupAdmin(AbsSender sender, Update update, String resultPrefix, String messageType) {
        Message message = update.getMessage();
        String chatId = message.getChatId().toString();
        // 本群匿名管理员以本群身份发言；频道马甲不享受此豁免。
        if (message.getSenderChat() != null && message.getChatId().equals(message.getSenderChat().getId())) {
            traceModerationResult(update, resultPrefix + "anonymous_admin");
            return;
        }
        try {
            if (message.getSenderChat() == null && message.getFrom() != null && checkUser.isGroupAdmin(sender, update)) {
                traceModerationResult(update, resultPrefix + "admin");
                return;
            }
        } catch (TelegramApiException e) {
            traceModerationResult(update, resultPrefix + "admin_check_failed");
            log.warn("{}管理员身份查询失败：chatId={} messageId={}", messageType, chatId, message.getMessageId(), e);
            return;
        }
        try {
            if (!Boolean.TRUE.equals(sender.execute(new DeleteMessage(chatId, message.getMessageId())))) {
                traceModerationResult(update, resultPrefix + "delete_unconfirmed");
                log.warn("{}删除未确认：chatId={} messageId={}", messageType, chatId, message.getMessageId());
            } else {
                traceModerationResult(update, resultPrefix + "deleted");
            }
        } catch (TelegramApiException e) {
            traceModerationResult(update, resultPrefix + "delete_failed");
            log.warn("{}删除失败：chatId={} messageId={}", messageType, chatId, message.getMessageId(), e);
        }
    }

    private static boolean isBot(User user) {
        return user != null && Boolean.TRUE.equals(user.getIsBot());
    }

    public void mainFunc(AbsSender sender, Update update) {
        traceModerationIngress(update);

        threadPoolTaskExecutor.execute(() -> {
            try {
                if ((update.hasMessage() && (update.getMessage().getChat().isGroupChat() || update.getMessage().getChat().isSuperGroupChat()))
                        || (update.hasEditedMessage() && (update.getEditedMessage().getChat().isGroupChat() || update.getEditedMessage().getChat().isSuperGroupChat()))
                ) {
                    if (!update.hasMessage() && update.hasEditedMessage()) {
                        update.setMessage(update.getEditedMessage());
                    }

                    if (moderateContactMessage(sender, update) || moderateBotMessage(sender, update)) {
                        return;
                    }

                    // ★ 先行拦截：检测跨群/频道引用，发现则直接删除并返回
                    if (deleteIfExternalQuote(sender, update)) {
                        return;
                    }

                    GroupInfoWithBLOBs groupInfoWithBLOBs = groupInfoService.selAllByGroupId(update.getMessage().getChatId().toString());
                    if (groupInfoWithBLOBs != null) {
                        Long chatId = update.getMessage().getChatId();
                        String groupName = update.getMessage().getChat().getTitle();
                        groupFlags.putIfAbsent(chatId, true);
                        Boolean flag = groupFlags.get(chatId);
                        if (flag != null && flag) {
                            String keyWords = groupInfoWithBLOBs.getKeywords();
                            if (StringUtils.hasText(keyWords)) {
                                handleOption.ruleHandle(sender, chatId.toString(), groupName, keyWords);
                            }
                            groupFlags.put(chatId, false);
                        }
                        if ("open".equals(groupInfoWithBLOBs.getCansendmediaflag())) {
                            if (nightMode.deleteMedia(sender, update)) {
                                return;
                            }
                        }
                    }
                    if (spamChannelBotService.checkChannelOption(sender, update)) {
                        if (update.getMessage().hasText()) {
                            checkTextMessage(sender, update);
                        }
                        return;
                    }
                    antiFloodService.checkFlood(sender, update);
                    if (update.getMessage().hasText()) {
                        String lastName = update.getMessage().getFrom().getLastName();
                        if (lastName == null) {
                            lastName = "";
                        }
                        if (newMemberIntoGroup.intoGroupNameCheck(sender, update.getMessage().getFrom().getId(), update.getMessage().getChatId(), groupInfoWithBLOBs, update.getMessage().getFrom().getFirstName(), lastName)) {
                            sender.execute(new DeleteMessage(update.getMessage().getChatId().toString(), update.getMessage().getMessageId()));
                            return;
                        }
                        if (checkTextMessage(sender, update)) {
                            return;
                        } else if (reportToOwner.haddle(sender, update)) {
                            return;
                        }
                        aiCheckMessage.checkMessage(sender, update);
                        clearOtherInfo.clearBotCommand(sender, update);
                        return;
                    }
                    aiCheckMedia.checkMedia(sender, update);
                    clearOtherInfo.clearAdviceInfo(sender, update);
                }
            } catch (TelegramApiException e) {
                throw new RuntimeException(e);
            }
        });

        threadPoolTaskExecutor.execute(() -> {
            try {
                //检测新入群用户且状态正常的用户
                if (update.getChatMember() != null && "left".equals(update.getChatMember().getOldChatMember().getStatus()) && "member".equals(update.getChatMember().getNewChatMember().getStatus()) && (update.getChatMember().getChat().isGroupChat() || update.getChatMember().getChat().isSuperGroupChat())) {
                    newMemberIntoGroup.handleMessage(sender, update, null);
                }

                //检测新入群Bot
                if (update.hasMessage() && (update.getMessage().getNewChatMembers() != null && !update.getMessage().getNewChatMembers().isEmpty()) && (update.getMessage().getChat().isGroupChat() || update.getMessage().getChat().isSuperGroupChat())) {
                    botFirstIntoGroup.handleMessage(sender, update);
                }

                if (update.hasMessage() && update.getMessage().getText() != null && update.getMessage().getChat().isUserChat()) {

                    if (update.getMessage().getText().contains("start _groupId")) {
                        GroupInfoWithBLOBs groupInfoWithBLOBs = groupInfoService.selAllByGroupId(update.getMessage().getText().split("_")[1].substring(7));
                        if (groupInfoWithBLOBs.getOwnerandanonymousadmins().contains(update.getMessage().getFrom().getId().toString())) {
                            addRuleCacheMap.updateUserMapping(update.getMessage().getFrom().getId().toString(), groupInfoWithBLOBs.getGroupid(), groupInfoWithBLOBs.getGroupname(), groupInfoWithBLOBs.getKeywordsflag(), groupInfoWithBLOBs.getAiflag(), groupInfoWithBLOBs.getCrontabflag());
                            deleteRuleCacheMap.updateUserMapping(update.getMessage().getFrom().getId().toString(), groupInfoWithBLOBs.getGroupid(), groupInfoWithBLOBs.getGroupname(), groupInfoWithBLOBs.getDeletekeywordflag());
                            botHelper.sendInlineKeyboard(sender, update);
                        }
                    } else if (update.getMessage().getText().contains("start _intoGroupInfo")) {
                        String[] idGroup = update.getMessage().getText().split("_")[1].substring(13).split("and");
                        String chatId = idGroup[0];
                        String userId = idGroup[1];
                        GroupInfoWithBLOBs groupInfoWithBLOBs = groupInfoService.selAllByGroupId(chatId);
                        if (update.getMessage().getFrom().getId().toString().equals(userId) && "open".equals(groupInfoWithBLOBs.getIntogroupcheckflag())) {
                            if ("compute".equals(groupInfoWithBLOBs.getCaptchamode())) {
                                captchaGenerator.sendCaptcha(sender, update, chatId);
                            } else if ("joinChannel".equals(groupInfoWithBLOBs.getCaptchamode())) {
                                followChannelVerification.sendCaptcha(sender, update, chatId);
                            }
                        } else {
                            sender.execute(sendContent.messageText(update, "❌这不是你的验证"));
                        }
                    } else if ("/start".equals(update.getMessage().getText())) {
                        String url = String.format("https://t.me/%s?startgroup=start", BaseInfo.getBotName());
                        List<String> keywordsButtons = new ArrayList<>();
                        KeywordsFormat keywordsFormat = new KeywordsFormat();
                        keywordsButtons.add("➕将Bot加入群组$$" + url);
                        keywordsButtons.add("❌关闭菜单##close");
                        keywordsFormat.setReplyText("<b>GitHub地址：</b><b><a href='https://github.com/youshandefeiyang/feiyangdigital-bot'>点击查看</a></b>\n<b>官方群组：</b><b><a href='https://t.me/feiyangdigital'>点击加入</a></b>\n");
                        keywordsFormat.setKeywordsButtons(keywordsButtons);
                        sender.execute((SendMessage) sendContent.createResponseMessage(update, keywordsFormat, "html"));
                    } else {
                        String userId = update.getMessage().getFrom().getId().toString();
                        if ("allow".equals(addRuleCacheMap.getKeywordsFlagForUser(userId))) {
                            addAutoReplyRule.addNewRule(sender, update);
                        } else if ("candelete".equals(deleteRuleCacheMap.getDeleteKeywordFlagMap(userId))) {
                            deleteSingleRuleByKeyWord.DeleteOption(sender, update);
                        } else if (StringUtils.hasText(captchaManager.getAnswerForUser(userId))) {
                            captchaGenerator.answerReplyhandle(sender, update);
                        }
                    }

                }

                if (update.hasCallbackQuery()) {
                    botHelper.handleCallbackQuery(sender, update);
                }
            } catch (TelegramApiException e) {
                throw new RuntimeException(e);
            }
        });

        threadPoolTaskExecutor.execute(() -> {
            try {
                if ((update.hasMessage() && (update.getMessage().getChat().isGroupChat() || update.getMessage().getChat().isSuperGroupChat()))
                        || (update.hasEditedMessage() && (update.getEditedMessage().getChat().isGroupChat() || update.getEditedMessage().getChat().isSuperGroupChat()))
                ) {
                    if (!update.hasMessage() && update.hasEditedMessage()) {
                        update.setMessage(update.getEditedMessage());
                    }

                    Long userId = update.getMessage().getFrom().getId();
                    String userName = StrUtil.concat(true, update.getMessage().getFrom().getFirstName(), update.getMessage().getFrom().getLastName());
                    String text = update.getMessage().getText();
                    Long chatId = update.getMessage().getChat().getId();
                    String chatName = update.getMessage().getChat().getTitle();
                    String timeContent = LocalDate.now(ZoneId.of("Asia/Shanghai")).format(DateTimeFormatter.ofPattern("yyyyMMdd"));

                    if (("/rank".equals(update.getMessage().getText()) || ("/rank@" + BaseInfo.getBotName()).equals(update.getMessage().getText())) && ("GroupAnonymousBot".equals(update.getMessage().getFrom().getUserName()) || checkUser.isGroupChannel(sender, update) || checkUser.isChatOwner(sender, update))) {
                        wordCloudGenerator.generateAndSendWordCloud(sender, chatId.toString(), chatName, timeContent);
                        sender.execute(new DeleteMessage(chatId.toString(), update.getMessage().getMessageId()));
                    } else if ("/rank".equals(update.getMessage().getText()) || ("/rank@" + BaseInfo.getBotName()).equals(update.getMessage().getText())) {
                        sender.execute(new DeleteMessage(chatId.toString(), update.getMessage().getMessageId()));
                    } else {
                        messageService.recordMessage(chatId, chatName, userId, userName, text, timeContent);
                    }
                }
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

    }

}
