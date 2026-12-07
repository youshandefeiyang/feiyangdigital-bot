package top.feiyangdigital.bot;

import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.MessageEntity;

import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class CustomEmojiSpamRule {
    private static final int MIN_EMOJI_COUNT = 10;
    private static final int MIN_DISTINCT_IDS = 8;
    private static final int MIN_COVERAGE_PERCENT = 60;

    private CustomEmojiSpamRule() {
    }

    static boolean matches(Message message) {
        if (message == null) {
            return false;
        }
        String body = message.getText();
        boolean hasBody = body != null && !body.isEmpty();
        String text = hasBody ? body : message.getCaption();
        if (text == null || text.length() < MIN_EMOJI_COUNT) {
            return false;
        }

        List<MessageEntity> entities;
        try {
            entities = hasBody ? message.getEntities() : message.getCaptionEntities();
        } catch (IndexOutOfBoundsException | NullPointerException e) {
            // 旧 SDK 取实体时会先按 offset/length 截取文本；遇到无效实体不据此删帖。
            return false;
        }
        if (entities == null || entities.size() < MIN_EMOJI_COUNT) {
            return false;
        }

        BitSet covered = new BitSet(text.length());
        Set<String> ids = new HashSet<>();
        int emojiCount = 0;
        int coveredCharacters = 0;
        for (MessageEntity entity : entities) {
            if (entity == null || !"custom_emoji".equals(entity.getType())) {
                continue;
            }
            String id = entity.getCustomEmojiId();
            Integer start = entity.getOffset();
            Integer length = entity.getLength();
            if (id == null || id.trim().isEmpty() || start == null || length == null
                    || start < 0 || length <= 0 || length > text.length() - start) {
                continue;
            }
            int end = start + length;
            // Telegram 的实体坐标是 UTF-16；校验边界，且不重复计算重叠实体。
            int overlap = covered.nextSetBit(start);
            if (splitsCodePoint(text, start) || splitsCodePoint(text, end)
                    || (overlap >= 0 && overlap < end)) {
                continue;
            }
            int characters = countNonWhitespace(text, start, end);
            if (characters == 0) {
                continue;
            }
            covered.set(start, end);
            coveredCharacters += characters;
            emojiCount++;
            ids.add(id.trim());
        }

        // 命中至少 10 个有效表情已保证有一行非空内容，不要求出现换行。
        return emojiCount >= MIN_EMOJI_COUNT && ids.size() >= MIN_DISTINCT_IDS
                && 100L * coveredCharacters >= (long) MIN_COVERAGE_PERCENT * countNonWhitespace(text, 0, text.length());
    }

    private static boolean splitsCodePoint(String text, int index) {
        return index > 0 && index < text.length()
                && Character.isHighSurrogate(text.charAt(index - 1))
                && Character.isLowSurrogate(text.charAt(index));
    }

    private static int countNonWhitespace(String text, int start, int end) {
        int count = 0;
        for (int i = start; i < end; ) {
            int codePoint = text.codePointAt(i);
            if (!Character.isWhitespace(codePoint) && !Character.isSpaceChar(codePoint)) {
                count++;
            }
            i += Character.charCount(codePoint);
        }
        return count;
    }
}
