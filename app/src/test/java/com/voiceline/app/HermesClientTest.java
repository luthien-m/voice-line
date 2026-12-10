package com.voiceline.app;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class HermesClientTest {
    @Test public void acceptsServerRootOrApiBase() {
        assertEquals("https://agent.example/prefix/v1/responses", HermesClient.endpoint("https://agent.example/prefix/").toString());
        assertEquals("https://agent.example/v1/responses", HermesClient.endpoint("https://agent.example/v1").toString());
    }
    @Test public void rejectsCredentialBearingOrInsecureUrls() {
        for (String url : new String[]{"http://agent.example", "https://user@agent.example", "https://agent.example/?x=1", "https://agent.example/#x"}) {
            assertThrows(IllegalArgumentException.class, () -> HermesClient.endpoint(url));
        }
    }
    @Test public void sendsContinuationWithoutOverridingServerModel() throws Exception {
        JSONObject body = HermesClient.request("Hi", "resp_1");
        assertEquals("Hi", body.getString("input"));
        assertEquals("resp_1", body.getString("previous_response_id"));
        assertTrue(body.getBoolean("store"));
        assertFalse(body.has("model"));
        assertFalse(HermesClient.request("Hi", null).has("previous_response_id"));
    }
    @Test public void readsOnlyAssistantTextFromMixedOutput() throws Exception {
        var reply = HermesClient.reply("{\"id\":\"resp_2\",\"status\":\"completed\",\"output\":[{\"type\":\"function_call_output\",\"output\":\"private\"},{\"type\":\"message\",\"role\":\"assistant\",\"content\":[{\"type\":\"output_text\",\"text\":\"Hello\"}]}]}");
        assertEquals("Hello", reply.text);
        assertEquals("resp_2", reply.id);
    }
    @Test public void doesNotTreatFailedResponseAsSuccess() {
        assertThrows(java.io.IOException.class, () -> HermesClient.reply("{\"id\":\"resp_3\",\"status\":\"failed\",\"output\":[]}"));
    }
}
