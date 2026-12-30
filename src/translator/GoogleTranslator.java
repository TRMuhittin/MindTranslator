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

    private static final String API_CHROME = "https://clients5.google.com/translate_a/t?client=dict-chrome-ex";
    private static final String API_GTX = "https://translate.googleapis.com/translate_a/single?client=gtx";
    private static final int RATE_LIMIT_MS = 1200;
    private static final int RETRY_WAIT_MS = 3000;

    private final AtomicLong lastSend = new AtomicLong(0);

    public GoogleTranslator(){
    }

    @Override
    public String name(){
        return "google";
    }

    /** Synchronously translates the given text, blocking the calling thread. Returns null if every endpoint fails. */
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
            //Rate-limited or transient failure; wait once and retry before giving up.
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
        String enc = URLEncoder.encode(text, StandardCharsets.UTF_8);
        String[] urls = {
            API_CHROME + "&sl=" + source + "&tl=" + target + "&q=" + enc,
            API_GTX + "&sl=" + source + "&tl=" + target + "&dt=t&q=" + enc
        };
        for(String url : urls){
            try{
                TranslateResult result = request(url);
                if(result != null){
                    if(!source.equalsIgnoreCase("auto")){
                        result.detectedLang = source.toLowerCase(Locale.ROOT);
                    }else if(!result.detectedLang.isEmpty() && result.detectedLang.contains("-")){
                        result.detectedLang = result.detectedLang.split("-")[0];
                    }
                    if(!result.detectedLang.isEmpty()){
                        result.detectedLang = result.detectedLang.toLowerCase(Locale.ROOT);
                    }
                    return result;
                }
            }catch(Exception e){
                Log.err("[Translator] Google request failed (" + url.split("\\?")[0] + "): ", e);
            }
        }
        return null;
    }

    private TranslateResult request(String url) throws Exception{
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        try{
            con.setRequestMethod("GET");
            con.setConnectTimeout(3000);
            con.setReadTimeout(3000);
            con.setRequestProperty("User-Agent", "Mozilla/5.0");
            int code = con.getResponseCode();
            if(code < 200 || code >= 300){
                Log.err("[Translator] Google translate error code: HTTP " + code + " from " + url.split("\\?")[0]);
                return null;
            }
            StringBuilder sb = new StringBuilder();
            try(BufferedReader r = new BufferedReader(new InputStreamReader(con.getInputStream(), StandardCharsets.UTF_8))){
                String line;
                while((line = r.readLine()) != null){
                    sb.append(line).append("\n");
                }
            }
            TranslateResult result = parse(sb.toString());
            if(result == null){
                Log.debug("[Translator] Google returned no translatable content (body: " + trim(sb.toString()) + ")");
            }
            return result;
        }finally{
            con.disconnect();
        }
    }

    private static String trim(String s){
        s = s == null ? "" : s.trim();
        return s.length() > 200 ? s.substring(0, 200) : s;
    }

    /** Parses both the dict-chrome-ex response ([[text, detected]...] or ["text"...]) and the gtx response ([[["text"...]...],null,"detected"]). */
    private TranslateResult parse(String json){
        try{
            JsonValue root = new JsonReader().parse(json);
            if(root == null){
                return null;
            }
            StringBuilder translation = new StringBuilder();
            String detected = "";
            JsonValue first = root.child;
            if(first == null){
                return null;
            }
            if(first.isArray() && first.child != null && first.child.isArray()){
                //gtx: first is a list of [translated, original, ...] segments
                for(JsonValue seg = first.child; seg != null; seg = seg.next){
                    if(seg.isArray() && seg.child != null && seg.child.isString()){
                        translation.append(seg.child.asString());
                    }
                }
                JsonValue after = first.next;
                if(after != null && after.next != null && after.next.isString()){
                    detected = after.next.asString();
                }
            }else if(first.isArray()){
                //dict-chrome-ex: one or more arrays holding [translated, detected?] pairs
                for(JsonValue group = root.child; group != null; group = group.next){
                    if(!group.isArray()){
                        continue;
                    }
                    JsonValue v = group.child;
                    while(v != null){
                        if(v.isString()){
                            translation.append(v.asString());
                            JsonValue next = v.next;
                            if(next != null && next.isString()){
                                if(detected.isEmpty()){
                                    detected = next.asString();
                                }
                                v = next.next;
                            }else{
                                v = null;
                            }
                        }else{
                            v = v.next;
                        }
                    }
                }
            }else if(first.isString()){
                //dict-chrome-ex flat: ["text", ...]
                for(JsonValue v = root.child; v != null; v = v.next){
                    if(v.isString()){
                        translation.append(v.asString());
                    }
                }
            }
            String translated = translation.toString();
            if(translated.trim().isEmpty()){
                return null;
            }
            return new TranslateResult(translated, detected);
        }catch(Exception e){
            Log.err("[Translator] Could not parse translation response.", e);
            return null;
        }
    }
}