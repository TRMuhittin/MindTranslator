package translator;

import arc.util.Log;
import arc.util.serialization.JsonReader;
import arc.util.serialization.JsonValue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/** MyMemory — keyless, free, anonymous quota (~5000 chars/day). Reliable fallback. */
public class MyMemoryTranslator implements TranslatorProvider{

    private static final String API_URL = "https://api.mymemory.translated.net/get";
    private static final int RATE_LIMIT_MS = 1000;

    private final AtomicLong lastSend = new AtomicLong(0);

    public MyMemoryTranslator(){
    }

    @Override
    public String name(){
        return "mymemory";
    }

    @Override
    public TranslateResult translate(String text, String source, String target){
        long wait = lastSend.get() - System.currentTimeMillis() + RATE_LIMIT_MS;
        if(wait > 0){
            try{
                Thread.sleep(wait);
            }catch(InterruptedException e){
                Thread.currentThread().interrupt();
                return null;
            }
        }
        lastSend.set(System.currentTimeMillis());
        return fetch(text, source, target);
    }

    private TranslateResult fetch(String text, String source, String target){
        try{
            String from = source.equalsIgnoreCase("auto") ? "autodetect" : source;
            String url = API_URL + "?q=" + URLEncoder.encode(text, StandardCharsets.UTF_8)
                + "&langpair=" + URLEncoder.encode(from + "|" + target, StandardCharsets.UTF_8);
            HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
            try{
                con.setRequestMethod("GET");
                con.setConnectTimeout(6000);
                con.setReadTimeout(6000);
                con.setRequestProperty("User-Agent", "Mozilla/5.0");
                int code = con.getResponseCode();
                if(code < 200 || code >= 300){
                    Log.err("[Translator] MyMemory error code: HTTP " + code);
                    return null;
                }
                StringBuilder sb = new StringBuilder();
                try(BufferedReader r = new BufferedReader(new InputStreamReader(con.getInputStream(), StandardCharsets.UTF_8))){
                    String line;
                    while((line = r.readLine()) != null){
                        sb.append(line).append("\n");
                    }
                }
                JsonValue root = new JsonReader().parse(sb.toString());
                int status = root.getInt("responseStatus", -1);
                if(status != 200){
                    Log.err("[Translator] MyMemory responseStatus: " + status);
                    return null;
                }
                boolean quotaFinished = root.getBoolean("quotaFinished", false);
                if(quotaFinished){
                    Log.err("[Translator] MyMemory daily anonymous quota reached; try DeepL/LibreTranslate later.");
                    return null;
                }
                JsonValue data = root.get("responseData");
                if(data == null){
                    return null;
                }
                String translation = data.getString("translatedText", "");
                String detected = data.getString("detectedLanguage", "");
                if(detected == null || detected.isEmpty()){
                    detected = source.equalsIgnoreCase("auto") ? "" : source;
                }
                if(detected.length() > 2){
                    detected = detected.substring(0, 2);
                }
                return new TranslateResult(translation, detected.toLowerCase(Locale.ROOT));
            }finally{
                con.disconnect();
            }
        }catch(Exception e){
            Log.err("[Translator] MyMemory request failed: ", e);
            return null;
        }
    }
}