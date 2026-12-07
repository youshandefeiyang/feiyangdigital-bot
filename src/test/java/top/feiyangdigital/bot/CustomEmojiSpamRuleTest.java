package top.feiyangdigital.bot;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.meta.api.methods.updates.GetUpdates;
import org.telegram.telegrambots.meta.api.objects.Message;
import org.telegram.telegrambots.meta.api.objects.MessageEntity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CustomEmojiSpamRuleTest {
    @BeforeAll
    static void enableLongPollingSupportAsAtProductionStartup() {
        ChecklistUpdateSupport.enableForLongPolling();
    }

    @Test
    void matchesAtTheMinimumSpanAndUniqueIdThresholdsOnASingleLine() {
        assertTrue(CustomEmojiSpamRule.matches(customText(10, 8, "★", "")));
    }

    @Test
    void requiresAtLeastTenSpansEvenWhenEveryIdIsUnique() {
        assertFalse(CustomEmojiSpamRule.matches(customText(9, 9, "★", "")));
    }

    @Test
    void requiresAtLeastEightDifferentCustomEmojiIds() {
        assertFalse(CustomEmojiSpamRule.matches(customText(10, 7, "★", "")));
    }

    @Test
    void acceptsExactlySixtyPercentCoverage() {
        assertTrue(CustomEmojiSpamRule.matches(customText(12, 8, "★", "abcdefgh")));
    }

    @Test
    void rejectsCoverageBelowSixtyPercent() {
        assertFalse(CustomEmojiSpamRule.matches(customText(11, 8, "★", "abcdefgh")));
    }

    @Test
    void ignoresWhitespaceAcrossMultipleLinesInTheCoverageDenominator() {
        Message message = new Message();
        message.setText("★ \t\n".repeat(10) + "\u3000".repeat(20));
        List<MessageEntity> entities = new ArrayList<>();
        for (int index = 0; index < 10; index++) {
            entities.add(customEntity(index * 4, 1, id(index % 8)));
        }
        message.setEntities(entities);

        assertTrue(CustomEmojiSpamRule.matches(message));
    }

    @Test
    void usesCodePointsRatherThanUtf16UnitsForSupplementaryEmojiDensity() {
        // Ten supplementary glyphs occupy twenty UTF-16 units, but only ten code points.
        assertFalse(CustomEmojiSpamRule.matches(customText(10, 8, "😀", "abcdefgh")));
    }

    @Test
    void acceptsSupplementaryEmojiWithExactlySixtyPercentCodePointCoverage() {
        assertTrue(CustomEmojiSpamRule.matches(customText(12, 8, "😀", "abcdefgh")));
    }

    @Test
    void interpretsEntityOffsetsAsUtf16AfterASupplementaryPrefix() {
        Message message = customText(10, 8, "★", "");
        message.setText("🚀" + message.getText());
        for (MessageEntity entity : message.getEntities()) {
            entity.setOffset(entity.getOffset() + 2);
        }

        assertTrue(CustomEmojiSpamRule.matches(message));
    }

    @Test
    void ordinaryUnicodeEmojiWithoutCustomEmojiEntitiesDoNotMatch() {
        Message message = new Message();
        message.setText("😀🚀⭐🎉".repeat(20));

        assertFalse(CustomEmojiSpamRule.matches(message));
    }

    @Test
    void formattingEntitiesAreNotCustomEmojiSpans() {
        Message message = customText(10, 8, "★", "");
        for (MessageEntity entity : message.getEntities()) {
            entity.setType("bold");
        }

        assertFalse(CustomEmojiSpamRule.matches(message));
    }

    @Test
    void duplicateRangesCannotInflateTheSpanCountOrIdCount() {
        Message message = customText(9, 9, "★", "");
        for (int index = 0; index < 12; index++) {
            message.getEntities().add(customEntity(0, 1, id(100 + index)));
        }

        assertFalse(CustomEmojiSpamRule.matches(message));
    }

    @Test
    void overlappingRangesCannotInflateTheSpanCount() {
        Message message = customText(9, 9, "★", "★");
        message.getEntities().add(customEntity(8, 2, id(99)));

        assertFalse(CustomEmojiSpamRule.matches(message));
    }

    @Test
    void duplicatedValidEntitiesDoNotBreakAnOtherwiseMatchingMessage() {
        Message message = customText(10, 8, "★", "");
        message.getEntities().add(customEntity(0, 1, id(0)));

        assertTrue(CustomEmojiSpamRule.matches(message));
    }

    @Test
    void blankCustomEmojiIdsCannotCreateExtraDistinctIds() {
        Message message = customText(10, 7, "★", "");
        message.getEntities().get(7).setCustomEmojiId("");
        message.getEntities().get(8).setCustomEmojiId(" \t");
        // A missing identifier must also be ignored.
        MessageEntity missingId = new MessageEntity();
        missingId.setType("custom_emoji");
        missingId.setOffset(9);
        missingId.setLength(1);
        message.getEntities().set(9, missingId);

        assertFalse(CustomEmojiSpamRule.matches(message));
    }

    @Test
    void invalidAndMissingEntityBoundsCannotCreateExtraSpans() {
        Message message = customText(9, 9, "★", "x");
        List<MessageEntity> entities = message.getEntities();
        entities.add(customEntity(-1, 1, id(90)));
        entities.add(customEntity(0, 0, id(91)));
        entities.add(customEntity(10, 1, id(92)));
        entities.add(customEntity(Integer.MAX_VALUE, Integer.MAX_VALUE, id(93)));
        MessageEntity missingOffset = new MessageEntity();
        missingOffset.setType("custom_emoji");
        missingOffset.setLength(1);
        missingOffset.setCustomEmojiId(id(94));
        entities.add(missingOffset);
        MessageEntity missingLength = new MessageEntity();
        missingLength.setType("custom_emoji");
        missingLength.setOffset(0);
        missingLength.setCustomEmojiId(id(95));
        entities.add(missingLength);
        entities.add(null);

        assertFalse(CustomEmojiSpamRule.matches(message));
    }

    @Test
    void spanThatSplitsASurrogatePairIsNotAValidAdditionalSpan() {
        Message message = customText(9, 9, "😀", "😀");
        message.getEntities().add(customEntity(19, 1, id(99)));

        assertFalse(CustomEmojiSpamRule.matches(message));
    }

    @Test
    void matchesMediaCaptionsUsingCaptionEntities() {
        Message textVersion = customText(10, 8, "😀", "");
        Message mediaVersion = new Message();
        mediaVersion.setCaption(textVersion.getText());
        mediaVersion.setCaptionEntities(textVersion.getEntities());

        assertTrue(CustomEmojiSpamRule.matches(mediaVersion));
    }

    @Test
    void doesNotUseTextEntitiesAsCaptionEntities() {
        Message textVersion = customText(10, 8, "★", "");
        Message mediaVersion = new Message();
        mediaVersion.setCaption(textVersion.getText());
        mediaVersion.setEntities(textVersion.getEntities());

        assertFalse(CustomEmojiSpamRule.matches(mediaVersion));
    }

    @Test
    void decodesSyntheticMultiLineMetadataWithManyDistinctCustomEmoji() throws Exception {
        // Deliberately content-free reconstruction: seven lines, 42 glyph spans, 30 placeholder IDs.
        StringBuilder text = new StringBuilder();
        List<String> entities = new ArrayList<>();
        int count = 0;
        for (int width : new int[]{7, 8, 4, 4, 4, 8, 7}) {
            if (text.length() > 0) {
                text.append('\n');
            }
            for (int index = 0; index < width; index++) {
                entities.add("{\"type\":\"custom_emoji\",\"offset\":" + text.length()
                        + ",\"length\":2,\"custom_emoji_id\":\"" + id(count++ % 30) + "\"}");
                text.append("🔥");
            }
        }
        String json = "{\"ok\":true,\"result\":[{\"update_id\":1,\"message\":{\"message_id\":1,"
                + "\"date\":1796587200,\"chat\":{\"id\":-1001234567890,\"type\":\"supergroup\"},"
                + "\"text\":\"" + text.toString().replace("\n", "\\n") + "\","
                + "\"entities\":[" + String.join(",", entities) + "]}}]}";
        Message message = new GetUpdates().deserializeResponse(json).get(0).getMessage();

        assertTrue(CustomEmojiSpamRule.matches(message));
    }

    @Test
    void handlesAbsentTextAndEntitiesWithoutMatching() {
        assertFalse(CustomEmojiSpamRule.matches(null));
        assertFalse(CustomEmojiSpamRule.matches(new Message()));
        Message message = new Message();
        message.setText("★".repeat(10));
        message.setEntities(Collections.emptyList());
        assertFalse(CustomEmojiSpamRule.matches(message));
        message.setEntities(Arrays.asList(null, new MessageEntity()));
        assertFalse(CustomEmojiSpamRule.matches(message));
    }

    private static Message customText(int spanCount, int distinctIds, String glyph, String suffix) {
        Message message = new Message();
        message.setText(glyph.repeat(spanCount) + suffix);
        List<MessageEntity> entities = new ArrayList<>();
        for (int index = 0; index < spanCount; index++) {
            entities.add(customEntity(index * glyph.length(), glyph.length(), id(index % distinctIds)));
        }
        message.setEntities(entities);
        return message;
    }

    private static MessageEntity customEntity(int offset, int length, String emojiId) {
        MessageEntity entity = new MessageEntity();
        entity.setType("custom_emoji");
        entity.setOffset(offset);
        entity.setLength(length);
        entity.setCustomEmojiId(emojiId);
        return entity;
    }

    private static String id(int index) {
        return "sample-custom-emoji-" + index;
    }
}
