package ru.logunov.bydsplit;

import okhttp3.*;
import org.json.*;
import java.io.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.BooleanSupplier;

/** Bounded tool loop. Model output can only enter the same closed grammar as local speech. */
final class VoiceAgent {
    interface Config { String url(); String model(); String token()throws Exception; boolean enabled(); }
    private final Config config;
    private final OkHttpClient http;
    private volatile Call pending;
    private final java.util.List<JSONObject> history=new java.util.ArrayList<>();
    VoiceAgent(Config config){this(config,new OkHttpClient.Builder().connectTimeout(15,TimeUnit.SECONDS).readTimeout(45,TimeUnit.SECONDS).callTimeout(60,TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build());}
    VoiceAgent(Config config,OkHttpClient http){this.config=config;this.http=http;}
    void cancel(){Call c=pending;if(c!=null)c.cancel();}
    void clearHistory(){history.clear();}
    String ask(String phrase,Function<VoiceCommands.Command,String> execute,BooleanSupplier active){
        if(!config.enabled())return "Команда не распознана. ИИ-агент выключен в настройках.";
        try {
            String key=config.token();if(key.isEmpty())return "Введите API-ключ в настройках помощника";
            JSONArray messages=new JSONArray();
            messages.put(new JSONObject().put("role","system").put("content","Ты голосовой помощник BYD Split. Отвечай кратко по-русски. Доступны только действия из execute_command. Для любой команды автомобилю, открытия экрана или получения показаний обязательно вызови инструмент и сообщи его фактический результат. Никогда не утверждай, что выполнил действие без успешного инструмента. У тебя нет доступа к поиску в интернете, погоде, маршрутам, диагностике и текущим данным машины без инструмента. Не придумывай показания. Окна, люк, шторка и задний багажник управляются точной локальной голосовой командой. Для них подскажи пример короткой команды. Если функция отсутствует, скажи об этом. В диалоге помни только переданную историю."));
            for(JSONObject h:history)messages.put(h);
            messages.put(new JSONObject().put("role","user").put("content",phrase));
            String[] commands={"включи климат","выключи климат","включи кондиционер","выключи кондиционер","включи автоклимат","выключи автоклимат","включи рециркуляцию","выключи рециркуляцию","включи обогрев лобового стекла","выключи обогрев лобового стекла","включи обогрев заднего стекла","выключи обогрев заднего стекла","включи подогрев руля","выключи подогрев руля","открой климат","открой сиденья","открой батарею","покажи поездки","открой настройки","покажи машину","открой музыку","открой сообщения","открой камеры","покажи датчики колес","открой сервисное положение дворников","поставь дворники в сервисное положение","верни дворники на место","какой заряд батареи","сколько бензина","какое напряжение аккумулятора"};
            JSONArray choices=new JSONArray(commands);
            for(int n=17;n<=33;n++)choices.put("поставь температуру на "+n);
            for(int n=1;n<=7;n++)choices.put("поставь вентилятор на "+n);
            for(String type:new String[]{"подогрев","вентиляцию"})for(String seat:new String[]{"водителя","пассажира"}){
                choices.put("выключи "+type+" "+seat);for(int n=1;n<=2;n++)choices.put("включи "+type+" "+seat+" на "+n);
            }
            JSONObject params=new JSONObject().put("type","object").put("properties",new JSONObject().put("phrase",new JSONObject().put("type","string").put("enum",choices))).put("required",new JSONArray().put("phrase")).put("additionalProperties",false);
            JSONArray tools=new JSONArray().put(new JSONObject().put("type","function").put("function",new JSONObject().put("name","execute_command").put("description","Выполнить одну доступную команду или прочитать показание. Используй точную фразу из списка.").put("parameters",params)));
            for(int turn=0;turn<4&&active.getAsBoolean();turn++){
                JSONObject payload=new JSONObject().put("model",config.model()).put("messages",messages).put("tools",tools).put("parallel_tool_calls",false).put("max_tokens",500);
                if("api.deepseek.com".equals(HttpUrl.get(config.url()).host()))payload.put("thinking",new JSONObject().put("type","disabled"));
                pending=http.newCall(new Request.Builder().url(config.url()).header("Authorization","Bearer "+key).post(RequestBody.create(payload.toString(),MediaType.get("application/json"))).build());
                JSONObject response;
                try(Response r=pending.execute()){
                    if(!r.isSuccessful())return "ИИ-сервис вернул HTTP "+r.code()+". Проверьте подключение, модель и баланс.";
                    if(r.body()==null)throw new IOException();
                    ByteArrayOutputStream bytes=new ByteArrayOutputStream();InputStream in=r.body().byteStream();byte[] b=new byte[4096];int n;
                    while((n=in.read(b))!=-1){if(bytes.size()+n>256*1024)throw new IOException();bytes.write(b,0,n);}
                    response=new JSONObject(bytes.toString("UTF-8"));
                }finally{pending=null;}
                if(!active.getAsBoolean())return "Отменено";
                JSONObject message=response.getJSONArray("choices").getJSONObject(0).getJSONObject("message");
                JSONArray calls=message.optJSONArray("tool_calls");
                if(calls==null||calls.length()==0){
                    String answer=message.optString("content","");if(answer.isEmpty()||answer.equals("null"))return "ИИ-сервис вернул пустой ответ";
                    if(answer.length()>4000)answer=answer.substring(0,4000);
                    // Store the successful turn including tool results, so follow-up questions see real outcomes.
                    history.clear();for(int i=1;i<messages.length();i++)history.add(messages.getJSONObject(i));
                    history.add(new JSONObject().put("role","assistant").put("content",answer));
                    if(history.size()>24)history.clear();
                    return answer;
                }
                if(calls.length()!=1)return "Агент запросил несколько действий сразу. Назовите одну команду.";
                JSONObject call=calls.getJSONObject(0),f=call.getJSONObject("function");
                VoiceCommands.Command command=f.optString("name").equals("execute_command")?VoiceCommands.parse(new JSONObject(f.getString("arguments")).optString("phrase")):null;
                if(command==null||command.action==VoiceCommands.Action.BODY)return "Агент запросил недоступную команду";
                String result=active.getAsBoolean()?execute.apply(command):"Отменено";
                messages.put(message);messages.put(new JSONObject().put("role","tool").put("tool_call_id",call.getString("id")).put("content",result));
            }
            return active.getAsBoolean()?"Достигнут предел действий. Повторите запрос одной командой.":"Отменено";
        }catch(Exception e){return "ИИ-сервис недоступен. Проверьте интернет и настройки подключения.";}
    }
}
