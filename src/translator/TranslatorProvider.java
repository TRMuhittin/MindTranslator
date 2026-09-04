package translator;

/** A chat-translation backend. Implementations own their HTTP call, throttling and error logging. */
public interface TranslatorProvider{

    String name();

    /** Synchronously translates the given text, blocking the calling thread. Returns null if the request fails. */
    TranslateResult translate(String text, String source, String target);
}