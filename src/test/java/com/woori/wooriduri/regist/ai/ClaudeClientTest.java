/**
 * 담당자: 김수아
 * 날짜: 2026-11-26
 * 기능: 등록 기능의 ClaudeClientTest 시나리오를 검증합니다.
 */
package com.woori.wooriduri.regist.ai;

import com.woori.wooriduri.regist.client.ClaudeClient;
import com.woori.wooriduri.regist.config.ClaudeProperties;
import com.woori.wooriduri.regist.exception.GenerationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.*;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;
import java.net.SocketTimeoutException;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class ClaudeClientTest {
    private MockRestServiceServer server;
    private ClaudeClient client;
    private ClaudeProperties properties;
    private final ObjectMapper mapper = new ObjectMapper();
    @BeforeEach void setup() {
        var builder=RestClient.builder().baseUrl("https://claude.invalid");
        server=MockRestServiceServer.bindTo(builder).build();
        properties=new ClaudeProperties(); properties.setApiKey("test-key-never-real");
        client=new ClaudeClient(builder.build(),properties,mapper);
    }
    @Test void sendsPromptSchemaWithoutGrammarAndExtractsJson() {
        server.expect(requestTo("https://claude.invalid/v1/messages"))
                .andExpect(method(HttpMethod.POST)).andExpect(header("x-api-key","test-key-never-real"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("output_format")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("output_schema"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("output_config"))))
                .andRespond(withSuccess("{\"stop_reason\":\"end_turn\",\"content\":[{\"type\":\"text\",\"text\":\"{\\\"ok\\\":true}\"}]}",MediaType.APPLICATION_JSON));
        assertEquals("{\"ok\":true}",client.generate("test",mapper.createObjectNode())); server.verify();
    }
    @ParameterizedTest @ValueSource(ints={400,401,403,429,500,503})
    void mapsErrorsWithoutLeakingBody(int status) {
        server.expect(anything()).andRespond(withStatus(HttpStatus.valueOf(status)).body("SECRET upstream diagnostics"));
        var e=assertThrows(GenerationException.class,()->client.generate("test",mapper.createObjectNode()));
        assertFalse(e.toString().contains("SECRET")); assertNull(e.getCause()); server.verify();
    }
    @Test void acceptsCompleteJsonAtTokenLimit() {
        server.expect(anything()).andRespond(withSuccess(
                "{\"stop_reason\":\"max_tokens\",\"usage\":{\"output_tokens\":100},\"content\":[{\"type\":\"text\",\"text\":\"{\\\"ok\\\":true}\"}]}",
                MediaType.APPLICATION_JSON));
        assertEquals("{\"ok\":true}", client.generate("test", mapper.createObjectNode()));
        server.verify();
    }
    @Test void acceptsCompleteJsonRegardlessOfStopReason() {
        server.expect(anything()).andRespond(withSuccess(
                "{\"stop_reason\":\"pause_turn\",\"content\":[{\"type\":\"text\",\"text\":\"{\\\"ok\\\":true}\"}]}",
                MediaType.APPLICATION_JSON));
        assertEquals("{\"ok\":true}", client.generate("test", mapper.createObjectNode()));
        server.verify();
    }
    @ParameterizedTest @ValueSource(strings={"", "not-json", "{}",
            "{\"stop_reason\":\"max_tokens\",\"content\":[]}",
            "{\"stop_reason\":\"end_turn\",\"content\":[]}"})
    void rejectsAbnormalResponses(String response) {
        server.expect(anything()).andRespond(withSuccess(response,MediaType.APPLICATION_JSON));
        assertThrows(GenerationException.class,()->client.generate("test",mapper.createObjectNode())); server.verify();
    }
    @Test void timeoutIsSafe() {
        server.expect(anything()).andRespond(withException(new SocketTimeoutException("SECRET")));
        var e=assertThrows(GenerationException.class,()->client.generate("test",mapper.createObjectNode()));
        assertEquals("CLAUDE_UNAVAILABLE",e.getCode()); assertNull(e.getCause());
    }
    @Test void emptyKeyDoesNotCallNetwork() {
        properties.setApiKey("");
        assertThrows(GenerationException.class,()->client.generate("test",mapper.createObjectNode())); server.verify();
    }
    @Test void rejectsOversizedBody() {
        properties.setMaxResponseBytes(5); server.expect(anything()).andRespond(withSuccess("123456",MediaType.APPLICATION_JSON));
        assertThrows(GenerationException.class,()->client.generate("test",mapper.createObjectNode()));
    }
}

