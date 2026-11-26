/**
 * 담당자: kimsua
 * 날짜: 2026-11-26
 * 기능: 등록 기능의 GeminiClientTest 시나리오를 검증합니다.
 */
package com.woori.wooriduri.regist.ai;

import com.woori.wooriduri.regist.client.GeminiClient;
import com.woori.wooriduri.regist.config.GeminiProperties;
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

class GeminiClientTest {
    private MockRestServiceServer server;
    private GeminiClient client;
    private GeminiProperties properties;
    private final ObjectMapper mapper = new ObjectMapper();
    @BeforeEach void setup() {
        var builder=RestClient.builder().baseUrl("https://gemini.invalid/v1beta");
        server=MockRestServiceServer.bindTo(builder).build();
        properties=new GeminiProperties(); properties.setApiKey("test-key-never-real");
        client=new GeminiClient(builder.build(),properties,mapper);
    }
    @Test void sendsStructuredRequestAndExtractsJson() {
        server.expect(requestTo("https://gemini.invalid/v1beta/models/gemini-3.5-flash-lite:generateContent"))
                .andExpect(method(HttpMethod.POST)).andExpect(header("x-goog-api-key","test-key-never-real"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("responseJsonSchema")))
                .andRespond(withSuccess("{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":\"{\\\"ok\\\":true}\"}]}}]}",MediaType.APPLICATION_JSON));
        assertEquals("{\"ok\":true}",client.generate("test",mapper.createObjectNode())); server.verify();
    }
    @ParameterizedTest @ValueSource(ints={400,401,403,429,500,503})
    void mapsErrorsWithoutLeakingBody(int status) {
        server.expect(anything()).andRespond(withStatus(HttpStatus.valueOf(status)).body("SECRET upstream diagnostics"));
        var e=assertThrows(GenerationException.class,()->client.generate("test",mapper.createObjectNode()));
        assertFalse(e.toString().contains("SECRET")); assertNull(e.getCause()); server.verify();
    }
    @ParameterizedTest @ValueSource(strings={"", "not-json", "{}", "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}",
            "{\"candidates\":[{\"finishReason\":\"MAX_TOKENS\"}]}",
            "{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[]}}]}"})
    void rejectsAbnormalResponses(String response) {
        server.expect(anything()).andRespond(withSuccess(response,MediaType.APPLICATION_JSON));
        assertThrows(GenerationException.class,()->client.generate("test",mapper.createObjectNode())); server.verify();
    }
    @Test void timeoutIsSafe() {
        server.expect(anything()).andRespond(withException(new SocketTimeoutException("SECRET")));
        var e=assertThrows(GenerationException.class,()->client.generate("test",mapper.createObjectNode()));
        assertEquals("GEMINI_UNAVAILABLE",e.getCode()); assertNull(e.getCause());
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
