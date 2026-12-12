package ru.logunov.bydsplit;

import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.*;
import org.json.*;
import org.junit.Test;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class VoiceAgentTest {
    private VoiceAgent agent(MockWebServer server){return new VoiceAgent(new VoiceAgent.Config(){
        public String url(){return server.url("/chat/completions").toString();}
        public String model(){return "test-model";}
        public String token(){return "test-secret";}
        public boolean enabled(){return true;}
    },new OkHttpClient());}
    private String response(JSONObject message)throws Exception{return new JSONObject().put("choices",new JSONArray().put(new JSONObject().put("message",message))).toString();}
    private JSONObject tool(String phrase)throws Exception{return new JSONObject().put("role","assistant").put("tool_calls",new JSONArray().put(new JSONObject().put("id","call1").put("type","function").put("function",new JSONObject().put("name","execute_command").put("arguments",new JSONObject().put("phrase",phrase).toString()))));}
    @Test public void toolResultReturnsToModel()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(new MockResponse().setBody(response(tool("какой заряд батареи"))));
            server.enqueue(new MockResponse().setBody(response(new JSONObject().put("content","Заряд 42 процента"))));
            AtomicInteger calls=new AtomicInteger();
            assertEquals("Заряд 42 процента",agent(server).ask("Сколько осталось?",c->{calls.incrementAndGet();assertEquals(VoiceCommands.Action.SOC,c.action);return "Заряд 42 процента";},()->true));
            assertEquals(1,calls.get());server.takeRequest();
            JSONObject body=new JSONObject(server.takeRequest().getBody().readUtf8());
            assertTrue(body.getJSONArray("messages").toString().contains("Заряд 42 процента"));
            assertFalse(body.toString().contains("test-secret"));
        }
    }
    @Test public void unsupportedToolNeverExecutes()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            server.enqueue(new MockResponse().setBody(response(tool("открой багажник"))));
            assertTrue(agent(server).ask("Открой багажник",c->{fail("Must not execute");return "";},()->true).contains("недоступную"));
        }
    }
    @Test public void cancellationAndHttpErrorsDoNotExecute()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            assertEquals("Отменено",agent(server).ask("запрос",c->{fail();return "";},()->false));
            assertEquals(0,server.getRequestCount());
            server.enqueue(new MockResponse().setResponseCode(401).setBody("test-secret"));
            String answer=agent(server).ask("запрос",c->{fail();return "";},()->true);
            assertTrue(answer.contains("401"));assertFalse(answer.contains("test-secret"));
        }
    }
    @Test public void multipleToolCallsNeverPartiallyExecute()throws Exception{
        try(MockWebServer server=new MockWebServer()){
            JSONObject m=tool("включи климат");m.getJSONArray("tool_calls").put(tool("выключи климат").getJSONArray("tool_calls").get(0));
            server.enqueue(new MockResponse().setBody(response(m)));
            assertTrue(agent(server).ask("запрос",c->{fail();return "";},()->true).contains("несколько"));
        }
    }
}
