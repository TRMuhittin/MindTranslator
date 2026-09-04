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

public class GoogleTranslator implements TranslatorProvider{

    private static final String API_URL_CHROME = "https://clients5.google.com/translate_a/t?client=dict-chrome-ex";
    private static final int RATE_LIMIT_MS = 1200;
    private static final int RETRY_WAIT_MS = 3000;

    private final AtomicLong lastSend = new AtomicLong(0);

    public GoogleTranslator(){
    }

    @Override
    public String name(){
        return "google";
    }

    /** Synchronously translates the given text, blocking the calling thread. Returns null if the request fails. */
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
        TranslateResult result = fetch(text, source, target);
        if(result == null){
            //Rate-limited; wait once and retry before giving up.
            try{
                Thread.sleep(RETRY_WAIT_MS);
            }catch(InterruptedException e){
                Thread.currentThread().interrupt();
                return null;
            }
            lastSend.set(System.currentTimeMillis());
            return fetch(text, source, target);
        }
        return result;
    }

    private TranslateResult fetch(String text, String source, String target){
        try{
            String url = API_URL_CHROME + "&sl=" + source + "&tl=" + target + "&q="
                + URLEncoder.encode(text, StandardCharsets.UTF_8);
            HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
            con.setRequestMethod("GET");
            con.setConnectTimeout(3000);
            con.setReadTimeout(3000);
            con.setRequestProperty("User-Agent", "Mozilla/5.0");
            int code = con.getResponseCode();
            if(code < 200 || code >= 300){
                Log.err("[Translator] Google translate error code: HTTP " + code);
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
            TranslateResult result = parse(sb.toString());
            if(result != null){
                if(!source.equalsIgnoreCase("auto")){
                    result.detectedLang = source.toLowerCase(Locale.ROOT);
                }else if(!result.detectedLang.isEmpty() && result.detectedLang.contains("-")){
                    result.detectedLang = result.detectedLang.split("-")[0];
                }
                if(!result.detectedLang.isEmpty()){
                    result.detectedLang = result.detectedLang.toLowerCase(Locale.ROOT);
                }
            }
            return result;
        }catch(Exception e){
            Log.err("[Translator] Translation request failed: ", e);
            return null;
        }
    }

    /** Parses the dict-chrome-ex response: either [[translation, detected], ...] or a flat ["translation", ...]. */
    private TranslateResult parse(String json){
        try{
            JsonValue root = new JsonReader().parse(json);
            StringBuilder translation = new StringBuilder();
            String detected = "";
            JsonValue first = root.child;
            if(first != null && first.isArray()){
                for(JsonValue seg = first.child; seg != null; seg = seg.next){
                    JsonValue text = seg.child;
                    if(text == null){
                        continue;
                    }
                    translation.append(text.asString());
                    if(detected.isEmpty() && text.next != null && text.next.isString()){
                        detected = text.next.asString();
                    }
                }
            }else{
                for(JsonValue v = root.child; v != null; v = v.next){
                    translation.append(v.asString());
                }
            }
            if(translation.length() == 0){
                return null;
            }
            return new TranslateResult(translation.toString(), detected);
        }catch(Exception e){
            Log.err("[Translator] Could not parse translation response.", e);
            return null;
        }
    }
}