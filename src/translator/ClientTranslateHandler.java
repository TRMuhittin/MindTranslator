package translator;

import arc.Core;
import arc.Events;
import arc.scene.Group;
import arc.scene.ui.TextField;
import arc.util.Log;
import arc.util.io.ByteBufferOutput;
import arc.util.io.Writes;
import mindustry.Vars;
import mindustry.core.NetClient;
import mindustry.game.EventType;
import mindustry.gen.Call;
import mindustry.gen.SendChatMessageCallPacket;
import mindustry.gen.SendMessageCallPacket2;
import mindustry.input.Binding;
import mindustry.net.Net;
import mindustry.net.NetConnection;
import mindustry.ui.fragments.ChatFragment;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Client-side chat interception.
 *
 * Behaviour when joining servers that do NOT run TranslatorMod:
 *  - outgoing chat (SendChatMessageCallPacket) is translated before it is sent;
 *  - incoming player chat (SendMessageCallPacket2) is translated before display.
 *
 * Incoming messages that already carry the TR\u2192EN style tag are parsed: if the
 * tag's target matches the local player's target they are shown as-is, otherwise
 * the original text is extracted and re-translated into the local player's
 * language. The original message is always kept on screen, followed by the
 * translation in parentheses.
 */
public class ClientTranslateHandler{

    private static final int MAX_PENDING = 16;

    /** "[XX[]\u2192[YY[] original" as broadcast by modded servers and modded clients. */
    private static final Pattern SERVER_TAGGED = Pattern.compile("^(\\[[^\\]]*\\])?([A-Za-z]{2,4})\\[\\]\u2192\\[([A-Za-z]{2,4})\\[\\] (.*)$");
    /** "original[gray] (translation)[]" without a language tag. */
    private static final Pattern TRANSLATED_SUFFIX = Pattern.compile("^(.*?)(\\[gray\\]\\s*\\(.*?\\)\\[\\])$");
    /** "original (translation)" tail without any styling codes. */
    private static final Pattern PAREN_TAIL = Pattern.compile("^(.*?) \\([^()]*\\)$");
    /** Existing translation suffix (and optional suffix marker) still attached to the displayed message after the original region. */
    private static final Pattern TRANSLATION_TAIL = Pattern.compile("^(?:\\[#[0-9A-Fa-f]{6}\\]\\[gray\\]|\\[gray\\])\\s*\\([^\\n]*?\\)\\[\\](?:\\s*\\[#?[0-9A-Fa-f]{6}\\]\\.\\[#?[0-9A-Fa-f]{8}\\]\\.)?");
    /** Tag prefix of an already-translated chat message. */
    private static final Pattern TAGGED = Pattern.compile("^(\\[[^\\]]*\\])?[A-Za-z]{2,4}\\[\\]\u2192\\[[A-Za-z]{2,4}\\[\\]");

    private static ClientTranslateHandler handler;

    private final TranslatorPlugin mod;
    private final TranslatingNet netProxy;
    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private final java.util.List<Runnable> pending = new java.util.ArrayList<>();
    private static final long FAILURE_COOLDOWN_MS = 30_000L;
    private static final long PROVIDER_COOLDOWN_MS = 30_000L;
    private volatile long translatorDownUntil;
    private final java.util.Map<String, Long> providerDownUntil = new java.util.concurrent.ConcurrentHashMap<>();
    private boolean running;

    private ClientTranslateHandler(TranslatorPlugin mod, TranslatingNet netProxy){
        this.mod = mod;
        this.netProxy = netProxy;
    }

    public static void install(TranslatorPlugin mod){
        if(Vars.headless || Vars.net instanceof TranslatingNet || handler != null){
            return;
        }
        Net original = Vars.net;
        TranslatingNet proxy = new TranslatingNet(original);
        handler = new ClientTranslateHandler(mod, proxy);
        Vars.net = proxy;
        installMobileChatHook(handler);
        Events.run(EventType.Trigger.update, handler::updateHostChatInput);
        Log.info("[Translator] Client chat interception installed.");
    }

    /**
     * Replaces the chat fragment with a subclass that wraps the native text-input dialog used by
     * mobile chat when hosting. Core.input is deliberately left untouched because Android's
     * renderer casts it to its concrete AndroidInput class every frame.
     */
    private static void installMobileChatHook(ClientTranslateHandler handler){
        if(!Vars.mobile || Vars.ui == null || Vars.ui.chatfrag == null
            || Vars.ui.chatfrag instanceof TranslatingChatFragment){
            return;
        }
        ChatFragment old = Vars.ui.chatfrag;
        TranslatingChatFragment replacement = new TranslatingChatFragment(handler);
        Group parent = old.parent;
        if(parent != null){
            int index = parent.getChildren().indexOf(old, true);
            old.remove();
            if(index >= 0 && index <= parent.getChildren().size){
                parent.addChildAt(index, replacement);
            }else{
                parent.addChild(replacement);
            }
        }else{
            replacement.build(Vars.ui.hudGroup);
        }
        Vars.ui.chatfrag = replacement;
        Log.info("[Translator] Mobile chat input hook installed.");
    }

    boolean tryMobileHostChat(String text){
        if(Vars.net == null || !Vars.net.server() || Vars.ui == null || Vars.ui.chatfrag == null){
            return false;
        }
        if(!mod.config.enabled || mod.config.serverTranslates){
            return false;
        }
        String message = text == null ? "" : text.trim();
        String raw = TranslatorPlugin.clean(message);
        String target = mod.config.target;
        String source = mod.config.source == null ? "auto" : mod.config.source;
        if(raw.isEmpty() || target == null || target.equalsIgnoreCase("off") || raw.startsWith("/")
            || raw.length() < mod.config.minLength || alreadyTagged(message)
            || source.equalsIgnoreCase(target) || translatorDown()){
            return false;
        }
        try{
            Vars.ui.chatfrag.hide();
            if(Core.input != null){
                Core.input.setOnscreenKeyboardVisible(false);
            }
        }catch(Throwable ignored){
        }
        Log.debug("[Translator] Host send translating: " + raw + " -> " + target);
        enqueue(new HostSendTask(message, raw));
        return true;
    }

    static void onSend(SendChatMessageCallPacket packet, boolean reliable){
        if(handler == null){
            return;
        }
        if(!handler.mod.config.enabled || handler.mod.config.serverTranslates){
            handler.sendRaw(packet, reliable);
            return;
        }
        handler.enqueue(handler.new SendTask(packet, reliable));
    }

    static void onReceive(SendMessageCallPacket2 packet){
        if(handler == null){
            deliverRaw(packet);
            return;
        }
        if(!handler.mod.config.enabled || handler.mod.config.serverTranslates){
            handler.deliver(packet);
            return;
        }
        handler.onMessage(packet);
    }

    /**
     * Re-translates a chat message received by a host (server + client in one process)
     * before vanilla displays and broadcasts it. Returns true when delivery was deferred.
     */
    static boolean onServerChat(NetConnection connection, SendChatMessageCallPacket packet, Runnable deliver){
        if(handler == null || packet == null){
            return false;
        }
        return handler.handleServerChat(connection, packet, deliver);
    }

    /** Delivers an incoming message directly, without translation, as a fallback when interception fails. */
    static void deliverRaw(SendMessageCallPacket2 packet){
        if(packet == null){
            return;
        }
        final String message = packet.message;
        final String unformatted = packet.unformatted;
        final mindustry.gen.Player sender = packet.playersender;
        Core.app.post(() -> {
            try{
                NetClient.sendMessage(message, unformatted, sender);
            }catch(Throwable e){
                Log.err("[Translator] Raw chat delivery failed.", e);
            }
        });
    }

    //------------------------------------------------------------------------
    // outbound chat
    //------------------------------------------------------------------------

    private class SendTask implements Runnable{
        final SendChatMessageCallPacket packet;
        final boolean reliable;

        SendTask(SendChatMessageCallPacket packet, boolean reliable){
            this.packet = packet;
            this.reliable = reliable;
        }

        @Override
        public void run(){
            if(mod.config.serverTranslates){
                sendRaw(packet, reliable);
                return;
            }
            String raw = TranslatorPlugin.clean(packet.message);
            String target = mod.config.target;
            if(mod.config.enabled && !target.equalsIgnoreCase("off")
                && !raw.isEmpty() && !raw.startsWith("/") && raw.length() >= mod.config.minLength
                && hasTranslatableContent(raw)
                && !alreadyTagged(packet.message) && !mod.config.source.equalsIgnoreCase(target)
                && !translatorDown()){
                TranslateResult r = translate(raw, target, mod.config.source);
                if(r == null){
                    if(mod.config.enabled && !mod.config.serverTranslates){
                        translatorDownUntil = System.currentTimeMillis() + FAILURE_COOLDOWN_MS;
                    }
                }else if(mod.config.enabled && !mod.config.serverTranslates){
                    translatorDownUntil = 0;
                    if(!r.translation.isEmpty() && !r.detectedLang.equalsIgnoreCase(target)){
                        packet.message = build(raw, r.translation, target);
                    }
                }
            }
            sendRaw(packet, reliable);
        }
    }

    private void sendRaw(SendChatMessageCallPacket packet, boolean reliable){
        Core.app.post(() -> netProxy.sendUntranslated(packet, reliable));
    }

    //------------------------------------------------------------------------
    // host outgoing chat (host never creates a SendChatMessageCallPacket)
    //------------------------------------------------------------------------

    private static Field chatfieldField;

    private static TextField hostChatField(){
        try{
            if(chatfieldField == null){
                chatfieldField = ChatFragment.class.getDeclaredField("chatfield");
                chatfieldField.setAccessible(true);
            }
            return (TextField)chatfieldField.get(Vars.ui.chatfrag);
        }catch(Throwable e){
            return null;
        }
    }

    private void updateHostChatInput(){
        if(handler != this || Vars.net == null || !Vars.net.server() || Vars.ui == null
            || Vars.ui.chatfrag == null || !Vars.ui.chatfrag.shown()){
            return;
        }
        if(Vars.ui.consolefrag != null && Vars.ui.consolefrag.shown()){
            return;
        }
        if(Core.input == null || !Core.input.keyTap(Binding.chat)){
            return;
        }
        if(!mod.config.enabled || mod.config.serverTranslates){
            return;
        }
        TextField chatfield = hostChatField();
        if(chatfield == null || !chatfield.hasKeyboard()){
            return;
        }
        String message = chatfield.getText();
        if(message == null){
            return;
        }
        message = message.trim();
        String raw = TranslatorPlugin.clean(message);
        String target = mod.config.target;
        String source = mod.config.source == null ? "auto" : mod.config.source;
        if(raw.isEmpty() || target == null || target.equalsIgnoreCase("off") || raw.startsWith("/")
            || raw.length() < mod.config.minLength || !hasTranslatableContent(raw)
            || alreadyTagged(message) || source.equalsIgnoreCase(target) || translatorDown()){
            return;
        }
        chatfield.setText("");
        chatfield.setCursorPosition(0);
        Log.debug("[Translator] Host send translating: " + raw + " -> " + target);
        enqueue(new HostSendTask(message, raw));
    }

    private class HostSendTask implements Runnable{
        final String original;
        final String raw;

        HostSendTask(String original, String raw){
            this.original = original;
            this.raw = raw;
        }

        @Override
        public void run(){
            if(!mod.config.enabled || mod.config.serverTranslates || translatorDown()){
                sendHost(original);
                return;
            }
            String target = mod.config.target;
            if(target == null || target.equalsIgnoreCase("off")){
                sendHost(original);
                return;
            }
            TranslateResult r = translate(raw, target, mod.config.source);
            if(r == null){
                if(mod.config.enabled && !mod.config.serverTranslates){
                    translatorDownUntil = System.currentTimeMillis() + FAILURE_COOLDOWN_MS;
                    Log.err("[Translator] Host send-translate failed for: " + raw);
                }
                sendHost(original);
                return;
            }
            if(!mod.config.enabled || mod.config.serverTranslates){
                sendHost(original);
                return;
            }
            translatorDownUntil = 0;
            String out = original;
            if(!r.translation.isEmpty() && !r.detectedLang.equalsIgnoreCase(target)){
                out = build(raw, r.translation, target);
            }
            Log.debug("[Translator] Host send message: " + out);
            sendHost(out);
        }
    }

    private void sendHost(String message){
        Core.app.post(() -> {
            try{
                Call.sendChatMessage(message);
            }catch(Throwable e){
                Log.err("[Translator] Host chat send failed.", e);
            }
        });
    }

    //------------------------------------------------------------------------
    // inbound chat
    //------------------------------------------------------------------------

    private void onMessage(SendMessageCallPacket2 packet){
        if(packet == null){
            return;
        }
        if(packet.playersender == null){
            deliver(packet);
            return;
        }
        String rawText = packet.unformatted;
        if(rawText == null){
            deliver(packet);
            return;
        }
        boolean own = Vars.player != null && packet.playersender == Vars.player;
        PreparedIncoming prepared = prepareIncoming(rawText, own);
        if(prepared == null){
            deliver(packet);
            return;
        }
        Log.info("[Translator] Receive translating: " + prepared.text + " -> " + prepared.target);
        enqueue(new ReceiveTask(packet, prepared.text, prepared.own));
    }

    /**
     * Inspects incoming chat (which may already carry another player's translation)
     * and returns the original text to re-translate into this client's language.
     * A {@code null} result means the message should be shown unchanged.
     */
    private PreparedIncoming prepareIncoming(String rawText, boolean own){
        if(rawText == null || !mod.config.enabled || mod.config.serverTranslates){
            return null;
        }
        String othersTarget = mod.config.othersTarget;
        String target = own ? displayTarget() : othersTarget;
        if(target == null || target.equalsIgnoreCase("off")){
            return null;
        }
        String text = rawText;
        TranslationMarker.Parsed marked = TranslationMarker.unwrap(rawText);
        if(marked != null){
            if(marked.langIndex == TranslatorPlugin.langIndex(target)){
                return null;
            }
            text = marked.original;
        }else{
            Matcher tagged = SERVER_TAGGED.matcher(rawText);
            if(tagged.matches()){
                if(tagged.group(3).equalsIgnoreCase(target)){
                    return null;
                }
                text = tagged.group(4);
                Matcher s = TRANSLATED_SUFFIX.matcher(text);
                if(s.matches()){
                    text = s.group(1);
                }else{
                    text = stripTrailingParens(text);
                }
            }else{
                Matcher suffixed = TRANSLATED_SUFFIX.matcher(text);
                if(suffixed.matches()){
                    text = suffixed.group(1);
                }
                if(hasTrailingParens(TranslatorPlugin.clean(text))){
                    Log.debug("[Translator] Receive keeping untagged translated-looking text as-is: " + text);
                    return null;
                }
            }
        }
        String raw = TranslatorPlugin.clean(text);
        int min = mod.config.minLength;
        String reason = null;
        if(raw.isEmpty()){
            reason = "empty";
        }else if(raw.startsWith("/")){
            reason = "command";
        }else if(raw.length() < min){
            reason = "tooShort";
        }else if(!hasTranslatableContent(raw)){
            reason = "noText";
        }
        if(reason != null){
            Log.debug("[Translator] Receive skip (" + reason + "): " + raw);
            return null;
        }
        return new PreparedIncoming(raw, target, own);
    }

    private static class PreparedIncoming{
        final String text;
        final String target;
        final boolean own;

        PreparedIncoming(String text, String target, boolean own){
            this.text = text;
            this.target = target;
            this.own = own;
        }
    }

    //------------------------------------------------------------------------
    // host-side / server chat
    //------------------------------------------------------------------------

    private boolean handleServerChat(NetConnection connection, SendChatMessageCallPacket packet, Runnable deliver){
        if(connection == null || connection.player == null || connection.kicked){
            return false;
        }
        if(!mod.config.enabled || mod.config.serverTranslates){
            return false;
        }
        String target = mod.config.othersTarget;
        if(target == null || target.equalsIgnoreCase("off")){
            return false;
        }
        PreparedIncoming prepared = prepareIncoming(packet.message, false);
        if(prepared == null){
            return false;
        }
        Log.debug("[Translator] Host receive translating: " + prepared.text + " -> " + prepared.target);
        enqueue(new ServerChatTask(connection, packet, prepared, deliver));
        return true;
    }

    private class ServerChatTask implements Runnable{
        final NetConnection connection;
        final SendChatMessageCallPacket packet;
        final PreparedIncoming prepared;
        final Runnable deliver;

        ServerChatTask(NetConnection connection, SendChatMessageCallPacket packet, PreparedIncoming prepared, Runnable deliver){
            this.connection = connection;
            this.packet = packet;
            this.prepared = prepared;
            this.deliver = deliver;
        }

        @Override
        public void run(){
            if(!mod.config.enabled || mod.config.serverTranslates || translatorDown()){
                deliverLater(null);
                return;
            }
            String target = mod.config.othersTarget;
            if(target == null || target.equalsIgnoreCase("off")){
                deliverLater(null);
                return;
            }
            TranslateResult r = translate(prepared.text, target, "auto");
            if(r == null){
                if(mod.config.enabled && !mod.config.serverTranslates){
                    translatorDownUntil = System.currentTimeMillis() + FAILURE_COOLDOWN_MS;
                    Log.err("[Translator] Host receive-translate failed for: " + prepared.text);
                }
                deliverLater(null);
                return;
            }
            if(!mod.config.enabled || mod.config.serverTranslates){
                deliverLater(null);
                return;
            }
            translatorDownUntil = 0;
            String replacement;
            if(r.translation.isEmpty() || r.detectedLang.equalsIgnoreCase(target)){
                replacement = prepared.text;
            }else{
                replacement = build(prepared.text, r.translation, target);
            }
            deliverLater(replacement);
        }

        private void deliverLater(String replacement){
            Core.app.post(() -> {
                try{
                    if(replacement != null && replacement.length() <= 150 && rewriteChatPacket(packet, replacement)){
                        Log.debug("[Translator] Host display message: " + replacement);
                    }
                    deliver.run();
                }catch(Throwable e){
                    Log.err("[Translator] Host chat delivery failed.", e);
                    try{
                        packet.message = prepared.text;
                        deliver.run();
                    }catch(Throwable ignored){
                    }
                }
            });
        }
    }

    private static Field chatDataField;

    /** Rewrites the encoded payload of a SendChatMessageCallPacket so vanilla's handled() keeps our text. */
    private static boolean rewriteChatPacket(SendChatMessageCallPacket packet, String message){
        try{
            packet.message = message;
            ByteBufferOutput output = new ByteBufferOutput(ByteBuffer.allocate(Math.max(256, message.length() * 4 + 32)));
            packet.write(new Writes(output));
            ByteBuffer buffer = output.buffer;
            byte[] data = new byte[buffer.position()];
            buffer.flip();
            buffer.get(data);
            if(chatDataField == null){
                chatDataField = SendChatMessageCallPacket.class.getDeclaredField("DATA");
                chatDataField.setAccessible(true);
            }
            chatDataField.set(packet, data);
            return true;
        }catch(Throwable e){
            Log.err("[Translator] Failed to rewrite incoming chat packet; delivering the original.", e);
            return false;
        }
    }

    private class ReceiveTask implements Runnable{
        final SendMessageCallPacket2 packet;
        final String text;
        final boolean own;

        ReceiveTask(SendMessageCallPacket2 packet, String text, boolean own){
            this.packet = packet;
            this.text = text;
            this.own = own;
        }

        @Override
        public void run(){
            if(!mod.config.enabled || mod.config.serverTranslates){
                deliver(packet);
                return;
            }
            String target = own ? displayTarget() : mod.config.othersTarget;
            if(target == null || target.equalsIgnoreCase("off") || translatorDown()){
                deliver(packet);
                return;
            }
            TranslateResult r = translate(text, target, own ? mod.config.source : "auto");
            if(r == null){
                if(mod.config.enabled && !mod.config.serverTranslates){
                    translatorDownUntil = System.currentTimeMillis() + FAILURE_COOLDOWN_MS;
                    Log.err("[Translator] Receive-translate failed for: " + text);
                }
                deliver(packet);
                return;
            }
            if(!mod.config.enabled || mod.config.serverTranslates){
                deliver(packet);
                return;
            }
            translatorDownUntil = 0;
            String replacement;
            if(r.translation.isEmpty() || r.detectedLang.equalsIgnoreCase(target)){
                replacement = text;
            }else{
                replacement = build(text, r.translation, target);
            }
            String display = replaceRegion(packet.message, packet.unformatted, replacement);
            SendMessageCallPacket2 out = new SendMessageCallPacket2();
            out.message = display;
            out.unformatted = replacement;
            out.playersender = packet.playersender;
            deliver(out);
        }
    }

    private void deliver(SendMessageCallPacket2 packet){
        if(packet == null){
            return;
        }
        Core.app.post(() -> NetClient.sendMessage(packet.message, packet.unformatted, packet.playersender));
    }

    /** Replaces the given region of the formatted message, keeping everything before it (sender name etc.). */
    private static String replaceRegion(String message, String region, String replacement){
        if(message == null || region == null || region.isEmpty()){
            return message;
        }
        int idx = message.indexOf(region);
        if(idx < 0){
            Log.warn("[Translator] Could not locate message text in the formatted message; showing it as-is (the server may have reformatted it): " + message);
            return message;
        }
        int end = idx + region.length();
        String tail = message.substring(end);
        Matcher tailMatcher = TRANSLATION_TAIL.matcher(tail);
        if(tailMatcher.find()){
            tail = tail.substring(tailMatcher.end());
        }
        return message.substring(0, idx) + replacement + tail;
    }

    //------------------------------------------------------------------------
    // shared pipeline
    //------------------------------------------------------------------------

    private void enqueue(Runnable task){
        boolean overflow = false;
        synchronized(pending){
            if(pending.size() >= MAX_PENDING){
                overflow = true;
            }else{
                pending.add(task);
                if(!running){
                    running = true;
                    exec.execute(this::workLoop);
                }
            }
        }
        if(overflow){
            translatorDownUntil = System.currentTimeMillis() + FAILURE_COOLDOWN_MS;
            Log.warn("[Translator] Translation queue full; sending message untranslated.");
            if(task instanceof SendTask){
                SendTask sendTask = (SendTask)task;
                sendRaw(sendTask.packet, sendTask.reliable);
            }else if(task instanceof ReceiveTask){
                deliver(((ReceiveTask)task).packet);
            }else if(task instanceof HostSendTask){
                sendHost(((HostSendTask)task).original);
            }
        }
    }

    private void workLoop(){
        while(true){
            Runnable task;
            synchronized(pending){
                if(pending.isEmpty()){
                    running = false;
                    return;
                }
                task = pending.remove(0);
            }
            try{
                task.run();
            }catch(Exception e){
                Log.err("[Translator] Client translation task failed.", e);
            }
        }
    }

    //------------------------------------------------------------------------
    // helpers
    //------------------------------------------------------------------------

    private TranslateResult translate(String text, String target, String source){
        String resolvedSource = source == null ? "auto" : source;
        if(mod.config.localDetection && resolvedSource.equalsIgnoreCase("auto")){
            LanguageDetector.Detection detection = LanguageDetector.detect(text);
            if(detection != null && detection.reliable){
                if(detection.lang.equalsIgnoreCase(target)){
                    // Detected locally as already being in the target language: no request needed.
                    return new TranslateResult("", detection.lang);
                }
                // Tell the provider the source language so it does not have to detect it again.
                resolvedSource = detection.lang;
            }
        }else if(resolvedSource.equalsIgnoreCase(target)){
            return new TranslateResult("", resolvedSource);
        }
        long now = System.currentTimeMillis();
        for(TranslatorProvider tp : mod.providersInOrder()){
            Long down = providerDownUntil.get(tp.name());
            if(down != null && now < down){
                continue;
            }
            try{
                TranslateResult r = tp.translate(text, resolvedSource, target);
                if(r != null){
                    providerDownUntil.remove(tp.name());
                    return r;
                }
                providerDownUntil.put(tp.name(), now + PROVIDER_COOLDOWN_MS);
                Log.err("[Translator] " + tp.name() + " failed; trying the next provider.");
            }catch(Exception e){
                providerDownUntil.put(tp.name(), now + PROVIDER_COOLDOWN_MS);
                Log.err("[Translator] " + tp.name() + " error.", e);
            }
        }
        Log.err("[Translator] All translation providers failed for: " + text);
        return null;
    }

    /** True while translation is temporarily halted after a failure; recovers automatically. */
    private boolean translatorDown(){
        return System.currentTimeMillis() < translatorDownUntil;
    }

    /** Language the local player's own messages are shown in: their outgoing target, or "off" when translation of their messages is disabled. */
    private String displayTarget(){
        return mod.config.target.equalsIgnoreCase("off") ? "off" : mod.config.target;
    }

    private static boolean alreadyTagged(String text){
        if(text == null || text.isEmpty()){
            return false;
        }
        if(TranslationMarker.unwrap(text) != null){
            return true;
        }
        Matcher m = TAGGED.matcher(text);
        return m.find();
    }

    /** Removes a parenthesised translation tail ("..." followed by " (translation)") from a formatted message, leaving everything before it. */
    private static String stripTrailingParens(String text){
        Matcher m;
        while((m = PAREN_TAIL.matcher(text)).matches()){
            text = m.group(1);
        }
        return text;
    }

    private static boolean hasTrailingParens(String cleaned){
        return PAREN_TAIL.matcher(cleaned).matches();
    }

    /** False for messages with no letters or digits (punctuation, symbols, emoji only). */
    private static boolean hasTranslatableContent(String text){
        if(text == null){
            return false;
        }
        for(int i = 0; i < text.length(); ){
            int cp = text.codePointAt(i);
            if(Character.isLetterOrDigit(cp)){
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    /** "original[gray] (translation)[] [#XYYZZZ].[#WWWWWWWW]." */
    private static String build(String original, String translation, String target){
        return original + TranslationMarker.wrap(original, translation, TranslatorPlugin.langIndex(target));
    }
}