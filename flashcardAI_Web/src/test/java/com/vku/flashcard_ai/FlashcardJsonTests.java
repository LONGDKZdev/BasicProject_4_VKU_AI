package com.vku.flashcard_ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.api.core.ApiFutures;
import com.google.cloud.firestore.*;
import com.google.firebase.cloud.FirestoreClient;
import com.vku.flashcard_ai.modules.ai.*;
import com.vku.flashcard_ai.modules.ai.engine.PersonalAiBrainService;
import com.vku.flashcard_ai.modules.ai.engine.VocabularyKnowledgeBase;
import com.vku.flashcard_ai.modules.ai.model.AiChatHistory;
import com.vku.flashcard_ai.modules.ai.model.PersonalAiBrain;
import com.vku.flashcard_ai.modules.flashcard.Flashcard;
import com.vku.flashcard_ai.modules.flashcard.FlashcardJson;
import com.vku.flashcard_ai.modules.topic.*;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FlashcardJsonTests {
    private final ObjectMapper mapper = new ObjectMapper();
    private final FlashcardJson json = new FlashcardJson(mapper);
    private final TopicService topics = new TopicService(json);
    private static final String EMPTY_LEGACY_CARD = """
        {"englishVocabulary":null,"vietnameseVocabulary":null,"example":null,"pronunciation":null,"wordPos":null}
        """;
    private static final String CHEMISTRY = """
        [
          {"word":"Atom","pos":"n","phonetic":"/ˈætəm/","meaning":"Nguyên tử","topic":"Chemistry"},
          {"word":"Molecule","pos":"n","phonetic":"/ˈmɒlɪkjuːl/","meaning":"Phân tử","topic":"Chemistry"},
          {"word":"Element","pos":"n","phonetic":"/ˈelɪmənt/","meaning":"Nguyên tố hóa học","topic":"Chemistry"},
          {"word":"Compound","pos":"n","phonetic":"/ˈkɒmpaʊnd/","meaning":"Hợp chất","topic":"Chemistry"},
          {"word":"Chemical reaction","pos":"n","phonetic":"/ˈkemɪkl riˈækʃn/","meaning":"Phản ứng hóa học","topic":"Chemistry"},
          {"word":"Solution","pos":"n","phonetic":"/səˈluːʃn/","meaning":"Dung dịch","topic":"Chemistry"},
          {"word":"Solvent","pos":"n","phonetic":"/ˈsɒlvənt/","meaning":"Dung môi","topic":"Chemistry"},
          {"word":"Solute","pos":"n","phonetic":"/ˈsɒljuːt/","meaning":"Chất tan","topic":"Chemistry"},
          {"word":"Acid","pos":"n","phonetic":"/ˈæsɪd/","meaning":"Axit","topic":"Chemistry"},
          {"word":"Base","pos":"n","phonetic":"/beɪs/","meaning":"Bazơ","topic":"Chemistry"},
          {"word":"Catalyst","pos":"n","phonetic":"/ˈkætəlɪst/","meaning":"Chất xúc tác","topic":"Chemistry"},
          {"word":"Precipitate","pos":"n","phonetic":"/prɪˈsɪpɪteɪt/","meaning":"Kết tủa","topic":"Chemistry"},
          {"word":"Evaporation","pos":"n","phonetic":"/ɪˌvæpəˈreɪʃn/","meaning":"Sự bay hơi","topic":"Chemistry"},
          {"word":"Chemical bond","pos":"n","phonetic":"/ˈkemɪkl bɒnd/","meaning":"Liên kết hóa học","topic":"Chemistry"},
          {"word":"Oxidation","pos":"n","phonetic":"/ˌɒksɪˈdeɪʃn/","meaning":"Sự oxi hóa","topic":"Chemistry"}
        ]
        """;

    private void assertChemistry(String raw) throws Exception {
        JsonNode expected = mapper.readTree(CHEMISTRY);
        JsonNode cards = mapper.readTree(raw);
        assertEquals(15, cards.size());
        for (int i = 0; i < cards.size(); i++) {
            JsonNode card = cards.get(i);
            assertEquals(5, card.size());
            assertEquals(expected.get(i).get("word"), card.get("englishVocabulary"));
            assertEquals(expected.get(i).get("meaning"), card.get("vietnameseVocabulary"));
            assertEquals(expected.get(i).get("phonetic"), card.get("pronunciation"));
            assertEquals("(n)", card.get("wordPos").textValue());
            assertEquals("", card.get("example").textValue());
        }
    }

    @Test
    void pasteOriginalAndAppendFromChat() throws Exception {
        try (var client = mockStatic(FirestoreClient.class)) {
            Firestore db = mock(Firestore.class);
            CollectionReference collection = mock(CollectionReference.class);
            DocumentReference ref = mock(DocumentReference.class);
            client.when(FirestoreClient::getFirestore).thenReturn(db);
            when(db.collection("topics")).thenReturn(collection);
            when(collection.document("chem")).thenReturn(ref);
            when(ref.set(any(Topic.class))).thenReturn(ApiFutures.immediateFuture(null));
            Topic topic = new Topic();
            topic.setTopicId("chem");
            topic.setDataJson(CHEMISTRY);
            topics.saveTopic(topic);
            verify(ref).set(topic);
            assertEquals(15, topic.getCount());
            assertChemistry(topic.getDataJson());

            DocumentSnapshot snapshot = mock(DocumentSnapshot.class);
            Topic existing = new Topic();
            existing.setDataJson("[" + String.join(",", java.util.Collections.nCopies(15, EMPTY_LEGACY_CARD)) + "]");
            when(ref.get()).thenReturn(ApiFutures.immediateFuture(snapshot));
            when(snapshot.exists()).thenReturn(true);
            when(snapshot.toObject(Topic.class)).thenReturn(existing);
            when(ref.update(eq("dataJson"), eq(topic.getDataJson()), eq("count"), eq(15),
                    eq("orderIndex"), anyLong())).thenReturn(ApiFutures.immediateFuture(null));
            assertTrue(topics.appendJsonToTopic("chem", json.normalizeReply(CHEMISTRY)).contains("15"));
            existing.setDataJson(topic.getDataJson());
            assertTrue(topics.appendJsonToTopic("chem", CHEMISTRY).contains("đã tồn tại"));
        }
    }

    @Test
    void onlyIgnoreFullyEmptyLegacyCardsAlreadyInStorage() {
        String mixed = "[" + EMPTY_LEGACY_CARD + ", {\"word\":\"Atom\",\"meaning\":\"Nguyên tử\"}]";
        assertEquals("Atom", json.parseStored(mixed).get(0).getEnglishVocabulary());
        assertThrows(IllegalArgumentException.class, () -> json.parse(mixed));
        assertThrows(IllegalArgumentException.class, () -> json.parseStored("[{\"word\":\"Atom\"}]"));
        assertThrows(IllegalArgumentException.class, () -> json.parseStored("[{}]"));
    }

    @Test
    void normalizeHistoryAndNewReplyBeforeSavingIt() throws Exception {
        String history = mapper.writeValueAsString(List.of(
                Map.of("sender", "user", "content", "Hóa học"),
                Map.of("sender", "ai", "content", "```json\n" + CHEMISTRY + "\n```")));
        AiService ai = mock(AiService.class);
        ChatHistoryService chats = mock(ChatHistoryService.class);
        AiController controller = new AiController(ai, chats, mock(PersonalAiBrainService.class), json);
        AiChatHistory session = new AiChatHistory();
        session.setChatId("chem");
        session.setMessagesJson(history);
        when(chats.getHistoriesByUser("tester")).thenReturn(List.of(session));
        when(chats.getMessagesJsonByChatId("chem")).thenReturn(history);
        when(ai.callAiModelWithHistory("tiếp", json.normalizeHistory(history)))
                .thenReturn("Đây là bộ thẻ Hóa học:\n```json\n" + CHEMISTRY + "\n```");
        var response = controller.sendChatMessage(Map.of("chatId", "chem", "message", "tiếp", "modelType", "gemini"), () -> "tester");
        String reply = (String) ((Map<?, ?>) response.getBody()).get("reply");
        assertChemistry(reply);
        verify(chats).saveMessageToSession("chem", "ai", reply, "gemini");
        controller.getChatHistories(() -> "tester");
        JsonNode messages = mapper.readTree(session.getMessagesJson());
        assertEquals("Hóa học", messages.get(0).get("content").asText());
        assertChemistry(messages.get(1).get("content").asText());
    }

    @Test
    void personalMemoryAlsoAcceptsLegacyVocabulary() throws Exception {
        PersonalAiBrainService memory = spy(new PersonalAiBrainService(mapper, json));
        PersonalAiBrain brain = new PersonalAiBrain();
        brain.setCustomKnowledgeJson(CHEMISTRY);
        doReturn(brain).when(memory).getOrCreateBrain("tester");
        assertChemistry(json.write(memory.getAndSyncUserKnowledge("tester", List.of())));
        assertChemistry(json.normalizeReply("🧠 [Tri thức riêng bạn đã dạy]: " + CHEMISTRY));
        verify(memory, never()).saveBrain(any());
    }

    @Test
    void missingDataNeverReachesFirestore() throws Exception {
        try (var client = mockStatic(FirestoreClient.class)) {
            for (String bad : List.of("null", "{broken", "[null]", "[{}]", "[{\"word\":\"Atom\",\"meaning\":null}]",
                    "[{\"word\":\"Atom\",\"meaning\":\"Nguyên tử\"},{}]", "[{\"word\":\" \",\"meaning\":\"Nghĩa\"}]")) {
                Topic topic = new Topic();
                topic.setTopicId("existing");
                topic.setDataJson(bad);
                assertThrows(IllegalArgumentException.class, () -> topics.saveTopic(topic));
                assertThrows(IllegalArgumentException.class, () -> topics.appendJsonToTopic("existing", bad));
                assertEquals(400, new TopicController(topics).appendJsonToTopic(
                        Map.of("topicId", "existing", "json", bad)).getStatusCode().value());
            }
            client.verifyNoInteractions();
        }
    }

    @Test
    void preserveTextExamplesAndOldObjectLists() {
        String one = "{\"english\":\"Salt\",\"vietnamese\":\"Muối\",\"example\":\"Salt. Dịch: Muối.\"}";
        assertEquals(2, json.parse(one + ",\n" + one).size());
        assertEquals(2, json.parse(one + one).size());
        assertEquals("Salt. Dịch: Muối.", json.parse(json.normalizeReply(one)).get(0).getExample());
        assertTrue(json.parse("[]").isEmpty());
        for (String text : List.of("Chào bạn", "{\"answer\":42}", "Hãy dùng {id}")) {
            assertEquals(text, json.normalizeReply(text));
        }
    }

    @Test
    void duplicatesInPersonalMemoryCannotBlockGeneration() {
        VocabularyKnowledgeBase knowledge = new VocabularyKnowledgeBase(null, topics);
        Flashcard atom = json.parse(CHEMISTRY).get(0);
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> assertEquals(1,
                knowledge.searchWithCspAndCosine("Atom", 2, java.util.Set.of(), List.of(atom, atom)).size()));
    }
}
