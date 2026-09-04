package translator;

/** Result of a translation request, language-agnostic so every provider can return it. */
public class TranslateResult{
    public final String translation;
    public String detectedLang;

    public TranslateResult(String translation, String detectedLang){
        this.translation = translation;
        this.detectedLang = detectedLang;
    }
}