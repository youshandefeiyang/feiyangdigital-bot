package top.feiyangdigital.bot;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.telegram.telegrambots.meta.api.methods.updates.GetUpdates;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.Update;

@Configuration(proxyBeanMethods = false)
public class ChecklistUpdateSupport {
    @Bean
    Jackson2ObjectMapperBuilderCustomizer webhookUpdateCustomizer() {
        return builder -> builder.mixIn(Update.class, ChecklistUpdateMixin.class);
    }

    public static void enableForLongPolling() {
        // 必须先于 Bot API 调用安装，避免 Jackson 缓存旧 Update 反序列化器。
        PollingMapper.install();
    }

    static boolean hasChecklist(Message message) {
        return message instanceof ChecklistMessage && ((ChecklistMessage) message).checklist;
    }

    // 只扩展入站消息及其编辑消息，不把被引用的清单误算作当前消息。
    abstract static class ChecklistUpdateMixin {
        @JsonDeserialize(as = ChecklistMessage.class)
        abstract void setMessage(Message message);

        @JsonDeserialize(as = ChecklistMessage.class)
        abstract void setEditedMessage(Message message);
    }

    public static final class ChecklistMessage extends Message {
        private boolean checklist;

        @JsonSetter("checklist")
        public void readChecklist(JsonNode checklist) {
            // 只保留类型标记，不保存标题、任务或实体。
            this.checklist = checklist != null && checklist.isObject();
        }
    }

    private static final class PollingMapper extends GetUpdates {
        private static void install() {
            OBJECT_MAPPER.addMixIn(Update.class, ChecklistUpdateMixin.class);
        }
    }
}
