/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 등록 기능의 GeminiLiveTest 시나리오를 검증합니다.
 */
package com.woori.wooriduri.regist.ai;

import com.woori.wooriduri.regist.client.GeminiClient;
import com.woori.wooriduri.regist.config.*;
import com.woori.wooriduri.regist.service.TemplateSchema;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.Properties;
import static org.junit.jupiter.api.Assertions.*;

@org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "regist.gemini.live", matches = "true")
@Tag("gemini-live")
class GeminiLiveTest {
    @Test void receivesStructuredJsonWithoutDatabase() throws Exception {
        Properties env = new Properties();
        if (Files.exists(Path.of(".env"))) try (var reader=Files.newBufferedReader(Path.of(".env"))) { env.load(reader); }
        var properties=new GeminiProperties();
        properties.setApiKey(System.getenv().getOrDefault("GEMINI_API_KEY",env.getProperty("GEMINI_API_KEY","")));
        properties.setModel(System.getenv().getOrDefault("GEMINI_MODEL",env.getProperty("GEMINI_MODEL",properties.getModel())));
        assertFalse(properties.getApiKey().isBlank(),"GEMINI_API_KEY must be configured for explicit live test");
        var mapper=new ObjectMapper();
        var schema=mapper.readTree("{\"type\":\"object\",\"properties\":{\"ok\":{\"type\":\"boolean\"}},\"required\":[\"ok\"],\"additionalProperties\":false}");
        var client=new GeminiClient(new GeminiConfig().geminiRestClient(properties),properties,mapper);
        var result=mapper.readTree(client.generate("API transport smoke test only. No legal or template generation. Return {\"ok\":true} using the provided schema.",schema));
        assertTrue(result.path("ok").asBoolean());
    }
    @Test void acceptsCompleteTemplateSchemaWithoutSaving() throws Exception {
        Properties env = new Properties();
        if (Files.exists(Path.of(".env"))) try (var reader=Files.newBufferedReader(Path.of(".env"))) { env.load(reader); }
        var properties=new GeminiProperties();
        properties.setApiKey(System.getenv().getOrDefault("GEMINI_API_KEY",env.getProperty("GEMINI_API_KEY","")));
        properties.setModel(System.getenv().getOrDefault("GEMINI_MODEL",env.getProperty("GEMINI_MODEL",properties.getModel())));
        assertFalse(properties.getApiKey().isBlank(),"GEMINI_API_KEY must be configured for explicit live test");
        var mapper=new ObjectMapper();
        var client=new GeminiClient(new GeminiConfig().geminiRestClient(properties),properties,mapper);
        var prompts=new com.woori.wooriduri.regist.service.PromptBuilder(mapper,properties);
        var input=(tools.jackson.databind.node.ObjectNode)mapper.readTree(
                prompts.build(AiFixtures.industry(),java.util.List.of(AiFixtures.law())));
        input.set("synthetic_protocol_reference_json",AiFixtures.json());
        var json=client.generate(input.toString(),new TemplateSchema(mapper)
                .forEvents(prompts.allowedEvents("ACCOMMODATION")));
        var validated=new com.woori.wooriduri.regist.service.AiResponseValidator(new TemplateSchema(mapper),properties)
                .validate(json,java.util.List.of(AiFixtures.law()),"ACCOMMODATION");
        assertFalse(validated.law_refs().isEmpty());
    }
}
