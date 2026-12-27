package com.vku.flashcard_ai.modules.flashcard;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Cùng một định dạng cho câu trả lời AI, bộ nhớ cá nhân và dữ liệu chủ đề. */
@Component
public class FlashcardJson {
    private static final Pattern FENCE = Pattern.compile("(?is)```(?:json)?\\s*(.*?)```");
    private final ObjectMapper mapper;

    public FlashcardJson(ObjectMapper mapper) {
        this.mapper = mapper.copy().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    public List<Flashcard> parse(String input) {
        return parse(input, false);
    }

    // Chỉ dữ liệu cũ mới được phép bỏ qua đúng dạng thẻ rỗng do bản trước ghi xuống.
    public List<Flashcard> parseStored(String input) {
        return parse(input, true);
    }

    private List<Flashcard> parse(String input, boolean stored) {
        if (input == null || input.isBlank()) {
            throw new IllegalArgumentException("Dữ liệu thẻ trống. Dùng [] nếu muốn xóa hết thẻ.");
        }
        String text = input.strip();
        Matcher fence = FENCE.matcher(text);
        if (fence.matches()) text = fence.group(1).strip();
        if (!text.contains("\"") && (text.contains("&quot;") || text.contains("&#34;"))) {
            text = text.replace("&quot;", "\"").replace("&#34;", "\"")
                    .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&#39;", "'");
        }
        // Các phiên chat cũ có thể chứa nhiều object liên tiếp, không bọc mảng.
        if (text.startsWith("{")) text = "[" + text + "]";
        JsonNode rows;
        try {
            rows = mapper.readTree(text);
        } catch (JsonProcessingException ex) {
            try {
                rows = mapper.readTree(text.replaceAll("}\\s*\\{", "},{"));
            } catch (JsonProcessingException invalid) {
                throw new IllegalArgumentException("JSON thẻ sai cú pháp. Hãy kiểm tra dấu ngoặc và dấu phẩy.", invalid);
            }
        }
        if (!rows.isArray()) throw new IllegalArgumentException("Cần một danh sách thẻ JSON.");

        List<Flashcard> cards = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            JsonNode row = rows.get(i);
            if (stored && row.size() == 5 && row.path("englishVocabulary").isNull()
                    && row.path("vietnameseVocabulary").isNull() && row.path("wordPos").isNull()
                    && row.path("pronunciation").isNull() && row.path("example").isNull()) continue;
            String english = field(row, "englishVocabulary", "word", "english");
            String vietnamese = field(row, "vietnameseVocabulary", "meaning", "vietnamese");
            if (english.isEmpty() || vietnamese.isEmpty()) {
                throw new IllegalArgumentException("Thẻ số " + (i + 1)
                        + " thiếu từ tiếng Anh hoặc nghĩa tiếng Việt. Chưa lưu thay đổi.");
            }
            Flashcard card = new Flashcard();
            card.setEnglishVocabulary(english);
            card.setVietnameseVocabulary(vietnamese);
            card.setExample(field(row, "example"));
            card.setPronunciation(field(row, "pronunciation", "phonetic", "ipa"));
            String pos = field(row, "wordPos", "pos", "partOfSpeech");
            card.setWordPos(pos.matches("(?i)n|v|adj|adv") ? "(" + pos + ")" : pos);
            cards.add(card);
        }
        return cards;
    }

    private static String field(JsonNode row, String... names) {
        for (String name : names) {
            JsonNode value = row.path(name);
            if (value.isTextual() && !value.textValue().isBlank()) return value.textValue().strip();
        }
        return "";
    }

    public String write(List<Flashcard> cards) {
        try {
            return mapper.writeValueAsString(cards);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Không thể chuyển thẻ sang JSON.", ex);
        }
    }

    // Chỉ chuyển câu trả lời chứa thẻ. Giữ nguyên hội thoại, kể cả JSON không liên quan.
    public String normalizeReply(String reply) {
        if (reply == null || !reply.contains("{")) return reply;
        String candidate = reply.strip();
        String rulePrefix = "🧠 [Tri thức riêng bạn đã dạy]: ";
        if (candidate.startsWith(rulePrefix)) candidate = candidate.substring(rulePrefix.length());
        Matcher block = FENCE.matcher(candidate);
        if (block.find()) {
            candidate = block.group(1);
            if (block.find()) return reply;
        }
        try {
            List<Flashcard> cards = parse(candidate);
            return cards.isEmpty() ? reply : mapper.writerWithDefaultPrettyPrinter().writeValueAsString(cards);
        } catch (IllegalArgumentException | JsonProcessingException ex) {
            return reply;
        }
    }

    public String normalizeHistory(String history) {
        if (history == null || history.isBlank()) return "[]";
        try {
            JsonNode messages = mapper.readTree(history);
            if (!messages.isArray()) return history;
            boolean changed = false;
            for (JsonNode item : messages) {
                if (item instanceof ObjectNode message && "ai".equals(message.path("sender").asText())
                        && message.path("content").isTextual()) {
                    String old = message.get("content").textValue();
                    String updated = normalizeReply(old);
                    if (!old.equals(updated)) {
                        message.put("content", updated);
                        changed = true;
                    }
                }
            }
            return changed ? mapper.writeValueAsString(messages) : history;
        } catch (JsonProcessingException ex) {
            return history;
        }
    }
}
