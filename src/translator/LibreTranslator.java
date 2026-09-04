package translator;

import arc.util.Log;
import arc.util.serialization.JsonReader;
import arc.util.serialization.JsonValue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/** LibreTranslate — keyless by default; works on the public instance or a self-hosted URL. */
public class LibreTranslator implements TranslatorProvider{

    private static final String DEFAULT_API_URL = "https://libretranslate.com/translate";
    private static final int RATE_LIMIT_MS = 300;

    private String apiUrl;
    private String apiKey;
    private final AtomicLong lastSend = new AtomicLong(0);

    public LibreTranslator(String apiUrl, String apiKey){
        configure(apiUrl, apiKey);
    }

    public void configure(String apiUrl, String apiKey){
        this.apiUrl = apiUrl == null || apiUrl.isBlank() ? DEFAULT_API_URL : apiUrl;
        this.apiKey = apiKey == null ? "" : apiKey;
    }

    @Override
    public String name(){
        return "libre";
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
            String body = "{\"q\":\"" + jsonEscape(text) + "\",\"source\":\"" + source
                + "\",\"target\":\"" + target + "\",\"format\":\"text\""
                + (apiKey.isEmpty() ? "" : ",\"api_key\":\"" + apiKey + "\"") + "}";
            HttpURLConnection con = (HttpURLConnection) new URL(apiUrl).openConnection();
            con.setRequestMethod("POST");
            con.setConnectTimeout(5000);
            con.setReadTimeout(5000);
            con.setRequestProperty("Content-Type", "application/json");
            con.setDoOutput(true);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            con.setFixedLengthStreamingMode(bytes.length);
            try(OutputStream os = con.getOutputStream()){
                os.write(bytes);
            }
            int code = con.getResponseCode();
            if(code < 200 || code >= 300){
                Log.err("[Translator] LibreTranslate error code: HTTP " + code);
                con.disconnect();
                return null;
            }
            StringBuilder sb = new StringBuilder();
            try(BufferedReader r = new BufferedReader(new InputStreamReader(con.getInputStream(), StandardCharsets.UTF_8))){
                String line;
                while((line = r.readLine()) != null){
                    sb.append(line).append("\n");
                }
            }
            con.disconnect();
            JsonValue root = new JsonReader().parse(sb.toString());
            String translation = root.getString("translatedText", "");
            String detected = root.getString("detectedLanguage", "");
            if(detected == null || detected.isEmpty()){
                detected = source.equalsIgnoreCase("auto") ? "" : source;
            }
            return new TranslateResult(translation, detected.toLowerCase(Locale.ROOT));
        }catch(IOException e){
            Log.err("[Translator] LibreTranslate request failed: ", e);
            return null;
        }catch(Exception e){
            Log.err("[Translator] Could not parse LibreTranslate response.", e);
            return null;
        }
    }

    private static String jsonEscape(String text){
        StringBuilder sb = new StringBuilder(text.length());
        for(int i = 0; i < text.length(); i++){
            char c = text.charAt(i);
            switch(c){
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if(c < 0x20){
                        sb.append(String.format("\\u%04x", (int) c));
                    }else{
                        sb.append(c);
                    }
            }
        }
        return sb.toString();
    }
}