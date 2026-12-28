package translator;

import arc.util.Log;
import com.cybozu.labs.langdetect.Detector;
import com.cybozu.labs.langdetect.DetectorFactory;
import com.cybozu.labs.langdetect.Language;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Offline language detection for the supported languages, backed by the small
 * pure-Java langdetect library. Profiles are loaded lazily (and can be warmed up
 * on a background thread); only the 26 languages MindTranslator supports are loaded.
 */
public final class LanguageDetector{

    /** langdetect profile names; Chinese is mapped to the mod's "zh" code. */
    private static final String[] PROFILE_NAMES = {
        "tr", "en", "ru", "de", "fr", "es", "it", "pt", "nl", "pl", "uk", "el", "ar",
        "zh-cn", "ja", "ko", "hi", "sv", "cs", "fi", "no", "id", "th", "ro", "bg", "vi"
    };

    /** Very short chat messages are too ambiguous; let the provider detect those instead. */
    private static final int MIN_TEXT_LENGTH = 10;
    private static final double MIN_CONFIDENCE = 0.80;

    private static volatile boolean started;
    private static volatile boolean ready;
    private static volatile boolean failed;

    private LanguageDetector(){
    }

    public static final class Detection{
        public final String lang;
        public final double confidence;
        public final boolean reliable;

        Detection(String lang, double confidence, boolean reliable){
            this.lang = lang;
            this.confidence = confidence;
            this.reliable = reliable;
        }
    }

    /** Starts loading profiles in the background so the first chat message is not delayed. */
    public static void warmUpAsync(){
        if(started){
            return;
        }
        started = true;
        Thread thread = new Thread(LanguageDetector::ensureLoaded, "MindTranslator-LanguageDetector");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * Detects a supported language locally. Returns null when detection is unavailable
     * or the text has no usable features. Check {@link Detection#reliable} before using
     * the result to skip a translation or override provider detection.
     */
    public static Detection detect(String text){
        if(text == null){
            return null;
        }
        String trimmed = text.trim();
        if(trimmed.isEmpty()){
            return null;
        }
        ensureLoaded();
        if(failed){
            return null;
        }
        try{
            Detector detector = DetectorFactory.create(0.5);
            detector.setMaxTextLength(200);
            detector.append(trimmed);
            ArrayList<Language> probabilities = detector.getProbabilities();
            if(probabilities.isEmpty()){
                return null;
            }
            Language top = probabilities.get(0);
            String mapped = mapCode(top.lang);
            if(mapped == null){
                return null;
            }
            boolean reliable = top.prob >= MIN_CONFIDENCE && trimmed.length() >= MIN_TEXT_LENGTH;
            return new Detection(mapped, top.prob, reliable);
        }catch(Exception e){
            Log.debug("[Translator] Local language detection skipped: " + e.getMessage());
            return null;
        }
    }

    private static synchronized void ensureLoaded(){
        if(ready || failed){
            return;
        }
        try{
            List<String> profiles = new ArrayList<>(PROFILE_NAMES.length);
            ClassLoader loader = LanguageDetector.class.getClassLoader();
            for(String name : PROFILE_NAMES){
                try(InputStream in = loader.getResourceAsStream("profiles/" + name)){
                    if(in == null){
                        throw new IllegalStateException("Missing language profile: " + name);
                    }
                    profiles.add(readUtf8(in));
                }
            }
            DetectorFactory.loadProfile(profiles);
            DetectorFactory.setSeed(0);
            ready = true;
            Log.info("[Translator] Offline language detector loaded (" + profiles.size() + " languages).");
        }catch(Throwable t){
            failed = true;
            Log.err("[Translator] Offline language detector unavailable; provider detection will be used.", t);
        }
    }

    private static String mapCode(String lang){
        if(lang == null){
            return null;
        }
        String code = lang.toLowerCase(Locale.ROOT);
        if(code.equals("zh-cn") || code.equals("zh-tw")){
            return "zh";
        }
        for(String supported : PROFILE_NAMES){
            if(supported.equals(code)){
                return code;
            }
        }
        return null;
    }

    private static String readUtf8(InputStream in) throws Exception{
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while((read = in.read(buffer)) != -1){
            out.write(buffer, 0, read);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
