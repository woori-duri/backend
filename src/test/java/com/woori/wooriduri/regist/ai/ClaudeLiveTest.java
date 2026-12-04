/**
 * 담당자: 김수아
 * 날짜: 2026-11-29
 * 기능: 실제 Claude 연결과 계약 근거가 없는 초안의 미확정 응답을 DB 저장 없이 검증합니다.
 */
package com.woori.wooriduri.regist.ai;

import com.woori.wooriduri.regist.client.ClaudeClient;
import com.woori.wooriduri.regist.config.*;
import com.woori.wooriduri.regist.service.TemplateSchema;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.Properties;
import static org.junit.jupiter.api.Assertions.*;

@org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "regist.claude.live", matches = "true")
@Tag("claude-live")
class ClaudeLiveTest {
    @Test void receivesStructuredJsonWithoutDatabase() throws Exception {
        Properties env = new Properties();
        if (Files.exists(Path.of(".env"))) try (var reader=Files.newBufferedReader(Path.of(".env"))) { env.load(reader); }
        var properties=new ClaudeProperties();
        properties.setApiKey(System.getenv().getOrDefault("ANTHROPIC_API_KEY",env.getProperty("ANTHROPIC_API_KEY","")));
        properties.setModel(System.getenv().getOrDefault("CLAUDE_MODEL",env.getProperty("CLAUDE_MODEL",properties.getModel())));
        assertFalse(properties.getApiKey().isBlank(),"ANTHROPIC_API_KEY must be configured for explicit live test");
        var mapper=new ObjectMapper();
        var schema=mapper.readTree("{\"type\":\"object\",\"properties\":{\"ok\":{\"type\":\"boolean\"}},\"required\":[\"ok\"],\"additionalProperties\":false}");
        var client=new ClaudeClient(new ClaudeConfig().claudeRestClient(properties),properties,mapper);
        var result=mapper.readTree(client.generate("API transport smoke test only. No legal or template generation. Return {\"ok\":true} using the provided schema.",schema));
        assertTrue(result.path("ok").asBoolean());
    }
    /**
     * 담당자: 김수아
     * 날짜: 2026-11-29
     * 기능: 가상 참고 자료만 제공했을 때 Claude가 수수료와 지급일 등을 창작하지 않는지 검증합니다.
     */
    @Test void returnsPendingTemplateWithoutContractFactsOrSaving() throws Exception {
        Properties env = new Properties();
        if (Files.exists(Path.of(".env"))) try (var reader=Files.newBufferedReader(Path.of(".env"))) { env.load(reader); }
        var properties=new ClaudeProperties();
        properties.setApiKey(System.getenv().getOrDefault("ANTHROPIC_API_KEY",env.getProperty("ANTHROPIC_API_KEY","")));
        properties.setModel(System.getenv().getOrDefault("CLAUDE_MODEL",env.getProperty("CLAUDE_MODEL",properties.getModel())));
        assertFalse(properties.getApiKey().isBlank(),"ANTHROPIC_API_KEY must be configured for explicit live test");
        var mapper=new ObjectMapper();
        var client=new ClaudeClient(new ClaudeConfig().claudeRestClient(properties),properties,mapper);
        var prompts=new com.woori.wooriduri.regist.service.PromptBuilder(mapper,properties);
        var input=(tools.jackson.databind.node.ObjectNode)mapper.readTree(
                prompts.build(AiFixtures.industry(),java.util.List.of(AiFixtures.law())));
        var json=client.generate(input.toString(),new TemplateSchema(mapper)
                .forEvents(prompts.allowedEvents("ACCOMMODATION")));
        var validated=new com.woori.wooriduri.regist.service.AiResponseValidator(new TemplateSchema(mapper),properties)
                .validate(json,java.util.List.of(AiFixtures.law()),"ACCOMMODATION");
        assertTrue(validated.recipients().get("selected").isEmpty());
        assertTrue(validated.fee_policy().get("rate").isNull());
        assertTrue(validated.confirm_rule().get("event").isNull());
        assertTrue(validated.settlement_cycle().get("payout_days").isNull());
        assertTrue(validated.refund_policy().get("refund_deadline_days").isNull());
        assertTrue(validated.refund_policy().get("groups").isEmpty());
        assertTrue(validated.law_refs().isEmpty());
    }
}

