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
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/** DeepL API (v2). Needs the user's own API key; free keys end with ":fx" and hit api-free. */
public class DeepLTranslator implements TranslatorProvider{

    private static final String FREE_API_URL = "https://api-free.deepl.com/v2/translate";
    private static final String PRO_API_URL = "https://api-pro.deepl.com/v2/translate";
    private static final int RATE_LIMIT_MS = 200;

    private String apiKey;
    private final AtomicLong lastSend = new AtomicLong(0);

    public DeepLTranslator(String apiKey){
        setKey(apiKey);
    }

    public void setKey(String apiKey){
        this.apiKey = apiKey == null ? "" : apiKey;
    }

    @Override
    public String name(){
        return "deepl";
    }

    public boolean hasKey(){
        return !apiKey.isEmpty();
    }

    @Override
    public TranslateResult translate(String text, String source, String target){
        if(!hasKey()){
            Log.err("[Translator] DeepL: no API key configured; select Google or LibreTranslate instead.");
            return null;
        }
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
            String endpoint = apiKey.endsWith(":fx") ? FREE_API_URL : PRO_API_URL;
            StringBuilder form = new StringBuilder();
            form.append("auth_key=").append(URLEncoder.encode(apiKey, StandardCharsets.UTF_8));
            form.append("&text=").append(URLEncoder.encode(text, StandardCharsets.UTF_8));
            form.append("&target_lang=").append(target.toUpperCase(Locale.ROOT));
            if(!source.equalsIgnoreCase("auto")){
                form.append("&source_lang=").append(source.toUpperCase(Locale.ROOT));
            }
            HttpURLConnection con = (HttpURLConnection) new URL(endpoint).openConnection();
            con.setRequestMethod("POST");
            con.setConnectTimeout(5000);
            con.setReadTimeout(5000);
            con.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            con.setDoOutput(true);
            byte[] bytes = form.toString().getBytes(StandardCharsets.UTF_8);
            con.setFixedLengthStreamingMode(bytes.length);
            try(OutputStream os = con.getOutputStream()){
                os.write(bytes);
            }
            int code = con.getResponseCode();
            if(code < 200 || code >= 300){
                if(code == 403){
                    Log.err("[Translator] DeepL rejected the API key (HTTP 403). Check it in the settings.");
                }else{
                    Log.err("[Translator] DeepL error code: HTTP " + code);
                }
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
            JsonValue translations = root.get("translations");
            if(translations == null || translations.size == 0){
                return null;
            }
            JsonValue first = translations.child;
            String translation = first.getString("text", "");
            String detected = first.getString("detected_source_language", "");
            if(detected == null || detected.isEmpty()){
                detected = source.equalsIgnoreCase("auto") ? "" : source;
            }
            return new TranslateResult(translation, detected.toLowerCase(Locale.ROOT));
        }catch(IOException e){
            Log.err("[Translator] DeepL request failed: ", e);
            return null;
        }catch(Exception e){
            Log.err("[Translator] Could not parse DeepL response.", e);
            return null;
        }
    }
}