package com.vku.flashcard_ai.modules.topic;

import com.google.api.core.ApiFuture;
import com.google.cloud.firestore.*;
import com.google.firebase.cloud.FirestoreClient;
import com.vku.flashcard_ai.modules.flashcard.Flashcard;
import com.vku.flashcard_ai.modules.flashcard.FlashcardJson;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ExecutionException;

@Service
@SuppressWarnings("null")
public class TopicService {

    private static final String COLLECTION_NAME = "topics";
    private final FlashcardJson flashcardJson;

    public TopicService(FlashcardJson flashcardJson) {
        this.flashcardJson = flashcardJson;
    }

    public String getUserIdByUsername(String username) {
        try {
            Firestore db = FirestoreClient.getFirestore();
            List<QueryDocumentSnapshot> docs = db.collection("users")
                    .whereEqualTo("username", username)
                    .get().get().getDocuments();
            if (!docs.isEmpty()) {
                String id = docs.get(0).getString("userId");
                if (id != null && !id.isEmpty()) {
                    return id;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return username;
    }

    // 1. Lấy danh sách sắp xếp ưu tiên bộ thẻ vừa thao tác lên đầu
    public List<Topic> getTopicsByUser(String userId) throws ExecutionException, InterruptedException {
        Firestore db = FirestoreClient.getFirestore();
        ApiFuture<QuerySnapshot> future = db.collection(COLLECTION_NAME)
                .whereEqualTo("userId", userId)
                .get();

        List<QueryDocumentSnapshot> documents = future.get().getDocuments();
        List<Topic> topics = new ArrayList<>();
        for (DocumentSnapshot doc : documents) {
            Topic topic = doc.toObject(Topic.class);
            if (topic != null) {
                topics.add(topic);
            }
        }

        // Sắp xếp orderIndex giảm dần (thẻ mới nhất/vừa sửa lên đầu) trên RAM
        topics.sort((a, b) -> Long.compare(b.getOrderIndex(), a.getOrderIndex()));

        return topics;
    }

    public String saveTopic(Topic topic) throws ExecutionException, InterruptedException {
        boolean isNew = (topic.getTopicId() == null || topic.getTopicId().isEmpty());
        List<Flashcard> parsedCards = isNew && topic.getDataJson() == null
                ? List.of() : flashcardJson.parse(topic.getDataJson());
        topic.setDataJson(flashcardJson.write(parsedCards));
        if (!isNew || !parsedCards.isEmpty()) topic.setCount(parsedCards.size());
        Firestore db = FirestoreClient.getFirestore();

        if (isNew) {
            topic.setTopicId(UUID.randomUUID().toString());
            topic.setCreatedAt(System.currentTimeMillis());
        }

        db.collection(COLLECTION_NAME).document(topic.getTopicId()).set(topic).get();

        // Đồng bộ đổi tên toàn bộ nhóm chat bên ai_chat_histories nếu đổi tên Topic
        if (!isNew && topic.getName() != null) {
            try {
                String originChatId = topic.getTopicId() + "-origin";
                renameChatSessionFromTopic(originChatId, topic.getName());
            } catch (Exception ignored) {}
        }

        return "Topic saved successfully!";
    }

    private void renameChatSessionFromTopic(String originChatId, String newTitle) {
        try {
            Firestore db = FirestoreClient.getFirestore();
            List<QueryDocumentSnapshot> groupDocs = db.collection("ai_chat_histories")
                    .whereEqualTo("groupId", originChatId)
                    .get().get().getDocuments();

            for (DocumentSnapshot childDoc : groupDocs) {
                String childId = childDoc.getId();
                if (childId.endsWith("-origin")) {
                    childDoc.getReference().update("title", newTitle);
                } else if (childId.contains("-no")) {
                    String noSuffix = childId.substring(childId.lastIndexOf("-no"));
                    String noNumber = noSuffix.replace("-no", " No.");
                    childDoc.getReference().update("title", newTitle + noNumber);
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    // Nối JSON từ vựng mới vào Topic và TỰ ĐỘNG LỌC TRÙNG TỪ VỰNG bằng Jackson ObjectMapper
    public String appendJsonToTopic(String topicId, String rawInputJson) throws ExecutionException, InterruptedException {
        List<Flashcard> incomingCards = flashcardJson.parse(rawInputJson);
        if (incomingCards.isEmpty()) {
            throw new IllegalArgumentException("Không có thẻ từ vựng để thêm.");
        }
        Firestore db = FirestoreClient.getFirestore();
        DocumentReference docRef = db.collection(COLLECTION_NAME).document(topicId);
        DocumentSnapshot doc = docRef.get().get();

        if (!doc.exists()) {
            return "Không tìm thấy chủ đề!";
        }

        Topic topic = doc.toObject(Topic.class);
        String existingJson = (topic != null && topic.getDataJson() != null) ? topic.getDataJson().trim() : "[]";

        // Không ghi đè bộ thẻ hiện tại nếu dữ liệu cũ không đọc được.
        List<Flashcard> existingCards;
        try {
            existingCards = flashcardJson.parseStored(existingJson);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Chủ đề có thẻ lỗi. Mở Sửa và thay dữ liệu lỗi bằng JSON gốc từ lịch sử chat.", ex);
        }

        // 2. Tạo tập hợp các từ tiếng Anh đã tồn tại (chữ thường) để tra cứu O(1)
        Set<String> existingVocabSet = new HashSet<>();
        for (Flashcard card : existingCards) {
            if (card.getEnglishVocabulary() != null && !card.getEnglishVocabulary().trim().isEmpty()) {
                existingVocabSet.add(card.getEnglishVocabulary().trim().toLowerCase());
            }
        }

        // 3. Lọc bỏ từ trùng lặp và thêm từ mới
        int addedCount = 0;
        int duplicateCount = 0;

        for (Flashcard newCard : incomingCards) {
            String eng = (newCard.getEnglishVocabulary() != null) ? newCard.getEnglishVocabulary().trim() : "";
            if (eng.isEmpty()) continue;

            String normalizedKey = eng.toLowerCase();
            if (existingVocabSet.contains(normalizedKey)) {
                duplicateCount++;
            } else {
                existingCards.add(newCard);
                existingVocabSet.add(normalizedKey);
                addedCount++;
            }
        }

        if (addedCount == 0) {
            return "Tất cả các từ vựng này đều đã tồn tại trong bộ Flashcard!";
        }

        // 4. Serialize lại thành chuỗi JSON chuẩn và cập nhật Firestore
        docRef.update(
                "dataJson", flashcardJson.write(existingCards),
                "count", existingCards.size(),
                "orderIndex", System.currentTimeMillis()
        ).get();
        if (duplicateCount > 0) {
            return String.format("Đã thêm thành công %d từ mới (Đã bỏ qua %d từ bị trùng)!", addedCount, duplicateCount);
        }
        return String.format("Đã thêm thành công toàn bộ %d từ vựng vào Flashcard!", addedCount);
    }

    // Hàm dùng chung: Làm sạch chuỗi đầu vào và parse thành List<Flashcard> bằng Jackson
    public List<Flashcard> parseFlashcardList(String rawJson) {
        try {
            return flashcardJson.parseStored(rawJson);
        } catch (IllegalArgumentException e) {
            // Khi đọc để học, bỏ qua bộ lỗi thay vì làm gián đoạn các chủ đề khác.
            return new ArrayList<>();
        }
    }

    public String deleteTopic(String topicId) {
        Firestore db = FirestoreClient.getFirestore();
        db.collection(COLLECTION_NAME).document(topicId).delete();

        try {
            List<QueryDocumentSnapshot> chatDocs = db.collection("ai_chat_histories")
                    .whereEqualTo("topicId", topicId)
                    .get().get().getDocuments();
            for (DocumentSnapshot doc : chatDocs) {
                doc.getReference().delete();
            }
        } catch (Exception e) {
            e.printStackTrace();
        }

        return "Topic deleted successfully!";
    }
}
