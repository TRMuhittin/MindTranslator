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
                Log.err("[Translator] Google returned no translatable content (body: " + trim(sb.toString()) + ")");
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
            StringBuilder translation = new StringBuilder();
            String detected = "";
            boolean got = false;
            JsonValue first = root.child;
            if(first == null){
                return null;
            }
            if(first.isArray()){
                JsonValue inner = first.child;
                if(inner != null && inner.isArray()){
                    //gtx: first is a list of [translated, original, ...] segments
                    for(JsonValue seg = first.child; seg != null; seg = seg.next){
                        JsonValue t = seg.child;
                        if(t != null){
                            translation.append(t.asString());
                            got = true;
                        }
                    }
                    JsonValue d = root.child.next != null && root.child.next.next != null ? root.child.next.next : null;
                    if(d != null && d.isString()){
                        detected = d.asString();
                    }
                }else{
                    //dict-chrome-ex pairs: [["text", "detected"], ...]
                    for(JsonValue seg = first.child; seg != null; seg = seg.next.next){
                        if(seg.isString()){
                            translation.append(seg.asString());
                            got = true;
                            if(detected.isEmpty() && seg.next != null && seg.next.isString()){
                                detected = seg.next.asString();
                            }
                        }
                    }
                }
            }else{
                //dict-chrome-ex flat: ["text", ...]
                for(JsonValue v = root.child; v != null; v = v.next){
                    if(v.isString()){
                        translation.append(v.asString());
                        got = true;
                    }
                }
            }
            if(!got){
                return null;
            }
            return new TranslateResult(translation.toString(), detected);
        }catch(Exception e){
            Log.err("[Translator] Could not parse translation response.", e);
            return null;
        }
    }
}